package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.common.util.SerialNoGenerator;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderLogRespVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderPreviewRespVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderLogMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.event.OrderCancelledEvent;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 订单状态机实现。
 *
 * <p>并发安全：状态推进一律「update ... where status = 期望原态」，影响行数为 0 即视为
 * 状态已被其他操作者变更（重复确认/并发撤单），回滚并报错——这是幂等与防重的基础。
 */
@Slf4j
@Service
public class TradeOrderServiceImpl implements TradeOrderService {

    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;

    private final TradeOrderMapper orderMapper;
    private final TradeOrderLogMapper orderLogMapper;
    private final FundSwitchOrderMapper switchOrderMapper;
    private final CustomerService customerService;
    private final CustomerFundAccountService fundAccountService;
    private final ProductService productService;
    private final FeeCalculator feeCalculator;
    private final TradeHoldingPort holdingPort;
    private final TradeRiskRuleHelper riskRuleHelper;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DistributedLockService lockService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate txTemplate;

    public TradeOrderServiceImpl(TradeOrderMapper orderMapper,
                                 TradeOrderLogMapper orderLogMapper,
                                 FundSwitchOrderMapper switchOrderMapper,
                                 CustomerService customerService,
                                 CustomerFundAccountService fundAccountService,
                                 ProductService productService,
                                 FeeCalculator feeCalculator,
                                 TradeHoldingPort holdingPort,
                                 TradeRiskRuleHelper riskRuleHelper,
                                 SerialService serialService,
                                 TradeCalendarService tradeCalendarService,
                                 DistributedLockService lockService,
                                 ApplicationEventPublisher eventPublisher,
                                 PlatformTransactionManager transactionManager) {
        this.orderMapper = orderMapper;
        this.orderLogMapper = orderLogMapper;
        this.switchOrderMapper = switchOrderMapper;
        this.customerService = customerService;
        this.fundAccountService = fundAccountService;
        this.productService = productService;
        this.feeCalculator = feeCalculator;
        this.holdingPort = holdingPort;
        this.riskRuleHelper = riskRuleHelper;
        this.serialService = serialService;
        this.tradeCalendarService = tradeCalendarService;
        this.lockService = lockService;
        this.eventPublisher = eventPublisher;
        this.txTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public OrderPreviewRespVO previewOrder(OrderCreateReqVO reqVO) {
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO product = productService.getValidProduct(reqVO.getProductId());
        LocalDate applyDate = tradeCalendarService.nextOrSameTradingDay(LocalDate.now());
        EvaluationResult eval = evaluateOrder(reqVO, customer, product, applyDate, false);
        return eval.preview();
    }

    @Override
    public OrderRespVO createOrder(OrderCreateReqVO reqVO) {
        // 幂等防重：同一 client_req_id 直接返回已建订单（网络重试/双击提交安全）
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            TradeOrderDO existed = orderMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return getOrderDetail(existed.getId());
            }
        }
        ProductDO productMeta = productService.getValidProduct(reqVO.getProductId());
        boolean needLimitLock = Integer.valueOf(BIZ_TYPE_PURCHASE).equals(reqVO.getBizType())
                && (productMeta.getDailyPurchaseLimit() != null || productMeta.getMaxHoldingAmount() != null);
        // 仅在配置了累计限额/持仓上限的申购路径启用「客户×产品」分布式锁（锁在事务外获取，杜绝 REPEATABLE READ 快照透支）
        if (needLimitLock) {
            String lockKey = "sam:lock:trade:limit:" + reqVO.getCustomerId() + ":" + reqVO.getProductId();
            return lockService.executeWithLock(lockKey, 10_000L, 30_000L,
                    "同客户同产品限额核算中，请稍后重试",
                    () -> txTemplate.execute(st -> createOrderInTx(reqVO)));
        }
        return txTemplate.execute(st -> createOrderInTx(reqVO));
    }

    private OrderRespVO createOrderInTx(OrderCreateReqVO reqVO) {
        if (StringUtils.hasText(reqVO.getClientReqId())) {
            TradeOrderDO existed = orderMapper.selectByClientReqId(reqVO.getClientReqId());
            if (existed != null) {
                return getOrderDetail(existed.getId());
            }
        }
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO product = productService.getValidProduct(reqVO.getProductId());

        LocalDate today = LocalDate.now();
        LocalDate applyDate = tradeCalendarService.nextOrSameTradingDay(today);
        LocalDate confirmDate = tradeCalendarService.addTradingDays(applyDate, 1);

        // 统一风控预检（客户/产品状态、风险适当性、申赎限额、费率阶梯/惩罚试算）
        EvaluationResult eval = evaluateOrder(reqVO, customer, product, applyDate, true);
        if (eval.blockingException() != null) {
            throw eval.blockingException();
        }
        OrderPreviewRespVO preview = eval.preview();
        int redeemMode = reqVO.getBizType() == BIZ_TYPE_PURCHASE
                ? 0
                : (reqVO.getRedeemMode() == null ? 0 : reqVO.getRedeemMode());
        long initialAmount = nonNull(reqVO.getAmount()) > 0
                ? reqVO.getAmount()
                : Math.max(1L, nonNull(preview.getEstimatedAmount()));

        TradeOrderDO order = new TradeOrderDO();
        order.setBizType(reqVO.getBizType());
        order.setRedeemMode(redeemMode);
        order.setCustomerId(customer.getId());
        order.setCustomerName(customer.getName());
        order.setProductId(product.getId());
        order.setProductCode(product.getProductCode());
        order.setProductName(product.getName());
        order.setAmount(initialAmount);
        order.setApplyDate(applyDate);
        order.setConfirmDate(confirmDate);
        order.setAppliedFeeRate(preview.getEffectiveFeeRate());
        order.setFeeRemark(preview.getFeeRemark());
        order.setStatus(OrderStatusEnum.SUBMIT.name());
        String remark = reqVO.getRemark();
        if ("MISMATCH_CONFIRMABLE".equals(preview.getRiskCheckStatus())
                && Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch())) {
            remark = StringUtils.hasText(remark) ? remark + "（适当性风险确认）" : "适当性风险确认";
        }
        if (reqVO.getBizType() == BIZ_TYPE_REDEEM && redeemMode == 2 && !StringUtils.hasText(remark)) {
            remark = "一键全额清仓";
        }
        order.setRemark(remark);
        order.setClientReqId(reqVO.getClientReqId());
        order.setOrderNo(nextOrderNo(reqVO.getBizType()));
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            // 并发同幂等键：另一请求已建单，返回既有订单
            if (StringUtils.hasText(reqVO.getClientReqId())) {
                TradeOrderDO existed = orderMapper.selectByClientReqId(reqVO.getClientReqId());
                if (existed != null) {
                    return getOrderDetail(existed.getId());
                }
            }
            throw ex;
        }

        // 实时账户联动冻结：申购冻结资金账户可用余额；赎回冻结在途份额并校核最低保留份额
        if (reqVO.getBizType() == BIZ_TYPE_PURCHASE) {
            Long fundAccId = fundAccountService.freezeForPurchase(
                    customer.getId(), reqVO.getFundAccountId(), initialAmount, order.getOrderNo());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFundAccountId, fundAccId));
        } else if (redeemMode == 2) {
            BigDecimal freezeShares = holdingPort.freezeFullAvailableForRedeem(customer.getId(), product.getId());
            long estAmount = Math.max(1L, MoneyUtil.toFen(freezeShares.multiply(product.getNav())));
            CustomerFundAccountDO targetAcc = fundAccountService.getPrimaryActiveAccount(
                    customer.getId(), reqVO.getFundAccountId());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFrozenShares, freezeShares)
                    .set(TradeOrderDO::getShares, freezeShares)
                    .set(TradeOrderDO::getAmount, estAmount)
                    .set(targetAcc != null, TradeOrderDO::getFundAccountId, targetAcc != null ? targetAcc.getId() : null));
        } else {
            BigDecimal freezeShares = preview.getEstimatedShares();
            holdingPort.freezeForRedeem(
                    customer.getId(), product.getId(), freezeShares,
                    product.getMinRedeemShares(), product.getMinHoldingShares());
            CustomerFundAccountDO targetAcc = fundAccountService.getPrimaryActiveAccount(
                    customer.getId(), reqVO.getFundAccountId());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFrozenShares, freezeShares)
                    .set(TradeOrderDO::getShares, freezeShares)
                    .set(TradeOrderDO::getAmount, initialAmount)
                    .set(targetAcc != null, TradeOrderDO::getFundAccountId, targetAcc != null ? targetAcc.getId() : null));
        }

        String submitLogRemark = applyDate.equals(today)
                ? null
                : "非交易日受理，申请日顺延至下一交易日 " + applyDate;
        insertLog(order, null, OrderStatusEnum.SUBMIT, OrderActionEnum.SUBMIT, getUsernameOrSystem(), submitLogRemark);
        return getOrderDetail(order.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(OrderCancelReqVO reqVO) {
        TradeOrderDO order = getValidOrder(reqVO.getId());
        if (!OrderStatusEnum.SUBMIT.name().equals(order.getStatus())) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        String operator = getUsernameOrSystem();
        // 遵守全局锁序：持仓行 / 资金行 → 订单条件更新，并发下若订单已非 SUBMIT 则回滚解冻
        if (order.getBizType() == BIZ_TYPE_REDEEM
                && order.getFrozenShares() != null
                && order.getFrozenShares().compareTo(BigDecimal.ZERO) > 0) {
            holdingPort.unfreezeForRedeem(order.getCustomerId(), order.getProductId(), order.getFrozenShares());
        } else if (order.getBizType() == BIZ_TYPE_PURCHASE && order.getFundAccountId() != null) {
            fundAccountService.unfreezeForPurchase(order.getFundAccountId(), order.getAmount(),
                    order.getOrderNo(), "撤单解冻资金：" + order.getOrderNo());
        }
        // 定向设置撤单原因并推进状态（内部条件更新守卫防并发）
        TradeOrderDO updated = advanceStatusInternal(order, OrderActionEnum.CANCEL, operator, reqVO.getReason());
        if (StringUtils.hasText(reqVO.getReason())) {
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, updated.getId())
                    .set(TradeOrderDO::getCancelReason, reqVO.getReason()));
        }
        eventPublisher.publishEvent(new OrderCancelledEvent(
                updated.getId(), updated.getOrderNo(), updated.getBizType(), operator));
    }

    @Override
    public PageResult<OrderRespVO> getOrderPage(OrderPageReqVO pageReqVO) {
        Page<TradeOrderDO> page = orderMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<TradeOrderDO>()
                        .eq(pageReqVO.getBizType() != null, TradeOrderDO::getBizType, pageReqVO.getBizType())
                        .eq(pageReqVO.getCustomerId() != null, TradeOrderDO::getCustomerId, pageReqVO.getCustomerId())
                        .eq(StringUtils.hasText(pageReqVO.getStatus()), TradeOrderDO::getStatus, pageReqVO.getStatus())
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(TradeOrderDO::getCustomerName, pageReqVO.getKeyword())
                                .or().like(TradeOrderDO::getOrderNo, pageReqVO.getKeyword())
                                .or().like(TradeOrderDO::getProductName, pageReqVO.getKeyword()))
                        .ge(StringUtils.hasText(pageReqVO.getBeginDate()), TradeOrderDO::getApplyDate, pageReqVO.getBeginDate())
                        .le(StringUtils.hasText(pageReqVO.getEndDate()), TradeOrderDO::getApplyDate, pageReqVO.getEndDate())
                        .orderByDesc(TradeOrderDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords().stream().map(this::toRespVO).toList());
    }

    @Override
    public OrderRespVO getOrderDetail(Long id) {
        TradeOrderDO order = getValidOrder(id);
        OrderRespVO vo = toRespVO(order);
        vo.setLogs(orderLogMapper.selectListByOrderId(id).stream().map(this::toLogVO).toList());
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TradeOrderDO advanceStatus(Long orderId, OrderActionEnum action, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        return advanceStatusInternal(order, action, operator, remark);
    }

    private TradeOrderDO advanceStatusInternal(TradeOrderDO order, OrderActionEnum action, String operator, String remark) {
        Long orderId = order.getId();
        OrderStatusEnum from = OrderStatusEnum.valueOf(order.getStatus());
        OrderStatusEnum to = targetOf(order, from, action);

        // 条件更新做并发守卫：状态已被并发修改时影响行数为 0
        LambdaUpdateWrapper<TradeOrderDO> guard = new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .eq(TradeOrderDO::getStatus, from.name())
                .set(TradeOrderDO::getStatus, to.name())
                .set(TradeOrderDO::getUpdater, operator);
        int updated = orderMapper.update(null, guard);
        if (updated == 0) {
            log.warn("[advanceStatus] concurrent guard hit, orderId={}, action={}, from={}", orderId, action, from);
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        order.setStatus(to.name());
        insertLog(order, from, to, action, operator, remark);
        return order;
    }

    @Override
    public TradeOrderDO getValidOrder(Long id) {
        TradeOrderDO order = orderMapper.selectById(id);
        if (order == null) {
            throw ErrorCodeConstants.ORDER_NOT_EXISTS.exception();
        }
        return order;
    }

    @Override
    public List<TradeOrderDO> getOrderListByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>().in(TradeOrderDO::getId, ids));
    }

    @Override
    public List<TradeOrderDO> findOrdersByStatus(OrderStatusEnum status, Integer bizType) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getStatus, status.name())
                .eq(bizType != null, TradeOrderDO::getBizType, bizType)
                .orderByAsc(TradeOrderDO::getId));
    }

    @Override
    public List<TradeOrderDO> findOrdersByStatusAfterId(OrderStatusEnum status, Integer bizType, Long afterId, int limit) {
        return orderMapper.selectByStatusAfterId(status.name(), bizType, afterId, limit);
    }

    @Override
    public void updateConfirmInfo(Long orderId, BigDecimal shares, BigDecimal nav, Long fee,
                                  BigDecimal appliedFeeRate, String feeRemark) {
        // 定向列更新：禁止整实体回写（并发下会把读取时的旧 status 覆盖回去，破坏状态机）
        orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .set(TradeOrderDO::getShares, shares)
                .set(TradeOrderDO::getNav, nav)
                .set(TradeOrderDO::getFee, fee)
                .set(appliedFeeRate != null, TradeOrderDO::getAppliedFeeRate, appliedFeeRate)
                .set(StringUtils.hasText(feeRemark), TradeOrderDO::getFeeRemark, feeRemark)
                .set(TradeOrderDO::getUpdater, getUsernameOrSystem()));
    }

    @Override
    public void updateOrderAmount(Long orderId, Long amount) {
        orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .set(TradeOrderDO::getAmount, amount)
                .set(TradeOrderDO::getUpdater, getUsernameOrSystem()));
    }

    /** 状态机转移表：action × bizType → 目标状态 */
    private OrderStatusEnum targetOf(TradeOrderDO order, OrderStatusEnum from, OrderActionEnum action) {
        boolean purchase = order.getBizType() == BIZ_TYPE_PURCHASE;
        return switch (action) {
            case SUBMIT -> OrderStatusEnum.SUBMIT;
            case PAY_CONFIRM -> {
                if (!purchase || from != OrderStatusEnum.SUBMIT) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.PAID;
            }
            case SHARE_CONFIRM -> {
                if (purchase && from == OrderStatusEnum.PAID
                        || !purchase && from == OrderStatusEnum.SUBMIT) {
                    yield OrderStatusEnum.CONFIRMED;
                }
                throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
            }
            case REGISTER -> {
                if (!purchase || from != OrderStatusEnum.CONFIRMED) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.REGISTERED;
            }
            case PAYOUT_DONE -> {
                if (purchase || from != OrderStatusEnum.CONFIRMED) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.COMPLETED;
            }
            case CANCEL -> {
                if (from.isFinal()) {
                    throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception();
                }
                // 资金已到账（PAID）或已进入份额确认/扣仓（CONFIRMED）禁止直接撤单，防止资金/份额悬空
                if (from != OrderStatusEnum.SUBMIT) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.CANCELLED;
            }
        };
    }

    /** 订单号：SG/SH + yyMMdd + 8 位流水（号段服务原子发号，支撑每日千万级单量） */
    private String nextOrderNo(int bizType) {
        String prefix = (bizType == BIZ_TYPE_PURCHASE ? "SG" : "SH") + SerialNoGenerator.datePrefix();
        return prefix + serialService.nextFormatted(prefix, 8);
    }

    private void insertLog(TradeOrderDO order, OrderStatusEnum from, OrderStatusEnum to,
                           OrderActionEnum action, String operator, String remark) {
        TradeOrderLogDO logDO = new TradeOrderLogDO();
        logDO.setOrderId(order.getId());
        logDO.setOrderNo(order.getOrderNo());
        logDO.setFromStatus(from == null ? null : from.name());
        logDO.setToStatus(to.name());
        logDO.setAction(action.getCode());
        logDO.setOperator(operator);
        logDO.setRemark(remark);
        orderLogMapper.insert(logDO);
    }

    private OrderRespVO toRespVO(TradeOrderDO order) {
        OrderRespVO vo = new OrderRespVO();
        vo.setId(order.getId());
        vo.setOrderNo(order.getOrderNo());
        vo.setBizType(order.getBizType());
        vo.setRedeemMode(order.getRedeemMode() == null ? 0 : order.getRedeemMode());
        vo.setCustomerId(order.getCustomerId());
        vo.setCustomerName(order.getCustomerName());
        vo.setProductId(order.getProductId());
        vo.setProductCode(order.getProductCode());
        vo.setProductName(order.getProductName());
        vo.setFundAccountId(order.getFundAccountId());
        vo.setApplyDate(order.getApplyDate());
        vo.setConfirmDate(order.getConfirmDate());
        vo.setAmount(order.getAmount());
        vo.setShares(order.getShares());
        vo.setFrozenShares(order.getFrozenShares());
        vo.setNav(order.getNav());
        vo.setFee(order.getFee());
        vo.setAppliedFeeRate(order.getAppliedFeeRate());
        vo.setFeeRemark(order.getFeeRemark());
        vo.setStatus(order.getStatus());
        // SUBMIT 在申购链路叫「待缴款」，在赎回链路叫「待确认」
        if (order.getStatus().equals(OrderStatusEnum.SUBMIT.name())) {
            vo.setStatusLabel(order.getBizType() == BIZ_TYPE_REDEEM ? "待确认" : "待缴款");
        } else {
            vo.setStatusLabel(OrderStatusEnum.valueOf(order.getStatus()).getLabel());
        }
        vo.setCancelReason(order.getCancelReason());
        vo.setRemark(order.getRemark());
        vo.setCreateTime(order.getCreateTime());
        vo.setUpdateTime(order.getUpdateTime());
        return vo;
    }

    private OrderLogRespVO toLogVO(TradeOrderLogDO logDO) {
        OrderLogRespVO vo = new OrderLogRespVO();
        vo.setId(logDO.getId());
        vo.setFromStatus(logDO.getFromStatus());
        vo.setToStatus(logDO.getToStatus());
        vo.setAction(logDO.getAction());
        vo.setOperator(logDO.getOperator());
        vo.setRemark(logDO.getRemark());
        vo.setCreateTime(logDO.getCreateTime());
        return vo;
    }

    /**
     * 统一下单风控预检与费率试算器（供 previewOrder 与 createOrder 共同复用，杜绝规则漂移）。
     */
    private EvaluationResult evaluateOrder(OrderCreateReqVO reqVO, CustomerDO customer, ProductDO product,
                                           LocalDate applyDate, boolean enforceConfirmMismatch) {
        OrderPreviewRespVO p = new OrderPreviewRespVO();
        p.setCustomerRiskLevel(customer.getRiskLevel());
        p.setProductRiskLevel(product.getRiskLevel());

        CustomerFundAccountDO fundAcc = fundAccountService.getPrimaryActiveAccount(
                customer.getId(), reqVO.getFundAccountId());
        long fundBal = fundAcc == null || fundAcc.getBalance() == null ? 0L : fundAcc.getBalance();
        long fundFrz = fundAcc == null || fundAcc.getFrozenBalance() == null ? 0L : fundAcc.getFrozenBalance();
        p.setFundBalance(fundBal);
        p.setFundAvailableBalance(fundBal - fundFrz);

        TradeHoldingPort.HoldingSnapshot snap = holdingPort.getSnapshot(customer.getId(), product.getId());
        p.setTotalShares(snap.totalShares());
        p.setFrozenShares(snap.frozenShares());
        p.setAvailableShares(snap.availableShares());
        boolean additional = snap.hasEverHeld() || snap.totalShares().compareTo(BigDecimal.ZERO) > 0;
        p.setIsAdditionalPurchase(additional);

        boolean isPurchase = reqVO.getBizType() != null && reqVO.getBizType() == BIZ_TYPE_PURCHASE;
        int redeemMode = isPurchase ? 0 : (reqVO.getRedeemMode() == null ? 0 : reqVO.getRedeemMode());
        BigDecimal nav = product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                ? product.getNav() : BigDecimal.ONE;

        // 预先填充费率估算与预估份额（即便风控拦截也可辅助前端展示）
        long amount = reqVO.getAmount() == null ? 0L : reqVO.getAmount();
        if (isPurchase) {
            FeeRateMatch rateMatch = productService.resolvePurchaseFeeRate(product, amount);
            FeeCalculator.PurchaseBreakdown pb = feeCalculator.calcPurchase(amount, rateMatch.rate());
            BigDecimal estShares = amount > 0
                    ? MoneyUtil.toYuan(pb.netAmount()).divide(nav, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            p.setEffectiveFeeRate(rateMatch.rate());
            p.setEstimatedFee(pb.fee());
            p.setEstimatedNetOrPayout(pb.netAmount());
            p.setEstimatedShares(estShares);
            p.setEstimatedAmount(amount);
            p.setPunitiveFeeTriggered(rateMatch.punitive());
            p.setFeeRemark(rateMatch.remark());
        } else {
            BigDecimal estShares;
            if (redeemMode == 2) {
                estShares = snap.availableShares();
                amount = estShares.compareTo(BigDecimal.ZERO) > 0 && product.getNav() != null
                        ? MoneyUtil.toFen(estShares.multiply(nav)) : 0L;
            } else if (redeemMode == 1) {
                estShares = reqVO.getRedeemShares() != null && reqVO.getRedeemShares().compareTo(BigDecimal.ZERO) > 0
                        ? reqVO.getRedeemShares().setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                amount = estShares.compareTo(BigDecimal.ZERO) > 0 && product.getNav() != null
                        ? MoneyUtil.toFen(estShares.multiply(nav)) : 0L;
            } else {
                estShares = amount > 0 && product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                        ? MoneyUtil.toYuan(amount).divide(product.getNav(), 2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
            }
            TradeHoldingPort.RedeemFeeEstimate rfe = holdingPort.estimateRedeemFee(
                    product, customer.getId(), amount, estShares, applyDate);
            p.setEstimatedShares(estShares);
            p.setEstimatedAmount(amount);
            p.setEffectiveFeeRate(rfe.effectiveRate());
            p.setEstimatedFee(rfe.feeFen());
            p.setEstimatedNetOrPayout(rfe.payoutFen());
            p.setPunitiveFeeTriggered(rfe.punitiveTriggered());
            p.setFeeRemark(rfe.feeRemark());
        }

        ServiceException blockEx = null;

        // 1. 客户与产品基础状态
        if (customer.getStatus() != 0) {
            blockEx = new ServiceException(400, "客户已冻结，禁止交易");
        } else if (isPurchase && product.getStatus() != 0) {
            blockEx = new ServiceException(400, "该产品已暂停申购");
        } else if (product.getStatus() == 2) {
            blockEx = new ServiceException(400, "该产品清算中，禁止交易");
        }

        // 2. 风险适当性核验（统一复用 TradeRiskRuleHelper，仅申购校验；赎回保障客户随时离场权）
        if (!isPurchase) {
            p.setRiskCheckStatus("MATCH");
            p.setRiskCheckMessage("赎回交易免受风险适当性限制");
        } else {
            TradeRiskRuleHelper.RiskCheckOutcome risk = riskRuleHelper.evaluateSuitability(
                    customer, product, Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch()));
            p.setRiskCheckStatus(risk.status());
            p.setRiskCheckMessage(risk.message());
            if (blockEx == null && risk.exception() != null) {
                if (!"MISMATCH_CONFIRMABLE".equals(risk.status()) || enforceConfirmMismatch) {
                    blockEx = risk.exception();
                }
            }
        }

        // 3. 交易金额、限额与可用余额/份额检查
        if (blockEx == null && (isPurchase || redeemMode == 0) && amount <= 0) {
            blockEx = ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception();
        }
        if (blockEx == null && !isPurchase && redeemMode == 1
                && (reqVO.getRedeemShares() == null || reqVO.getRedeemShares().compareTo(BigDecimal.ZERO) <= 0)) {
            blockEx = ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception("请输入大于 0 的赎回份额");
        }
        if (blockEx == null && isPurchase) {
            long minPurchase = additional
                    ? (product.getMinAddPurchaseAmount() != null ? product.getMinAddPurchaseAmount() : 10000L)
                    : (product.getMinPurchaseAmount() != null ? product.getMinPurchaseAmount() : 10000L);
            if (amount < minPurchase) {
                blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_PURCHASE.exception(
                        (additional ? "低于最低追加申购金额 ¥" : "低于最低首次申购金额 ¥")
                                + MoneyUtil.toYuanPlain(minPurchase));
            } else if (product.getMaxSinglePurchaseAmount() != null
                    && amount > product.getMaxSinglePurchaseAmount()) {
                blockEx = ErrorCodeConstants.ORDER_EXCEED_SINGLE_LIMIT.exception(
                        "超过单笔申购上限 ¥" + MoneyUtil.toYuanPlain(product.getMaxSinglePurchaseAmount()));
            } else if (product.getDailyPurchaseLimit() != null) {
                long todaySum = nonNull(orderMapper.sumDailyPurchaseAmount(customer.getId(), product.getId(), applyDate))
                        + nonNull(switchOrderMapper.sumDailySwitchInAmount(customer.getId(), product.getId(), applyDate));
                if (todaySum + amount > product.getDailyPurchaseLimit()) {
                    blockEx = ErrorCodeConstants.ORDER_EXCEED_DAILY_LIMIT.exception(
                            "当日累计申购及转入将达 ¥" + MoneyUtil.toYuanPlain(todaySum + amount)
                                    + "，超过单日上限 ¥" + MoneyUtil.toYuanPlain(product.getDailyPurchaseLimit()));
                }
            }
            if (blockEx == null && product.getMaxHoldingAmount() != null) {
                long currentHoldFen = MoneyUtil.toFen(snap.totalShares().multiply(nav));
                long pendingPurchaseFen = nonNull(orderMapper.sumPendingPurchaseAmount(customer.getId(), product.getId()))
                        + nonNull(switchOrderMapper.sumPendingSwitchInAmount(customer.getId(), product.getId()));
                if (currentHoldFen + pendingPurchaseFen + amount > product.getMaxHoldingAmount()) {
                    blockEx = ErrorCodeConstants.ORDER_EXCEED_HOLDING_LIMIT.exception(
                            "持仓与在途总金额将达 ¥" + MoneyUtil.toYuanPlain(currentHoldFen + pendingPurchaseFen + amount)
                                    + "，超过单客户持有上限 ¥" + MoneyUtil.toYuanPlain(product.getMaxHoldingAmount()));
                }
            }
            if (blockEx == null && (fundAcc == null || (fundBal - fundFrz) < amount)) {
                blockEx = com.sam.invest.customer.enums.ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                        fundAcc == null ? "客户暂无正常状态的资金账户"
                                : "资金账户可用余额 ¥" + MoneyUtil.toYuanPlain(fundBal - fundFrz)
                                        + " 不足以支付申购金额 ¥" + MoneyUtil.toYuanPlain(amount));
            }
        } else if (blockEx == null) {
            if (product.getNav() == null || product.getNav().compareTo(BigDecimal.ZERO) <= 0) {
                blockEx = new ServiceException(400, "产品净值无效，暂不可赎回");
            } else if (p.getEstimatedShares() == null || p.getEstimatedShares().compareTo(BigDecimal.ZERO) <= 0) {
                blockEx = redeemMode == 2
                        ? ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception("当前可用持仓份额为 0，无法清仓")
                        : ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception("赎回金额或份额过小，折算份额为 0");
            } else if (snap.availableShares().compareTo(p.getEstimatedShares()) < 0) {
                blockEx = ErrorCodeConstants.HOLDING_AVAILABLE_INSUFFICIENT.exception(
                        "可用持仓份额不足：当前可用 " + snap.availableShares().setScale(2, RoundingMode.HALF_UP)
                                + " 份（在途冻结 " + snap.frozenShares().setScale(2, RoundingMode.HALF_UP)
                                + " 份），本次需要 " + p.getEstimatedShares().setScale(2, RoundingMode.HALF_UP) + " 份");
            } else if (redeemMode != 2) {
                BigDecimal remaining = snap.availableShares().subtract(p.getEstimatedShares());
                BigDecimal minRedeem = product.getMinRedeemShares() == null ? BigDecimal.ZERO : product.getMinRedeemShares();
                BigDecimal minKeep = product.getMinHoldingShares() == null ? BigDecimal.ZERO : product.getMinHoldingShares();
                if (remaining.compareTo(BigDecimal.ZERO) > 0 && p.getEstimatedShares().compareTo(minRedeem) < 0) {
                    blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_REDEEM.exception(
                            "部分赎回份额不能低于最低赎回份额 " + minRedeem.setScale(2, RoundingMode.HALF_UP) + " 份");
                } else if (remaining.compareTo(BigDecimal.ZERO) > 0 && remaining.compareTo(minKeep) < 0) {
                    blockEx = ErrorCodeConstants.ORDER_BELOW_MIN_REMAINING.exception(
                            "赎回后剩余可用份额 " + remaining.setScale(2, RoundingMode.HALF_UP)
                                    + " 份低于最低保留份额 " + minKeep.setScale(2, RoundingMode.HALF_UP) + " 份");
                }
            }
        }

        p.setPass(blockEx == null);
        p.setBlockReason(blockEx == null ? null : blockEx.getMessage());
        return new EvaluationResult(p, blockEx);
    }

    private static long nonNull(Long v) {
        return v == null ? 0L : v;
    }

    private record EvaluationResult(OrderPreviewRespVO preview, ServiceException blockingException) {
    }
}
