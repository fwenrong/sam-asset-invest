package com.sam.invest.settlement.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.enums.ErrorCodeConstants;
import com.sam.invest.settlement.service.BankTransactionService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 清算单据状态机原子事务 Manager：仅承载受条件守卫保护的清算单与资金/订单联动提交。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SettlementManager {

    private static final int BIZ_PURCHASE_BILL = 0;
    private static final int BIZ_REDEEM_BILL = 1;
    private static final int SOURCE_ORDER = 0;
    private static final int SOURCE_RAISE_REFUND = 2;
    private static final int SOURCE_LIQUIDATION = 3;

    private final SettlementBillMapper billMapper;
    private final TradeOrderService tradeOrderService;
    private final CustomerFundAccountService fundAccountService;
    private final BankTransactionService bankTransactionService;
    private final ObjectProvider<BankGatewayService> bankGatewayServiceProvider;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean insertPurchaseBillNewTx(SettlementBillDO bill) {
        try {
            billMapper.insert(bill);
            return true;
        } catch (DuplicateKeyException ex) {
            log.info("[insertPurchaseBillNewTx] bill exists for orderId={}, skipped", bill.getOrderId());
            return false;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelPendingBillsOnOrderCancel(Long orderId, String orderNo, String operator) {
        if (billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId)
                .last("FOR UPDATE")).stream().anyMatch(bill -> "PROCESSING".equals(bill.getStatus()))) {
            throw new ServiceException(409, "清算指令在途，需查证资金结果后再撤单");
        }
        int cancelled = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId)
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getStatus, "CANCELLED")
                .set(SettlementBillDO::getRemark, "关联订单撤单：" + orderNo)
                .set(SettlementBillDO::getUpdater, operator));
        if (cancelled > 0) {
            log.info("[cancelPendingBillsOnOrderCancel] cancelled {} pending bills for orderNo={}", cancelled, orderNo);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean claimGatewayBillAtomically(Long billId, String status) {
        if ("PROCESSING".equals(status) || "TRANSFERRED".equals(status)
                || "ARRIVED".equals(status) || "COMPLETED".equals(status)) {
            return false;
        }
        if (!"PENDING".equals(status)) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        return billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getStatus, "PROCESSING")) > 0;
    }

    @Transactional(rollbackFor = Exception.class)
    public void releaseClaimedBillAtomically(Long billId, String failReason, String operator) {
        String note = StringUtils.hasText(failReason)
                ? (failReason.length() > 280 ? failReason.substring(0, 280) : failReason)
                : null;
        billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
                .eq(SettlementBillDO::getStatus, "PROCESSING")
                .set(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(note != null, SettlementBillDO::getFailReason, note)
                .set(SettlementBillDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void finishMockTransferAtomically(SettlementBillDO bill, String channelName,
                                             String channelTxnNo, String operator) {
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .eq(SettlementBillDO::getStatus, "PROCESSING")
                .set(SettlementBillDO::getStatus, "TRANSFERRED")
                .set(SettlementBillDO::getChannelName, channelName)
                .set(SettlementBillDO::getChannelCode, "mock")
                .set(SettlementBillDO::getChannelTxnNo, channelTxnNo)
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getConfirmTime, LocalDateTime.now())
                .set(SettlementBillDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        bankTransactionService.recordOutflow(bill, channelTxnNo, channelName);
    }

    @Transactional(rollbackFor = Exception.class)
    public void finishGatewayTransferAtomically(SettlementBillDO bill,
                                                BankGatewayService.GatewaySubmitOutcome outcome,
                                                String operator) {
        String nextStatus = outcome.asyncProcessing() ? "PROCESSING" : "TRANSFERRED";
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .eq(SettlementBillDO::getStatus, "PROCESSING")
                .set(SettlementBillDO::getStatus, nextStatus)
                .set(SettlementBillDO::getChannelCode, outcome.channelCode())
                .set(SettlementBillDO::getChannelName, outcome.channelName())
                .set(SettlementBillDO::getChannelTxnNo, outcome.gatewayTxnNo())
                .set(SettlementBillDO::getAsyncFlag, outcome.asyncProcessing() ? 1 : 0)
                .set(SettlementBillDO::getFailReason, null)
                .set(SettlementBillDO::getConfirmTime, LocalDateTime.now())
                .set(SettlementBillDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        if (!outcome.asyncProcessing()) {
            bankTransactionService.recordOutflow(bill, outcome.gatewayTxnNo(), outcome.channelName());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void finishGatewayWithholdAtomically(SettlementBillDO bill,
                                                BankGatewayService.GatewaySubmitOutcome outcome,
                                                String operator) {
        String nextStatus = outcome.asyncProcessing() ? "PROCESSING" : "PENDING";
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .eq(SettlementBillDO::getStatus, "PROCESSING")
                .set(SettlementBillDO::getStatus, nextStatus)
                .set(SettlementBillDO::getChannelCode, outcome.channelCode())
                .set(SettlementBillDO::getChannelName, outcome.channelName())
                .set(SettlementBillDO::getChannelTxnNo, outcome.gatewayTxnNo())
                .set(SettlementBillDO::getAsyncFlag, outcome.asyncProcessing() ? 1 : 0)
                .set(SettlementBillDO::getFailReason, null)
                .set(SettlementBillDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        if (!outcome.asyncProcessing()) {
            confirmArrivalAtomically(billMapper.selectById(bill.getId()), operator);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirmArrivalAtomically(SettlementBillDO bill, String operator) {
        LocalDateTime now = LocalDateTime.now();
        LambdaUpdateWrapper<SettlementBillDO> guard = new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .in(SettlementBillDO::getStatus, "PENDING", "PROCESSING")
                .set(SettlementBillDO::getStatus, "ARRIVED")
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getConfirmTime, now)
                .set(SettlementBillDO::getUpdater, operator);
        if (billMapper.update(null, guard) == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        if ("PROCESSING".equals(bill.getStatus())) {
            BankGatewayService gw = bankGatewayServiceProvider.getIfAvailable();
            if (gw != null) {
                gw.settleMatchedBillGatewayTxn(bill.getId(), null, "CONFIRM_ARRIVAL");
            }
        }
        if (bill.getSourceType() == SOURCE_ORDER && bill.getOrderId() != null) {
            TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
            if (order.getFundAccountId() != null) {
                fundAccountService.deductFrozenForPurchase(
                        order.getFundAccountId(), bill.getAmount(), order.getOrderNo(), bill.getBillNo());
            }
            tradeOrderService.advanceStatus(bill.getOrderId(), OrderActionEnum.PAY_CONFIRM, operator, "缴款到账 " + bill.getBillNo());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void confirmPayoutArrivalAtomically(SettlementBillDO bill, String operator) {
        LambdaUpdateWrapper<SettlementBillDO> guard = new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .in(SettlementBillDO::getStatus, "TRANSFERRED", "PROCESSING")
                .set(SettlementBillDO::getStatus, "COMPLETED")
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getConfirmTime, LocalDateTime.now())
                .set(SettlementBillDO::getUpdater, operator);
        if (billMapper.update(null, guard) == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        if ("PROCESSING".equals(bill.getStatus())) {
            BankGatewayService gw = bankGatewayServiceProvider.getIfAvailable();
            if (gw != null) {
                gw.settleMatchedBillGatewayTxn(bill.getId(), null, "PAYOUT_CONFIRM");
            }
        }
        Long preferredAccId = null;
        if (bill.getSourceType() == SOURCE_ORDER && bill.getOrderId() != null) {
            TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
            preferredAccId = order.getFundAccountId();
            tradeOrderService.advanceStatus(bill.getOrderId(), OrderActionEnum.PAYOUT_DONE, operator, "返款到账 " + bill.getBillNo());
        }
        int srcType = bill.getSourceType() == null ? 0 : bill.getSourceType();
        String bizType = switch (srcType) {
            case 1 -> "DIVIDEND_INFLOW";
            case 3 -> "LIQUIDATE_INFLOW";
            default -> "REDEEM_INFLOW";
        };
        String inflowRemark = switch (srcType) {
            case 1 -> "现金分红到账 " + bill.getBillNo();
            case 3 -> "产品清盘结算返款到账 " + bill.getBillNo();
            default -> "赎回返款到账 " + bill.getBillNo();
        };
        fundAccountService.creditInflow(
                bill.getCustomerId(), preferredAccId, bizType, bill.getAmount(),
                bill.getOrderNo(), bill.getBillNo(), inflowRemark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void completeBillFromGatewayAtomically(SettlementBillDO bill, String providerTxnNo,
                                                  String source, String operator) {
        if (bill.getBizType() != null && bill.getBizType() == BIZ_PURCHASE_BILL) {
            if ("PENDING".equals(bill.getStatus()) || "PROCESSING".equals(bill.getStatus())) {
                confirmArrivalAtomically(bill, operator);
            }
            return;
        }
        if ("PROCESSING".equals(bill.getStatus()) || "TRANSFERRED".equals(bill.getStatus())) {
            if (StringUtils.hasText(providerTxnNo) && StringUtils.hasText(bill.getChannelAccountNo())) {
                bankTransactionService.recordOutflow(bill, providerTxnNo.trim(),
                        StringUtils.hasText(bill.getChannelName()) ? bill.getChannelName() : source);
            }
            SettlementBillDO refreshed = billMapper.selectById(bill.getId());
            if (refreshed != null && ("PROCESSING".equals(refreshed.getStatus()) || "TRANSFERRED".equals(refreshed.getStatus()))) {
                confirmPayoutArrivalAtomically(refreshed, operator);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void bounceBillFromGatewayAtomically(SettlementBillDO bill, String reason,
                                                String newRemark, String operator) {
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .in(SettlementBillDO::getStatus, "PROCESSING", "TRANSFERRED")
                .set(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getFailReason, reason)
                .set(SettlementBillDO::getBounceTime, LocalDateTime.now())
                .set(SettlementBillDO::getRemark, newRemark)
                .set(SettlementBillDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        log.warn("[bounceBillFromGateway] billNo={} bounced back to PENDING: {}", bill.getBillNo(), reason);
    }

    @Transactional(rollbackFor = Exception.class)
    public SettlementBillDO insertRedeemBillIdempotentAtomically(SettlementBillDO bill, Long orderId) {
        try {
            billMapper.insert(bill);
            return bill;
        } catch (DuplicateKeyException ex) {
            return billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public SettlementBillDO insertDividendBillIdempotentAtomically(SettlementBillDO bill, Long dividendDetailId) {
        try {
            billMapper.insert(bill);
            return bill;
        } catch (DuplicateKeyException ex) {
            return billMapper.selectByDividendDetailId(dividendDetailId);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean adjustPendingRedeemBillAmountAtomically(Long billId, Long newAmountFen,
                                                           String reason, String operator) {
        return billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getAmount, newAmountFen)
                .set(SettlementBillDO::getRemark, reason)
                .set(SettlementBillDO::getUpdater, operator)) > 0;
    }

    @Transactional(rollbackFor = Exception.class)
    public void cancelPendingBillsByOrderIdAtomically(Long orderId, String reason, String operator) {
        billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId)
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getStatus, "CANCELLED")
                .set(SettlementBillDO::getRemark, reason)
                .set(SettlementBillDO::getUpdater, operator));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean refundPaidRaiseOrderNewTx(TradeOrderDO order, SettlementBillDO refundBill,
                                             long interestFen, String reason, String operator) {
        if ("CANCELLED".equals(order.getStatus())) {
            return false;
        }
        boolean hasProcessing = billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, order.getId())
                .last("FOR UPDATE"))
                .stream().anyMatch(b -> "PROCESSING".equals(b.getStatus()));
        if (hasProcessing) {
            throw new ServiceException(409, "原认购款存在处理中网关指令，无法同步退款");
        }
        if (billMapper.selectByOrderId(order.getId(), BIZ_REDEEM_BILL) != null
                || billMapper.selectBySourceRef(SOURCE_RAISE_REFUND, order.getOrderNo()) != null) {
            return false;
        }
        try {
            billMapper.insert(refundBill);
        } catch (DuplicateKeyException ex) {
            return false;
        }
        String inflowNote = "募集失败自动退款（本金+利息¥"
                + com.sam.invest.common.util.MoneyUtil.toYuanPlain(interestFen) + "）：" + order.getOrderNo();
        fundAccountService.creditInflow(
                order.getCustomerId(),
                order.getFundAccountId(),
                "RAISE_FAIL_REFUND",
                refundBill.getAmount(),
                order.getOrderNo(),
                refundBill.getBillNo(),
                inflowNote);
        tradeOrderService.markRaiseFailRefunded(order.getId(), operator, reason);
        return true;
    }

    @Transactional(rollbackFor = Exception.class)
    public SettlementBillDO insertLiquidationBillIdempotentAtomically(SettlementBillDO bill) {
        try {
            billMapper.insert(bill);
            return bill;
        } catch (DuplicateKeyException ex) {
            return billMapper.selectBySourceRef(SOURCE_LIQUIDATION, bill.getSourceRefNo());
        }
    }
}
