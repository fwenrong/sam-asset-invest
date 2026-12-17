package com.sam.invest.trade.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import com.sam.invest.trade.dal.mysql.TradeOrderLogMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.event.OrderCancelledEvent;
import com.sam.invest.trade.service.port.TradeFastRedeemPort;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 交易委托原子事务 Manager：仅承载受锁序约束的持仓/资金冻结与订单状态机提交，
 * 不含交易日历 Redis 查询、分布式锁获取与风控参数计算。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TradeOrderManager {

    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;

    private final TradeOrderMapper orderMapper;
    private final TradeOrderLogMapper orderLogMapper;
    private final CustomerFundAccountService fundAccountService;
    private final TradeHoldingPort holdingPort;
    private final ObjectProvider<TradeFastRedeemPort> fastRedeemPortProvider;
    private final ApplicationEventPublisher eventPublisher;

    public record CommitOrderResult(Long orderId, boolean duplicateHit) {
    }

    @Transactional(rollbackFor = Exception.class)
    public CommitOrderResult commitOrderAtomically(TradeOrderDO order,
                                                   ProductDO product,
                                                   Long requestedFundAccountId,
                                                   CustomerFundAccountDO targetAcc,
                                                   BigDecimal estimatedShares,
                                                   LocalDate applyDate,
                                                   String operator,
                                                   String submitLogRemark) {
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(order.getClientReqId())) {
                TradeOrderDO existed = orderMapper.selectByClientReqId(order.getClientReqId());
                if (existed != null) {
                    return new CommitOrderResult(existed.getId(), true);
                }
            }
            throw ex;
        }

        int bizType = order.getBizType();
        int redeemMode = order.getRedeemMode() == null ? 0 : order.getRedeemMode();
        long initialAmount = order.getAmount() == null ? 0L : order.getAmount();

        if (bizType == BIZ_TYPE_PURCHASE) {
            Long fundAccId = fundAccountService.freezeForPurchase(
                    order.getCustomerId(), requestedFundAccountId, initialAmount, order.getOrderNo());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFundAccountId, fundAccId));
        } else if (redeemMode == 3) {
            TradeFastRedeemPort.FastRedeemOutcome out = fastRedeemPortProvider.getObject().executeFastRedeem(
                    order, product, targetAcc.getId(), estimatedShares, applyDate, operator);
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
            advanceStatusInternal(order, OrderActionEnum.QUICK_REDEEM, operator,
                    "T+0快赎垫资实时到账，确认号：" + out.confirmNo());
            return new CommitOrderResult(order.getId(), false);
        } else if (redeemMode == 2) {
            BigDecimal freezeShares = holdingPort.freezeFullAvailableForRedeem(order.getCustomerId(), product.getId());
            long estAmount = Math.max(1L, MoneyUtil.toFen(freezeShares.multiply(product.getNav())));
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFrozenShares, freezeShares)
                    .set(TradeOrderDO::getShares, freezeShares)
                    .set(TradeOrderDO::getAmount, estAmount)
                    .set(targetAcc != null, TradeOrderDO::getFundAccountId, targetAcc != null ? targetAcc.getId() : null));
        } else {
            holdingPort.freezeForRedeem(
                    order.getCustomerId(), product.getId(), estimatedShares,
                    product.getMinRedeemShares(), product.getMinHoldingShares());
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, order.getId())
                    .set(TradeOrderDO::getFrozenShares, estimatedShares)
                    .set(TradeOrderDO::getShares, estimatedShares)
                    .set(TradeOrderDO::getAmount, initialAmount)
                    .set(targetAcc != null, TradeOrderDO::getFundAccountId, targetAcc != null ? targetAcc.getId() : null));
        }

        insertLog(order, null, OrderStatusEnum.SUBMIT, OrderActionEnum.SUBMIT, operator, submitLogRemark);
        return new CommitOrderResult(order.getId(), false);
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelOrderAtomically(TradeOrderDO order, boolean inCoolingPaid, String reason, String operator) {
        cancelOrderInternal(order, inCoolingPaid, reason, operator);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void cancelOrderNewTxAtomically(TradeOrderDO order, String reason, String operator) {
        cancelOrderInternal(order, false, reason, operator);
    }

    @Transactional(rollbackFor = Exception.class)
    public void markOrderRaiseFailRefundedAtomically(TradeOrderDO order, String operator, String remark) {
        TradeOrderDO updated = advanceStatusInternal(order, OrderActionEnum.RAISE_FAIL_REFUND, operator, remark);
        if (StringUtils.hasText(remark)) {
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, updated.getId())
                    .set(TradeOrderDO::getCancelReason, remark));
        }
    }

    private void cancelOrderInternal(TradeOrderDO order, boolean inCoolingPaid, String reason, String operator) {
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
        TradeOrderDO updated = advanceStatusInternal(order, OrderActionEnum.CANCEL, operator, reason);
        if (StringUtils.hasText(reason)) {
            orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                    .eq(TradeOrderDO::getId, updated.getId())
                    .set(TradeOrderDO::getCancelReason, reason));
        }
        // 同步事件由 SettlementServiceImpl 在同事务内执行 FOR UPDATE 检查 PROCESSING 清算单
        eventPublisher.publishEvent(new OrderCancelledEvent(
                updated.getId(), updated.getOrderNo(), updated.getBizType(), operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirmCallbackPassAtomically(TradeOrderDO order, String operator, String remark) {
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, order.getId())
                .eq(TradeOrderDO::getCallbackConfirmed, 1)
                .set(TradeOrderDO::getCallbackConfirmed, 2)
                .set(TradeOrderDO::getCallbackTime, LocalDateTime.now())
                .set(TradeOrderDO::getCallbackOperator, operator)
                .set(TradeOrderDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception("回访确认状态已被并发修改");
        }
        OrderStatusEnum cur = OrderStatusEnum.valueOf(order.getStatus());
        insertLog(order, cur, cur, OrderActionEnum.CALLBACK_CONFIRM, operator,
                StringUtils.hasText(remark) ? remark : "风险越级冷静期回访确认通过");
    }

    @Transactional(rollbackFor = Exception.class)
    public void rejectCallbackAndCancelAtomically(TradeOrderDO order, String operator, String cancelReason) {
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, order.getId())
                .eq(TradeOrderDO::getCallbackConfirmed, 1)
                .set(TradeOrderDO::getCallbackConfirmed, 3)
                .set(TradeOrderDO::getCallbackTime, LocalDateTime.now())
                .set(TradeOrderDO::getCallbackOperator, operator)
                .set(TradeOrderDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception("回访确认状态已被并发修改");
        }
        boolean inCoolingPaid = OrderStatusEnum.PAID.name().equals(order.getStatus());
        order.setCallbackConfirmed(3);
        cancelOrderInternal(order, inCoolingPaid, cancelReason, operator);
    }

    @Transactional(rollbackFor = Exception.class)
    public void markOrderHugeDeferredAtomically(TradeOrderDO order, LocalDate newApplyDate, LocalDate newConfirmDate,
                                                Integer hugeFlag, String operator, String logRemark) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, order.getId())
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

    @Transactional(rollbackFor = Exception.class)
    public TradeOrderDO insertSplitDeferredOrderAtomically(TradeOrderDO sub, String sourceOrderNo,
                                                           BigDecimal deferredShares, String operator) {
        orderMapper.insert(sub);
        insertLog(sub, null, OrderStatusEnum.SUBMIT, OrderActionEnum.HUGE_REDEEM, operator,
                "由原单 " + sourceOrderNo + " 按比例确认后余下 " + deferredShares + " 份顺延生成");
        return sub;
    }

    @Transactional(rollbackFor = Exception.class)
    public void markOrderReversedAtomically(TradeOrderDO order, OrderStatusEnum from, String operator, String remark) {
        int updated = orderMapper.update(null, new LambdaUpdateWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getId, order.getId())
                .eq(TradeOrderDO::getStatus, from.name())
                .set(TradeOrderDO::getStatus, OrderStatusEnum.CANCELLED.name())
                .set(TradeOrderDO::getCancelReason, remark)
                .set(TradeOrderDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
        }
        insertLog(order, from, OrderStatusEnum.CANCELLED, OrderActionEnum.REVERSE, operator, remark);
    }

    @Transactional(rollbackFor = Exception.class)
    public TradeOrderDO advanceStatusAtomically(TradeOrderDO order, OrderActionEnum action,
                                                String operator, String remark) {
        return advanceStatusInternal(order, action, operator, remark);
    }

    private TradeOrderDO advanceStatusInternal(TradeOrderDO order, OrderActionEnum action, String operator, String remark) {
        Long orderId = order.getId();
        OrderStatusEnum from = OrderStatusEnum.valueOf(order.getStatus());
        OrderStatusEnum to = targetOf(order, from, action);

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

    private static OrderStatusEnum targetOf(TradeOrderDO order, OrderStatusEnum from, OrderActionEnum action) {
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
            case PAYOUT_BOUNCE -> {
                if (purchase || from != OrderStatusEnum.COMPLETED) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.CONFIRMED;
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
            case RAISE_FAIL_REFUND -> {
                if (!purchase || (from != OrderStatusEnum.SUBMIT && from != OrderStatusEnum.PAID)) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.CANCELLED;
            }
            case CANCEL -> {
                if (from.isFinal()) {
                    throw ErrorCodeConstants.ORDER_ALREADY_FINAL.exception();
                }
                boolean coolingPaid = from == OrderStatusEnum.PAID && Integer.valueOf(1).equals(order.getCallbackConfirmed());
                if (from != OrderStatusEnum.SUBMIT && !coolingPaid) {
                    throw ErrorCodeConstants.ORDER_STATUS_TRANSFER_INVALID.exception();
                }
                yield OrderStatusEnum.CANCELLED;
            }
        };
    }
}
