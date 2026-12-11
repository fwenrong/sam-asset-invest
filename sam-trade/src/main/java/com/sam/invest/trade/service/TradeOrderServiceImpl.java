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
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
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
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
    private final TradeFastRedeemPort fastRedeemPort;
    private final TradeRiskRuleHelper riskRuleHelper;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DistributedLockService lockService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate txTemplate;
    private final DataScopeService dataScopeService;

    public TradeOrderServiceImpl(TradeOrderMapper orderMapper,
                                 TradeOrderLogMapper orderLogMapper,
                                 FundSwitchOrderMapper switchOrderMapper,
                                 CustomerService customerService,
                                 CustomerFundAccountService fundAccountService,
                                 ProductService productService,
                                 FeeCalculator feeCalculator,
                                 TradeHoldingPort holdingPort,
                                 @Lazy TradeFastRedeemPort fastRedeemPort,
                                 TradeRiskRuleHelper riskRuleHelper,
                                 SerialService serialService,
                                 TradeCalendarService tradeCalendarService,
                                 DistributedLockService lockService,
                                 ApplicationEventPublisher eventPublisher,
                                 PlatformTransactionManager transactionManager,
                                 DataScopeService dataScopeService) {
        this.orderMapper = orderMapper;
        this.orderLogMapper = orderLogMapper;
        this.switchOrderMapper = switchOrderMapper;
        this.customerService = customerService;
        this.fundAccountService = fundAccountService;
        this.productService = productService;
        this.feeCalculator = feeCalculator;
        this.holdingPort = holdingPort;
        this.fastRedeemPort = fastRedeemPort;
        this.riskRuleHelper = riskRuleHelper;
        this.serialService = serialService;
        this.tradeCalendarService = tradeCalendarService;
        this.lockService = lockService;
        this.eventPublisher = eventPublisher;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.dataScopeService = dataScopeService;
    }

    @Override
    public OrderPreviewRespVO previewOrder(OrderCreateReqVO reqVO) {
        CustomerDO customer = customerService.getValidCustomer(reqVO.getCustomerId());
        ProductDO product = productService.getValidProduct(reqVO.getProductId());
        java.time.LocalDateTime submitMoment = reqVO.getOrderTime() != null
                ? reqVO.getOrderTime() : java.time.LocalDateTime.now();
        LocalDate applyDate = tradeCalendarService.resolveApplyDate(submitMoment.toLocalDate(), submitMoment);
        EvaluationResult eval = evaluateOrder(reqVO, customer, product, submitMoment, applyDate, false);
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
        boolean isQuickRedeem = Integer.valueOf(BIZ_TYPE_REDEEM).equals(reqVO.getBizType())
                && Integer.valueOf(3).equals(reqVO.getRedeemMode());
        // 仅在配置了累计限额/持仓上限或 T+0 快赎路径启用「客户×产品」分布式锁（锁在事务外获取，杜绝 REPEATABLE READ 快照透支）
        if (needLimitLock || isQuickRedeem) {
            String lockKey = (isQuickRedeem ? "sam:lock:trade:quick:" : "sam:lock:trade:limit:")
                    + reqVO.getCustomerId() + ":" + reqVO.getProductId();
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

        java.time.LocalDateTime submitMoment = reqVO.getOrderTime() != null
                ? reqVO.getOrderTime() : java.time.LocalDateTime.now();
        LocalDate applyDate = tradeCalendarService.resolveApplyDate(submitMoment.toLocalDate(), submitMoment);
        LocalDate confirmDate = Integer.valueOf(BIZ_TYPE_REDEEM).equals(reqVO.getBizType())
                && Integer.valueOf(3).equals(reqVO.getRedeemMode())
                ? applyDate
                : tradeCalendarService.addTradingDays(applyDate, 1);

        // 统一风控预检（客户/产品状态、15:00截点、封闭期/认购/冷静期、适当性、限额、费率试算）
        EvaluationResult eval = evaluateOrder(reqVO, customer, product, submitMoment, applyDate, true);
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
        order.setOrderKind(preview.getOrderKind() == null ? 0 : preview.getOrderKind());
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
        order.setLargeRedeemAction(reqVO.getLargeRedeemAction() != null ? reqVO.getLargeRedeemAction() : 0);
        order.setHugeFlag(0);

        // 适当性越级确认冷静期（产品开启 coolingPeriodHours > 0 且客户签署确认）
        int coolingHours = product.getCoolingPeriodHours() == null ? 0 : product.getCoolingPeriodHours();
        boolean riskMismatchConfirmed = "MISMATCH_CONFIRMABLE".equals(preview.getRiskCheckStatus())
                && Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch());
        if (reqVO.getBizType() == BIZ_TYPE_PURCHASE && riskMismatchConfirmed && coolingHours > 0) {
            order.setCoolingUntil(submitMoment.plusHours(coolingHours));
            order.setCallbackConfirmed(1);
        } else {
            order.setCallbackConfirmed(0);
        }

        String remark = reqVO.getRemark();
        if (riskMismatchConfirmed) {
            remark = StringUtils.hasText(remark) ? remark + "（适当性风险确认）" : "适当性风险确认";
        }
        if (Integer.valueOf(1).equals(order.getOrderKind()) && !StringUtils.hasText(remark)) {
            remark = "募集期认购";
        } else if (reqVO.getBizType() == BIZ_TYPE_REDEEM && redeemMode == 2 && !StringUtils.hasText(remark)) {
            remark = "一键全额清仓";
        } else if (reqVO.getBizType() == BIZ_TYPE_REDEEM && redeemMode == 3 && !StringUtils.hasText(remark)) {
            remark = "货币基金T+0快速赎回";
        }
        order.setRemark(remark);
        order.setClientReqId(reqVO.getClientReqId());
        String resolvedOrg = StringUtils.hasText(product.getOrgCode()) ? product.getOrgCode() : customer.getOrgCode();
        order.setOrgCode(DataScopeServiceImpl.normalizeOrg(resolvedOrg));
        order.setRiskEvidenceJson(buildRiskEvidenceJson(customer, product, preview, riskMismatchConfirmed, applyDate, confirmDate));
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

        // 实时账户联动冻结 / T+0快赎即时到账
        if (reqVO.getBizType() == BIZ_TYPE_PURCHASE) {
            Long fundAccId = fundAccountService.freezeForPurchase(
                    customer.getId(), reqVO.getFundAccountId(), initialAmount, order.getOrderNo());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFundAccountId, fundAccId));
        } else if (redeemMode == 3) {
            CustomerFundAccountDO targetAcc = fundAccountService.getPrimaryActiveAccount(
                    customer.getId(), reqVO.getFundAccountId());
            if (targetAcc == null) {
                throw com.sam.invest.customer.enums.ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                        "客户暂无正常状态的资金账户，无法接受 T+0 快赎到账");
            }
            BigDecimal fastShares = preview.getEstimatedShares();
            String op = getUsernameOrSystem();
            TradeFastRedeemPort.FastRedeemOutcome out = fastRedeemPort.executeFastRedeem(
                    order, product, targetAcc.getId(), fastShares, applyDate, op);
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFundAccountId, targetAcc.getId())
                    .set(TradeOrderDO::getShares, out.shares())
                    .set(TradeOrderDO::getFrozenShares, BigDecimal.ZERO)
                    .set(TradeOrderDO::getNav, out.nav())
                    .set(TradeOrderDO::getAmount, out.amountFen())
                    .set(TradeOrderDO::getFee, 0L)
                    .set(TradeOrderDO::getAppliedFeeRate, BigDecimal.ZERO)
                    .set(TradeOrderDO::getFeeRemark, "货币基金T+0快赎实时到账"));
            advanceStatusInternal(order, OrderActionEnum.QUICK_REDEEM, op,
                    "T+0快赎垫资实时到账，确认号：" + out.confirmNo());
            return getOrderDetail(order.getId());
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

        String submitLogRemark = Boolean.TRUE.equals(preview.getAfterCutOff()) || !applyDate.equals(submitMoment.toLocalDate())
                ? preview.getCutOffNotice()
                : (order.getCallbackConfirmed() == 1
                        ? "已签署风险确认并进入" + coolingHours + "小时冷静期（待回访确认）" : null);
        insertLog(order, null, OrderStatusEnum.SUBMIT, OrderActionEnum.SUBMIT, getUsernameOrSystem(), submitLogRemark);
        return getOrderDetail(order.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(OrderCancelReqVO reqVO) {
        TradeOrderDO order = getValidOrder(reqVO.getId());
        boolean inCoolingPaid = OrderStatusEnum.PAID.name().equals(order.getStatus())
                && Integer.valueOf(1).equals(order.getCallbackConfirmed());
        if (!OrderStatusEnum.SUBMIT.name().equals(order.getStatus()) && !inCoolingPaid) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        String operator = getUsernameOrSystem();
        // 遵守全局锁序：持仓行 / 资金行 → 订单条件更新，并发下若状态已变更则回滚
        if (order.getBizType() == BIZ_TYPE_REDEEM
                && order.getFrozenShares() != null
                && order.getFrozenShares().compareTo(BigDecimal.ZERO) > 0) {
            holdingPort.unfreezeForRedeem(order.getCustomerId(), order.getProductId(), order.getFrozenShares());
        } else if (order.getBizType() == BIZ_TYPE_PURCHASE && order.getFundAccountId() != null) {
            if (inCoolingPaid) {
                fundAccountService.creditInflow(order.getCustomerId(), order.getFundAccountId(),
                        "COOLING_REFUND", order.getAmount(), order.getOrderNo(), null,
                        "冷静期内无损强制撤单退还本金：" + order.getOrderNo());
            } else {
                fundAccountService.unfreezeForPurchase(order.getFundAccountId(), order.getAmount(),
                        order.getOrderNo(), "撤单解冻资金：" + order.getOrderNo());
            }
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
    @Transactional(rollbackFor = Exception.class)
    public OrderRespVO confirmCallback(Long orderId, boolean pass, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        if (!Integer.valueOf(1).equals(order.getCallbackConfirmed())) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception("该订单当前不在待回访确认状态");
        }
        String operator = getUsernameOrSystem();
        if (pass) {
            int updated = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, orderId)
                    .eq(TradeOrderDO::getCallbackConfirmed, 1)
                    .set(TradeOrderDO::getCallbackConfirmed, 2)
                    .set(TradeOrderDO::getCallbackTime, java.time.LocalDateTime.now())
                    .set(TradeOrderDO::getCallbackOperator, operator)
                    .set(TradeOrderDO::getUpdater, operator));
            if (updated == 0) {
                throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception("回访确认状态已被并发修改");
            }
            OrderStatusEnum cur = OrderStatusEnum.valueOf(order.getStatus());
            insertLog(order, cur, cur, OrderActionEnum.CALLBACK_CONFIRM, operator,
                    StringUtils.hasText(remark) ? remark : "风险越级冷静期回访确认通过");
            return getOrderDetail(orderId);
        }
        // 回访未通过：执行无损撤销并退还/解冻资金
        orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .eq(TradeOrderDO::getCallbackConfirmed, 1)
                .set(TradeOrderDO::getCallbackConfirmed, 3)
                .set(TradeOrderDO::getCallbackTime, java.time.LocalDateTime.now())
                .set(TradeOrderDO::getCallbackOperator, operator)
                .set(TradeOrderDO::getUpdater, operator));
        OrderCancelReqVO cancelReq = new OrderCancelReqVO();
        cancelReq.setId(orderId);
        cancelReq.setReason(StringUtils.hasText(remark) ? "回访拒绝无损撤单：" + remark : "冷静期回访未通过无损撤单");
        cancelOrder(cancelReq);
        return getOrderDetail(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markOrderHugeDeferred(Long orderId, LocalDate newApplyDate, LocalDate newConfirmDate,
                                      Integer hugeFlag, String operator, String logRemark) {
        TradeOrderDO order = getValidOrder(orderId);
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .eq(TradeOrderDO::getStatus, OrderStatusEnum.SUBMIT.name())
                .set(newApplyDate != null, TradeOrderDO::getApplyDate, newApplyDate)
                .set(newConfirmDate != null, TradeOrderDO::getConfirmDate, newConfirmDate)
                .set(newApplyDate != null, TradeOrderDO::getDeferredDate, newApplyDate)
                .set(TradeOrderDO::getHugeFlag, hugeFlag)
                .set(TradeOrderDO::getUpdater, operator));
        if (rows == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        insertLog(order, OrderStatusEnum.SUBMIT, OrderStatusEnum.SUBMIT, OrderActionEnum.HUGE_REDEEM, operator, logRemark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TradeOrderDO splitDeferredRedeemOrder(TradeOrderDO sourceOrder, BigDecimal deferredShares,
                                                 LocalDate targetTradeDate, String operator) {
        TradeOrderDO sub = new TradeOrderDO();
        sub.setOrderNo(nextOrderNo(BIZ_TYPE_REDEEM));
        sub.setBizType(BIZ_TYPE_REDEEM);
        sub.setRedeemMode(1);
        sub.setOrderKind(0);
        sub.setCustomerId(sourceOrder.getCustomerId());
        sub.setCustomerName(sourceOrder.getCustomerName());
        sub.setProductId(sourceOrder.getProductId());
        sub.setProductCode(sourceOrder.getProductCode());
        sub.setProductName(sourceOrder.getProductName());
        sub.setFundAccountId(sourceOrder.getFundAccountId());
        sub.setApplyDate(targetTradeDate);
        sub.setConfirmDate(tradeCalendarService.addTradingDays(targetTradeDate, 1));
        BigDecimal nav = sourceOrder.getNav() != null && sourceOrder.getNav().compareTo(BigDecimal.ZERO) > 0
                ? sourceOrder.getNav()
                : productService.getValidProduct(sourceOrder.getProductId()).getNav();
        sub.setAmount(Math.max(1L, MoneyUtil.toFen(deferredShares.multiply(nav))));
        sub.setShares(deferredShares);
        sub.setFrozenShares(deferredShares);
        sub.setAppliedFeeRate(sourceOrder.getAppliedFeeRate());
        sub.setFeeRemark("巨额赎回顺延余单（原单 " + sourceOrder.getOrderNo() + "）");
        sub.setStatus(OrderStatusEnum.SUBMIT.name());
        sub.setDeferredDate(targetTradeDate);
        sub.setHugeFlag(1);
        sub.setCallbackConfirmed(0);
        sub.setLargeRedeemAction(sourceOrder.getLargeRedeemAction() != null ? sourceOrder.getLargeRedeemAction() : 0);
        sub.setRemark("巨额赎回按比例确认剩余部分顺延");
        orderMapper.insert(sub);
        insertLog(sub, null, OrderStatusEnum.SUBMIT, OrderActionEnum.HUGE_REDEEM, operator,
                "由原单 " + sourceOrder.getOrderNo() + " 按比例确认后余下 " + deferredShares + " 份顺延生成");
        return sub;
    }

    @Override
    public List<TradeOrderDO> findPaidSubscriptions(Long productId) {
        return orderMapper.selectPaidSubscriptionsByProduct(productId);
    }

    @Override
    public List<TradeOrderDO> findDaySubmitRedeems(Long productId, LocalDate applyDate) {
        return orderMapper.selectDaySubmitRedeems(productId, applyDate);
    }

    @Override
    public BigDecimal sumDayRedeemShares(Long productId, LocalDate applyDate) {
        return orderMapper.sumDayRedeemShares(productId, applyDate);
    }

    @Override
    public Long sumDayPurchaseAmountByProduct(Long productId, LocalDate applyDate) {
        return orderMapper.sumDayPurchaseAmountByProduct(productId, applyDate);
    }

    @Override
    public List<TradeOrderDO> findTimeoutUnpaidOrders(LocalDateTime cutoffTime, int limit) {
        return orderMapper.selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, BIZ_TYPE_PURCHASE)
                .eq(TradeOrderDO::getStatus, OrderStatusEnum.SUBMIT.name())
                .le(cutoffTime != null, TradeOrderDO::getCreateTime, cutoffTime)
                .orderByAsc(TradeOrderDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markOrderReversed(Long orderId, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        OrderStatusEnum from = OrderStatusEnum.valueOf(order.getStatus());
        if (from == OrderStatusEnum.CANCELLED) {
            throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception("订单已撤销/冲正，不可重复冲正");
        }
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, orderId)
                .eq(TradeOrderDO::getStatus, from.name())
                .set(TradeOrderDO::getStatus, OrderStatusEnum.CANCELLED.name())
                .set(TradeOrderDO::getCancelReason, remark)
                .set(TradeOrderDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        insertLog(order, from, OrderStatusEnum.CANCELLED, OrderActionEnum.REVERSE, operator, remark);
    }

    @Override
    public PageResult<OrderRespVO> getOrderPage(OrderPageReqVO pageReqVO) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<TradeOrderDO> qw = new LambdaQueryWrapper<TradeOrderDO>()
                .eq(!scope.isAllOrg(), TradeOrderDO::getOrgCode, scope.getOrgCode())
                .eq(pageReqVO.getBizType() != null, TradeOrderDO::getBizType, pageReqVO.getBizType())
                .eq(pageReqVO.getCustomerId() != null, TradeOrderDO::getCustomerId, pageReqVO.getCustomerId())
                .eq(StringUtils.hasText(pageReqVO.getStatus()), TradeOrderDO::getStatus, pageReqVO.getStatus())
                .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                        .like(TradeOrderDO::getCustomerName, pageReqVO.getKeyword())
                        .or().like(TradeOrderDO::getOrderNo, pageReqVO.getKeyword())
                        .or().like(TradeOrderDO::getProductName, pageReqVO.getKeyword()))
                .ge(StringUtils.hasText(pageReqVO.getBeginDate()), TradeOrderDO::getApplyDate, pageReqVO.getBeginDate())
                .le(StringUtils.hasText(pageReqVO.getEndDate()), TradeOrderDO::getApplyDate, pageReqVO.getEndDate())
                .orderByDesc(TradeOrderDO::getId);
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(TradeOrderDO::getProductId, "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<TradeOrderDO> page = orderMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()), qw);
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
        dataScopeService.checkOrg(order.getOrgCode());
        if (dataScopeService.getCurrentUserScope().isProductTypeRestricted() && order.getProductId() != null) {
            productService.getValidProduct(order.getProductId());
        }
        return order;
    }

    @Override
    public TradeOrderDO getByOrderNo(String orderNo) {
        if (!StringUtils.hasText(orderNo)) {
            return null;
        }
        return orderMapper.selectByOrderNo(orderNo.trim());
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
            case QUICK_REDEEM -> {
                if (purchase || from != OrderStatusEnum.SUBMIT) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.COMPLETED;
            }
            case CALLBACK_CONFIRM, HUGE_REDEEM -> from;
            case REVERSE -> {
                if (from == OrderStatusEnum.CANCELLED) {
                    throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception();
                }
                yield OrderStatusEnum.CANCELLED;
            }
            case CANCEL -> {
                if (from.isFinal()) {
                    throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception();
                }
                // 冷静期内已缴款订单允许无损撤单退款；常规场景仅待确认/待缴款 SUBMIT 允许撤单
                boolean coolingPaid = from == OrderStatusEnum.PAID && Integer.valueOf(1).equals(order.getCallbackConfirmed());
                if (from != OrderStatusEnum.SUBMIT && !coolingPaid) {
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
        vo.setOrderKind(order.getOrderKind() == null ? 0 : order.getOrderKind());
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
        vo.setCoolingUntil(order.getCoolingUntil());
        vo.setCallbackConfirmed(order.getCallbackConfirmed());
        vo.setCallbackTime(order.getCallbackTime());
        vo.setCallbackOperator(order.getCallbackOperator());
        vo.setDeferredDate(order.getDeferredDate());
        vo.setHugeFlag(order.getHugeFlag());
        vo.setLargeRedeemAction(order.getLargeRedeemAction());
        vo.setCreateTime(order.getCreateTime());
        vo.setUpdateTime(order.getUpdateTime());
        vo.setRiskEvidenceJson(order.getRiskEvidenceJson());
        return vo;
    }

    private String buildRiskEvidenceJson(CustomerDO customer, ProductDO product, OrderPreviewRespVO preview,
                                         boolean riskMismatchConfirmed, LocalDate applyDate, LocalDate confirmDate) {
        try {
            Map<String, Object> ev = new java.util.LinkedHashMap<>();
            ev.put("capturedAt", LocalDateTime.now().toString());
            ev.put("customerRiskLevel", customer.getRiskLevel());
            ev.put("customerRiskExpireDate", customer.getRiskExpireDate() != null ? customer.getRiskExpireDate().toString() : null);
            ev.put("professionalInvestor", customer.getProfessionalInvestor());
            ev.put("productCode", product.getProductCode());
            ev.put("productRiskLevel", product.getRiskLevel());
            ev.put("forbidMismatch", product.getForbidMismatch());
            ev.put("coolingPeriodHours", product.getCoolingPeriodHours());
            ev.put("riskCheckStatus", preview.getRiskCheckStatus());
            ev.put("riskMismatchConfirmed", riskMismatchConfirmed);
            ev.put("effectiveFeeRate", preview.getEffectiveFeeRate());
            ev.put("feeRemark", preview.getFeeRemark());
            ev.put("applyDate", applyDate != null ? applyDate.toString() : null);
            ev.put("confirmDate", confirmDate != null ? confirmDate.toString() : null);
            return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(ev);
        } catch (Exception ex) {
            return "{}";
        }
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
                                           java.time.LocalDateTime submitMoment, LocalDate applyDate,
                                           boolean enforceConfirmMismatch) {
        OrderPreviewRespVO p = new OrderPreviewRespVO();
        p.setCustomerRiskLevel(customer.getRiskLevel());
        p.setProductRiskLevel(product.getRiskLevel());
        p.setApplyDate(applyDate);
        boolean isPurchase = reqVO.getBizType() != null && reqVO.getBizType() == BIZ_TYPE_PURCHASE;
        int redeemMode = isPurchase ? 0 : (reqVO.getRedeemMode() == null ? 0 : reqVO.getRedeemMode());
        p.setConfirmDate(redeemMode == 3 ? applyDate : tradeCalendarService.addTradingDays(applyDate, 1));
        boolean dayOpen = tradeCalendarService.isTradingDay(submitMoment.toLocalDate());
        boolean afterCut = dayOpen && !applyDate.equals(submitMoment.toLocalDate());
        p.setAfterCutOff(afterCut);
        p.setCutOffNotice(!dayOpen
                ? "今日休市，委托受理顺延至下一交易日 " + applyDate
                : (afterCut
                        ? "已过当日 " + tradeCalendarService.getCutOffTimeText() + " 收市截点，委托顺延至 " + applyDate
                        : "今日交易时段内受理，归属交易日 " + applyDate));
        boolean raising = Integer.valueOf(3).equals(product.getStatus()) || product.isRaisingPeriod(applyDate);
        int orderKind = isPurchase && (raising || Integer.valueOf(1).equals(reqVO.getOrderKind())) ? 1 : 0;
        p.setOrderKind(orderKind);
        p.setCoolingPeriodHours(product.getCoolingPeriodHours() == null ? 0 : product.getCoolingPeriodHours());

        boolean quickSupported = Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())
                && Integer.valueOf(1).equals(product.getQuickRedeemEnabled())
                && Integer.valueOf(0).equals(product.getStatus());
        p.setQuickRedeemAvailable(quickSupported);
        if (quickSupported && product.getQuickRedeemDailyLimit() != null) {
            long usedQuick = nonNull(orderMapper.sumDailyQuickRedeemAmount(customer.getId(), product.getId(), applyDate));
            p.setQuickRedeemDailyRemaining(Math.max(0L, product.getQuickRedeemDailyLimit() - usedQuick));
        }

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
            p.setFeeRemark(orderKind == 1 ? "募集期认购（按面值 1.0000 成立折算）" : rateMatch.remark());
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
            if (redeemMode == 3) {
                p.setEstimatedShares(estShares);
                p.setEstimatedAmount(amount);
                p.setEffectiveFeeRate(BigDecimal.ZERO);
                p.setEstimatedFee(0L);
                p.setEstimatedNetOrPayout(amount);
                p.setPunitiveFeeTriggered(false);
                p.setFeeRemark("货币基金 T+0 快赎零手续费");
            } else {
                TradeHoldingPort.RedeemFeeEstimate rfe = holdingPort.estimateRedeemFee(
                        product, customer.getId(), amount, estShares, applyDate);
                p.setEstimatedShares(estShares);
                p.setEstimatedAmount(amount);
                p.setEffectiveFeeRate(rfe.effectiveRate());
                p.setEstimatedFee(rfe.feeFen());
                p.setEstimatedNetOrPayout(rfe.payoutFen());
                p.setPunitiveFeeTriggered(rfe.punitiveTriggered());
                p.setFeeRemark(rfe.feeRemark());
                if (Integer.valueOf(1).equals(product.getHugeRedeemEnabled())
                        && estShares != null && estShares.compareTo(BigDecimal.ZERO) > 0) {
                    BigDecimal prodTotal = holdingPort.getProductTotalShares(product.getId());
                    if (prodTotal.compareTo(BigDecimal.ZERO) > 0) {
                        BigDecimal dayRedeem = nonNullDecimal(orderMapper.sumDayRedeemShares(product.getId(), applyDate));
                        long dayPurchAmt = nonNull(orderMapper.sumDayPurchaseAmountByProduct(product.getId(), applyDate));
                        BigDecimal dayPurchShares = MoneyUtil.toYuan(dayPurchAmt).divide(nav, 2, RoundingMode.HALF_UP);
                        BigDecimal netRedeem = dayRedeem.add(estShares).subtract(dayPurchShares);
                        BigDecimal ratio = netRedeem.divide(prodTotal, 4, RoundingMode.HALF_UP);
                        if (ratio.compareTo(product.effectiveHugeRedeemThreshold()) > 0) {
                            p.setHugeRedeemWarning("预计当日净赎回占比达 "
                                    + ratio.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)
                                    + "%（超阈值 "
                                    + product.effectiveHugeRedeemThreshold().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP)
                                    + "%），TA 将按「" + product.effectiveHugeRedeemPolicy() + "」策略处置");
                        }
                    }
                }
            }
        }

        ServiceException blockEx = null;

        // 1. 客户与产品基础/募集期/封闭期状态校验
        if (customer.getStatus() != 0) {
            blockEx = new ServiceException(400, "客户已冻结，禁止交易");
        } else if (product.getStatus() == 2) {
            blockEx = new ServiceException(400, "该产品清算中，禁止交易");
        } else if (product.getStatus() == 4 || product.isInClosedPeriod(applyDate)) {
            blockEx = ErrorCodeConstants.PRODUCT_CLOSED_PERIOD.exception(
                    product.getClosedEndDate() != null
                            ? "产品处于封闭期（截止 " + product.getClosedEndDate() + "），禁止常规申赎"
                            : "产品处于封闭期，禁止常规申赎");
        } else if (Integer.valueOf(3).equals(product.getStatus())) {
            if (!isPurchase) {
                blockEx = new ServiceException(400, "产品处于募集期，尚未开放赎回");
            } else if (product.getRaiseEndDate() != null && applyDate.isAfter(product.getRaiseEndDate())) {
                blockEx = new ServiceException(400, "产品募集期已结束（" + product.getRaiseEndDate() + "），待成立确认");
            }
        } else if (isPurchase && product.getStatus() != 0) {
            blockEx = new ServiceException(400, "该产品已暂停申购");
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
            if (redeemMode == 3) {
                if (!quickSupported) {
                    blockEx = ErrorCodeConstants.QUICK_REDEEM_NOT_SUPPORTED.exception();
                } else if (amount <= 0) {
                    blockEx = ErrorCodeConstants.ORDER_AMOUNT_INVALID.exception();
                } else if (product.getQuickRedeemDailyLimit() != null
                        && p.getQuickRedeemDailyRemaining() != null
                        && amount > p.getQuickRedeemDailyRemaining()) {
                    blockEx = ErrorCodeConstants.QUICK_REDEEM_LIMIT_EXCEEDED.exception(
                            "超过单客户单日 T+0 快赎上限 ¥" + MoneyUtil.toYuanPlain(product.getQuickRedeemDailyLimit())
                                    + "，今日剩余额度 ¥" + MoneyUtil.toYuanPlain(p.getQuickRedeemDailyRemaining()));
                } else if (product.getQuickRedeemAdvanceMax() != null
                        && nonNull(product.getQuickRedeemAdvanceBalance()) < amount) {
                    blockEx = com.sam.invest.product.enums.ErrorCodeConstants.QUICK_REDEEM_POOL_INSUFFICIENT.exception();
                }
            }
            if (blockEx == null) {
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
                } else if (redeemMode != 2 && redeemMode != 3) {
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
        }

        p.setPass(blockEx == null);
        p.setBlockReason(blockEx == null ? null : blockEx.getMessage());
        return new EvaluationResult(p, blockEx);
    }

    private static BigDecimal nonNullDecimal(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static long nonNull(Long v) {
        return v == null ? 0L : v;
    }

    private record EvaluationResult(OrderPreviewRespVO preview, ServiceException blockingException) {
    }
}
