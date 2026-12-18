package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.realtime.RealtimeEventCmd;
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
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderLogMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.manager.TradeOrderManager;
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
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
@RequiredArgsConstructor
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
    private final DataScopeService dataScopeService;
    private final TradeOrderManager tradeOrderManager;

    @Autowired(required = false)
    private RiskControlService riskControlService;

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
                    () -> prepareAndCommitOrder(reqVO));
        }
        return prepareAndCommitOrder(reqVO);
    }

    private OrderRespVO prepareAndCommitOrder(OrderCreateReqVO reqVO) {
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

        EvaluationResult eval = evaluateOrder(reqVO, customer, product, submitMoment, applyDate, true);
        OrderPreviewRespVO preview = eval.preview();
        boolean riskMismatchConfirmed = "MISMATCH_CONFIRMABLE".equals(preview.getRiskCheckStatus())
                && Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch());
        String resolvedOrg = StringUtils.hasText(product.getOrgCode()) ? product.getOrgCode() : customer.getOrgCode();
        String normOrg = DataScopeServiceImpl.normalizeOrg(resolvedOrg);
        String evidenceJson = buildRiskEvidenceJson(
                customer, product, preview, riskMismatchConfirmed, applyDate, confirmDate,
                eval.activeRule(), eval.blacklistHit());
        if (eval.blockingException() != null) {
            if (riskControlService != null && shouldPersistBlockEvidence(eval)) {
                riskControlService.recordEvidence(
                        reqVO.getBizType(), customer, product, null, null,
                        eval.activeRule(), "BLOCK", eval.blacklistHit() != null,
                        eval.blockingException().getMessage(), evidenceJson, normOrg, getUsernameOrSystem());
            }
            throw eval.blockingException();
        }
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

        int productCooling = product.getCoolingPeriodHours() == null ? 0 : product.getCoolingPeriodHours();
        int ruleCooling = eval.activeRule() != null && eval.activeRule().getDefaultCoolingHours() != null
                ? eval.activeRule().getDefaultCoolingHours() : 0;
        int coolingHours = Math.max(productCooling, ruleCooling);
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
        order.setOrgCode(normOrg);
        order.setRiskEvidenceJson(evidenceJson);
        order.setOrderNo(nextOrderNo(reqVO.getBizType()));

        CustomerFundAccountDO targetAcc = null;
        if (reqVO.getBizType() == BIZ_TYPE_REDEEM) {
            targetAcc = fundAccountService.getPrimaryActiveAccount(customer.getId(), reqVO.getFundAccountId());
            if (redeemMode == 3 && targetAcc == null) {
                throw com.sam.invest.customer.enums.ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                        "客户暂无正常状态的资金账户，无法接受 T+0 快赎到账");
            }
        }

        String submitLogRemark = Boolean.TRUE.equals(preview.getAfterCutOff()) || !applyDate.equals(submitMoment.toLocalDate())
                ? preview.getCutOffNotice()
                : (order.getCallbackConfirmed() == 1
                        ? "已签署风险确认并进入" + coolingHours + "小时冷静期（待回访确认）" : null);
        String operator = getUsernameOrSystem();

        TradeOrderManager.CommitOrderResult commitRes = tradeOrderManager.commitOrderAtomically(
                order, product, reqVO.getFundAccountId(), targetAcc,
                preview.getEstimatedShares(), applyDate, operator, submitLogRemark);

        if (!commitRes.duplicateHit() && !(reqVO.getBizType() == BIZ_TYPE_REDEEM && redeemMode == 3)) {
            if (riskControlService != null) {
                riskControlService.recordEvidence(
                        reqVO.getBizType(), customer, product, order.getId(), order.getOrderNo(),
                        eval.activeRule(), riskMismatchConfirmed ? "WARN" : "PASS", false,
                        preview.getRiskCheckMessage(), evidenceJson, normOrg, operator);
            }
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_TRADE)
                    .eventType("ORDER_CREATED")
                    .severity(riskMismatchConfirmed ? RealtimeEventCmd.SEV_WARN : RealtimeEventCmd.SEV_INFO)
                    .bizNo(order.getOrderNo())
                    .orgCode(order.getOrgCode())
                    .title((reqVO.getBizType() == BIZ_TYPE_PURCHASE ? "新申购委托：" : "新赎回委托：") + order.getOrderNo())
                    .detail(customer.getName() + " · " + product.getName() + " · ¥" + MoneyUtil.toYuanPlain(initialAmount))
                    .targetPath("/trade")
                    .build());
        }
        return getOrderDetail(commitRes.orderId());
    }

    @Override
    public void cancelOrder(OrderCancelReqVO reqVO) {
        TradeOrderDO order = getValidOrder(reqVO.getId());
        boolean inCoolingPaid = OrderStatusEnum.PAID.name().equals(order.getStatus())
                && Integer.valueOf(1).equals(order.getCallbackConfirmed());
        if (!OrderStatusEnum.SUBMIT.name().equals(order.getStatus()) && !inCoolingPaid) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        String operator = getUsernameOrSystem();
        tradeOrderManager.cancelOrderAtomically(order, inCoolingPaid, reqVO.getReason(), operator);
        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_TRADE)
                .eventType("ORDER_CANCELLED")
                .severity(RealtimeEventCmd.SEV_WARN)
                .bizNo(order.getOrderNo())
                .orgCode(order.getOrgCode())
                .title("交易撤单：" + order.getOrderNo())
                .detail(order.getCustomerName() + " · " + order.getProductName()
                        + (StringUtils.hasText(reqVO.getReason()) ? " · " + reqVO.getReason() : ""))
                .targetPath("/trade")
                .build());
    }

    @Override
    public OrderRespVO confirmCallback(Long orderId, boolean pass, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        if (!Integer.valueOf(1).equals(order.getCallbackConfirmed())) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception("该订单当前不在待回访确认状态");
        }
        String operator = getUsernameOrSystem();
        if (pass) {
            tradeOrderManager.confirmCallbackPassAtomically(order, operator, remark);
            return getOrderDetail(orderId);
        }
        String cancelReason = StringUtils.hasText(remark) ? "回访拒绝无损撤单：" + remark : "冷静期回访未通过无损撤单";
        tradeOrderManager.rejectCallbackAndCancelAtomically(order, operator, cancelReason);
        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_TRADE)
                .eventType("ORDER_CANCELLED")
                .severity(RealtimeEventCmd.SEV_WARN)
                .bizNo(order.getOrderNo())
                .orgCode(order.getOrgCode())
                .title("交易撤单：" + order.getOrderNo())
                .detail(order.getCustomerName() + " · " + order.getProductName() + " · " + cancelReason)
                .targetPath("/trade")
                .build());
        return getOrderDetail(orderId);
    }

    @Override
    public void markOrderHugeDeferred(Long orderId, LocalDate newApplyDate, LocalDate newConfirmDate,
                                      Integer hugeFlag, String operator, String logRemark) {
        TradeOrderDO order = getValidOrder(orderId);
        tradeOrderManager.markOrderHugeDeferredAtomically(
                order, newApplyDate, newConfirmDate, hugeFlag, operator, logRemark);
    }

    @Override
    public TradeOrderDO splitDeferredRedeemOrder(TradeOrderDO sourceOrder, BigDecimal deferredShares,
                                                 LocalDate targetTradeDate, String operator) {
        TradeOrderDO sub = new TradeOrderDO();
        sub.setOrderNo(nextOrderNo(BIZ_TYPE_REDEEM));
        sub.setBizType(BIZ_TYPE_REDEEM);
        sub.setRedeemMode(1);
        sub.setOrderKind(0);
        sub.setCustomerId(sourceOrder.getCustomerId());
        sub.setCustomerName(sourceOrder.getCustomerName());
        sub.setOrgCode(StringUtils.hasText(sourceOrder.getOrgCode()) ? sourceOrder.getOrgCode() : "HQ");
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
        return tradeOrderManager.insertSplitDeferredOrderAtomically(
                sub, sourceOrder.getOrderNo(), deferredShares, operator);
    }

    @Override
    public List<TradeOrderDO> findPaidSubscriptions(Long productId) {
        return orderMapper.selectPaidSubscriptionsByProduct(productId);
    }

    @Override
    public List<TradeOrderDO> findSubmitOrdersByProduct(Long productId) {
        return orderMapper.selectSubmitOrdersByProduct(productId);
    }

    @Override
    public List<TradeOrderDO> findNonFinalOrdersByProduct(Long productId) {
        return orderMapper.selectNonFinalOrdersByProduct(productId);
    }

    @Override
    public void cancelOrderNewTx(Long orderId, String reason, String operator) {
        TradeOrderDO order = getValidOrder(orderId);
        if (!OrderStatusEnum.SUBMIT.name().equals(order.getStatus())) {
            return;
        }
        tradeOrderManager.cancelOrderNewTxAtomically(order, reason, operator);
    }

    @Override
    public void markRaiseFailRefunded(Long orderId, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        tradeOrderManager.markOrderRaiseFailRefundedAtomically(order, operator, remark);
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
    public void markOrderReversed(Long orderId, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        OrderStatusEnum from = OrderStatusEnum.valueOf(order.getStatus());
        if (from == OrderStatusEnum.CANCELLED) {
            throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception("订单已撤销/冲正，不可重复冲正");
        }
        tradeOrderManager.markOrderReversedAtomically(order, from, operator, remark);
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
    public TradeOrderDO advanceStatus(Long orderId, OrderActionEnum action, String operator, String remark) {
        TradeOrderDO order = getValidOrder(orderId);
        return tradeOrderManager.advanceStatusAtomically(order, action, operator, remark);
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

    /** 订单号：SG/SH + yyMMdd + 8 位流水（号段服务原子发号，支撑每日千万级单量） */
    private String nextOrderNo(int bizType) {
        String prefix = (bizType == BIZ_TYPE_PURCHASE ? "SG" : "SH") + SerialNoGenerator.datePrefix();
        return prefix + serialService.nextFormatted(prefix, 8);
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
                                         boolean riskMismatchConfirmed, LocalDate applyDate, LocalDate confirmDate,
                                         RiskRuleVersionDO activeRule, RiskBlacklistDO blacklistHit) {
        try {
            Map<String, Object> ev = new java.util.LinkedHashMap<>();
            ev.put("capturedAt", LocalDateTime.now().toString());
            ev.put("traceId", MDC.get("traceId"));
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
            if (activeRule != null) {
                ev.put("riskRuleCode", activeRule.getRuleCode());
                ev.put("riskRuleVersionId", activeRule.getId());
                ev.put("riskRuleVersionNo", activeRule.getVersionNo());
                ev.put("globalSingleLimitFen", activeRule.getSingleOrderLimitFen());
                ev.put("globalDailyLimitFen", activeRule.getDailyCustLimitFen());
                ev.put("globalForbidCrossRisk", activeRule.getForbidCrossRisk());
                ev.put("blacklistBlockMode", activeRule.getBlacklistBlockMode());
            }
            ev.put("blacklistHit", blacklistHit != null);
            if (blacklistHit != null) {
                ev.put("blacklistNo", blacklistHit.getBlacklistNo());
                ev.put("blacklistTargetType", blacklistHit.getTargetType());
                ev.put("blacklistReason", blacklistHit.getReason());
            }
            return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(ev);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private static boolean shouldPersistBlockEvidence(EvaluationResult eval) {
        if (eval.blacklistHit() != null) {
            return true;
        }
        int code = eval.blockingException().getCode();
        return code == ErrorCodeConstants.RISK_MISMATCH.getCode()
                || code == ErrorCodeConstants.RISK_ASSESS_EXPIRED.getCode()
                || code == ErrorCodeConstants.RISK_BLACKLIST_HIT.getCode()
                || code == ErrorCodeConstants.RISK_GLOBAL_SINGLE_LIMIT.getCode()
                || code == ErrorCodeConstants.RISK_GLOBAL_DAILY_LIMIT.getCode()
                || code == ErrorCodeConstants.ORDER_EXCEED_SINGLE_LIMIT.getCode()
                || code == ErrorCodeConstants.ORDER_EXCEED_DAILY_LIMIT.getCode()
                || code == ErrorCodeConstants.ORDER_EXCEED_HOLDING_LIMIT.getCode();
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
        RiskRuleVersionDO activeRule = riskControlService != null
                ? riskControlService.getActiveRule(RiskControlService.DEFAULT_RULE_CODE) : null;
        RiskBlacklistDO blacklistHit = riskControlService != null
                ? riskControlService.findActiveBlacklistHit(customer, fundAcc) : null;

        // 0. 黑名单硬拦截（按生效风控规则 blacklistBlockMode 控制全交易拦截或仅限申购拦截）
        if (blacklistHit != null && (isPurchase
                || (activeRule != null && "ALL".equalsIgnoreCase(activeRule.getBlacklistBlockMode())))) {
            blockEx = ErrorCodeConstants.RISK_BLACKLIST_HIT.exception(
                    "命中风控黑名单[" + blacklistHit.getBlacklistNo() + "/" + blacklistHit.getTargetType() + "]：" + blacklistHit.getReason());
        }

        // 1. 客户与产品基础/募集期/封闭期状态校验
        if (blockEx != null) {
            // 已命中黑名单硬拦截
        } else if (customer.getStatus() != 0) {
            blockEx = new ServiceException(400, "客户已冻结，禁止交易");
        } else if (product.getStatus() == 2) {
            blockEx = new ServiceException(400, "该产品清算中，禁止交易");
        } else if (product.getStatus() == 5) {
            blockEx = new ServiceException(400, "该产品已募集失败，禁止交易");
        } else if (product.getStatus() == 6) {
            blockEx = new ServiceException(400, "该产品已清盘终止，禁止交易");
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

        // 2. 风险适当性核验（统一复用 TradeRiskRuleHelper + 全局规则版本跨级禁止开关）
        if (!isPurchase) {
            p.setRiskCheckStatus("MATCH");
            p.setRiskCheckMessage("赎回交易免受风险适当性限制");
        } else {
            TradeRiskRuleHelper.RiskCheckOutcome risk = riskRuleHelper.evaluateSuitability(
                    customer, product, Boolean.TRUE.equals(reqVO.getConfirmRiskMismatch()));
            p.setRiskCheckStatus(risk.status());
            p.setRiskCheckMessage(risk.message());
            boolean globalCrossBlock = activeRule != null && Integer.valueOf(1).equals(activeRule.getForbidCrossRisk())
                    && ("MISMATCH_CONFIRMABLE".equals(risk.status()) || "MISMATCH_BLOCKED".equals(risk.status()));
            if (blockEx == null && globalCrossBlock) {
                p.setRiskCheckStatus("MISMATCH_BLOCKED");
                blockEx = ErrorCodeConstants.RISK_MISMATCH.exception(
                        "生效风控规则 v" + activeRule.getVersionNo() + " 已开启全平台禁止跨风险等级申购");
            } else if (blockEx == null && risk.exception() != null) {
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
            } else if (activeRule != null && activeRule.getSingleOrderLimitFen() != null
                    && amount > activeRule.getSingleOrderLimitFen()) {
                blockEx = ErrorCodeConstants.RISK_GLOBAL_SINGLE_LIMIT.exception(
                        "超过全局风控规则 v" + activeRule.getVersionNo() + " 单笔申购上限 ¥"
                                + MoneyUtil.toYuanPlain(activeRule.getSingleOrderLimitFen()));
            } else if (product.getMaxSinglePurchaseAmount() != null
                    && amount > product.getMaxSinglePurchaseAmount()) {
                blockEx = ErrorCodeConstants.ORDER_EXCEED_SINGLE_LIMIT.exception(
                        "超过单笔申购上限 ¥" + MoneyUtil.toYuanPlain(product.getMaxSinglePurchaseAmount()));
            } else if (activeRule != null && activeRule.getDailyCustLimitFen() != null) {
                long todaySum = nonNull(orderMapper.sumDailyPurchaseAmount(customer.getId(), product.getId(), applyDate))
                        + nonNull(switchOrderMapper.sumDailySwitchInAmount(customer.getId(), product.getId(), applyDate));
                if (todaySum + amount > activeRule.getDailyCustLimitFen()) {
                    blockEx = ErrorCodeConstants.RISK_GLOBAL_DAILY_LIMIT.exception(
                            "超过全局风控规则 v" + activeRule.getVersionNo() + " 当日累计上限 ¥"
                                    + MoneyUtil.toYuanPlain(activeRule.getDailyCustLimitFen()));
                }
            }
            if (blockEx == null && product.getDailyPurchaseLimit() != null) {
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
        return new EvaluationResult(p, blockEx, activeRule, blacklistHit);
    }

    private static BigDecimal nonNullDecimal(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static long nonNull(Long v) {
        return v == null ? 0L : v;
    }

    private record EvaluationResult(OrderPreviewRespVO preview, ServiceException blockingException,
                                    RiskRuleVersionDO activeRule, RiskBlacklistDO blacklistHit) {
    }
}
