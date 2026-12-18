package com.sam.invest.settlement.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBounceReversalDO;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBounceReversalMapper;
import com.sam.invest.settlement.enums.ErrorCodeConstants;
import com.sam.invest.settlement.service.BankTransactionService;
import com.sam.invest.settlement.service.FinVoucherService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.settlement.service.port.ProductFeeSettledPort;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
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
    private static final int SOURCE_PRODUCT_FEE = 4;

    private final SettlementBillMapper billMapper;
    private final SettlementBounceReversalMapper bounceReversalMapper;
    private final BankTransactionMapper bankTransactionMapper;
    private final BankGatewayTxnMapper gatewayTxnMapper;
    private final TradeOrderService tradeOrderService;
    private final CustomerFundAccountService fundAccountService;
    private final BankTransactionService bankTransactionService;
    private final ObjectProvider<BankGatewayService> bankGatewayServiceProvider;
    private final ObjectProvider<ProductFeeSettledPort> productFeeSettledPortProvider;
    private final ObjectProvider<FinVoucherService> finVoucherServiceProvider;
    private final ApplicationEventPublisher eventPublisher;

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
        if ("BOUNCE_HOLD".equals(status)) {
            throw new ServiceException(409, "当前单据存在跨日退票待追回资金，请先完成客户余额回冲后再划款");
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
        FinVoucherService voucherSvc = finVoucherServiceProvider.getIfAvailable();
        if (voucherSvc != null) {
            voucherSvc.postPurchaseArrivalVoucher(bill, operator);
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
        if (srcType == SOURCE_PRODUCT_FEE) {
            ProductFeeSettledPort port = productFeeSettledPortProvider.getIfAvailable();
            if (port != null) {
                port.markFeeAccrualsSettled(bill.getBillNo(), bill.getSourceRefNo(), operator);
            }
            FinVoucherService voucherSvc = finVoucherServiceProvider.getIfAvailable();
            if (voucherSvc != null) {
                voucherSvc.postPayoutSettledVoucher(bill, operator);
            }
            return;
        }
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
        FinVoucherService voucherSvc = finVoucherServiceProvider.getIfAvailable();
        if (voucherSvc != null) {
            voucherSvc.postPayoutSettledVoucher(bill, operator);
        }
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
    public SettlementBounceReversalDO bounceBillFromGatewayAtomically(SettlementBillDO bill, String reversalNo,
                                                                    String bounceChannel, String reason,
                                                                    String newRemark, String operator) {
        SettlementBillDO locked = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .last("FOR UPDATE"));
        if (locked == null) {
            throw ErrorCodeConstants.BILL_NOT_EXISTS.exception();
        }
        if (Integer.valueOf(BIZ_PURCHASE_BILL).equals(locked.getBizType())) {
            int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                    .eq(SettlementBillDO::getId, locked.getId())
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
            return null;
        }

        String origStatus = locked.getStatus();
        if (!"PROCESSING".equals(origStatus) && !"TRANSFERRED".equals(origStatus) && !"COMPLETED".equals(origStatus)) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }

        LocalDateTime now = LocalDateTime.now();
        boolean crossDay = "COMPLETED".equals(origStatus)
                || (locked.getConfirmTime() != null && locked.getConfirmTime().toLocalDate().isBefore(LocalDate.now()));

        // 1. 同步未关闭或已终态的网关指令至 BOUNCED，并定位关联网关流水号
        BankGatewayTxnDO linkedGw = gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getBizType, "BILL_PAYOUT")
                .eq(BankGatewayTxnDO::getRefId, locked.getId())
                .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING", "SUCCESS", "BOUNCED")
                .orderByDesc(BankGatewayTxnDO::getId)
                .last("LIMIT 1"));
        if (linkedGw != null && !"BOUNCED".equals(linkedGw.getStatus())) {
            gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                    .eq(BankGatewayTxnDO::getId, linkedGw.getId())
                    .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING", "SUCCESS")
                    .set(BankGatewayTxnDO::getStatus, "BOUNCED")
                    .set(BankGatewayTxnDO::getFailReason, reason)
                    .set(BankGatewayTxnDO::getSettledTime, now)
                    .set(BankGatewayTxnDO::getUpdater, operator));
        }

        // 2. 若已记出账银行流水，自动生成关联入金冲正回流凭证（TP-...）以轧平产品专户银行流水
        BankTransactionDO origFlow = bankTransactionMapper.selectLatestUnreversedOutflow(
                locked.getId(), locked.getChannelTxnNo());
        String reversalBankTxnNo = null;
        String origBankTxnNo = null;
        if (origFlow != null) {
            origBankTxnNo = origFlow.getTxnNo();
            if ("UNMATCHED".equals(origFlow.getStatus())) {
                bankTransactionMapper.update(null, new LambdaUpdateWrapper<BankTransactionDO>()
                        .eq(BankTransactionDO::getId, origFlow.getId())
                        .eq(BankTransactionDO::getStatus, "UNMATCHED")
                        .set(BankTransactionDO::getStatus, "MATCHED")
                        .set(BankTransactionDO::getBillId, locked.getId())
                        .set(BankTransactionDO::getMatchedTime, now)
                        .set(BankTransactionDO::getUpdater, operator));
            }
            reversalBankTxnNo = "TP-" + reversalNo;
            BankTransactionDO revFlow = new BankTransactionDO();
            revFlow.setTxnNo(reversalBankTxnNo);
            revFlow.setDirection(0);
            revFlow.setAmount(origFlow.getAmount());
            revFlow.setAccountNo(origFlow.getAccountNo());
            revFlow.setCounterAccountNo(origFlow.getCounterAccountNo());
            revFlow.setCounterAccountName(origFlow.getCounterAccountName());
            revFlow.setProductId(origFlow.getProductId() != null ? origFlow.getProductId() : locked.getProductId());
            String flowSummary = "退票自动冲正回流 [" + reversalNo + "] 冲原流水 " + origBankTxnNo + " / " + locked.getBillNo();
            revFlow.setSummary(flowSummary.length() > 195 ? flowSummary.substring(0, 195) : flowSummary);
            revFlow.setTxnTime(now);
            revFlow.setChannel(StringUtils.hasText(origFlow.getChannel()) ? origFlow.getChannel() : "bounce-reversal");
            revFlow.setStatus("MATCHED");
            revFlow.setBillId(locked.getId());
            revFlow.setMatchedTime(now);
            revFlow.setCreator(operator);
            revFlow.setUpdater(operator);
            bankTransactionMapper.insert(revFlow);
        }

        // 3. 若单据已终态入账，回冲客户资金台账（费用划付除外）并回退上游订单 / 费用核销状态
        int srcType = locked.getSourceType() == null ? 0 : locked.getSourceType();
        TradeOrderDO linkedOrder = (srcType == SOURCE_ORDER && locked.getOrderId() != null)
                ? tradeOrderService.getValidOrder(locked.getOrderId()) : null;
        String fundReversalTxnNo = null;
        boolean clawbackPending = false;
        if (srcType != SOURCE_PRODUCT_FEE) {
            Long preferredAccId = linkedOrder != null ? linkedOrder.getFundAccountId() : null;
            CustomerFundAccountService.BounceReversalResult fundRev = fundAccountService.reversePayoutInflow(
                    locked.getCustomerId(), preferredAccId, locked.getOrderNo(), locked.getBillNo(), reversalNo, reason);
            fundReversalTxnNo = fundRev.reversalTxnNo();
            clawbackPending = fundRev.hasCreditedEntry() && !fundRev.reversed();
        }

        int orderRolledBack = 0;
        int feeRolledBack = 0;
        if (!clawbackPending) {
            if (linkedOrder != null && "COMPLETED".equals(linkedOrder.getStatus())) {
                tradeOrderService.advanceStatus(linkedOrder.getId(), OrderActionEnum.PAYOUT_BOUNCE, operator,
                        "返款退票冲正回退 [" + reversalNo + "]：" + reason);
                orderRolledBack = 1;
            }
            if (srcType == SOURCE_PRODUCT_FEE) {
                ProductFeeSettledPort port = productFeeSettledPortProvider.getIfAvailable();
                if (port != null && port.revertFeeAccrualsFromBounce(locked.getBillNo(), operator) > 0) {
                    feeRolledBack = 1;
                }
            }
        }

        String nextBillStatus = clawbackPending ? "BOUNCE_HOLD" : "PENDING";
        int nextBounceCount = (locked.getBounceCount() == null ? 0 : locked.getBounceCount()) + 1;
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, locked.getId())
                .eq(SettlementBillDO::getStatus, origStatus)
                .set(SettlementBillDO::getStatus, nextBillStatus)
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getFailReason, reason)
                .set(SettlementBillDO::getBounceTime, now)
                .set(SettlementBillDO::getBounceCount, nextBounceCount)
                .set(SettlementBillDO::getLastReversalNo, reversalNo)
                .set(SettlementBillDO::getRemark, newRemark)
                .set(SettlementBillDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }

        SettlementBounceReversalDO reversal = new SettlementBounceReversalDO();
        reversal.setReversalNo(reversalNo);
        reversal.setBillId(locked.getId());
        reversal.setBillNo(locked.getBillNo());
        reversal.setBizType(locked.getBizType());
        reversal.setSourceType(srcType);
        reversal.setOrderId(locked.getOrderId());
        reversal.setOrderNo(locked.getOrderNo());
        reversal.setCustomerId(locked.getCustomerId() != null ? locked.getCustomerId() : 0L);
        reversal.setCustomerName(locked.getCustomerName() != null ? locked.getCustomerName() : "");
        reversal.setProductId(locked.getProductId() != null ? locked.getProductId()
                : (linkedOrder != null ? linkedOrder.getProductId() : null));
        reversal.setAmount(locked.getAmount());
        reversal.setOrigBillStatus(origStatus);
        reversal.setCrossDayFlag(crossDay ? 1 : 0);
        reversal.setGatewayTxnNo(linkedGw != null ? linkedGw.getGatewayTxnNo() : locked.getChannelTxnNo());
        reversal.setOrigBankTxnNo(origBankTxnNo);
        reversal.setReversalBankTxnNo(reversalBankTxnNo);
        reversal.setFundReversalTxnNo(fundReversalTxnNo);
        reversal.setOrderRolledBack(orderRolledBack);
        reversal.setFeeRolledBack(feeRolledBack);
        reversal.setBounceChannel(bounceChannel);
        reversal.setBounceReason(reason);
        reversal.setStatus(clawbackPending ? "CLAWBACK_PENDING" : "COMPLETED");
        reversal.setOrgCode(DataScopeServiceImpl.normalizeOrg(locked.getOrgCode()));
        reversal.setBounceTime(now);
        reversal.setOperatorName(operator);
        reversal.setCreator(operator);
        reversal.setUpdater(operator);
        bounceReversalMapper.insert(reversal);

        if (origBankTxnNo != null || "COMPLETED".equals(origStatus)) {
            FinVoucherService voucherSvc = finVoucherServiceProvider.getIfAvailable();
            if (voucherSvc != null) {
                voucherSvc.postBounceReversalVoucher(locked, reversalNo, operator);
            }
        }

        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_SETTLE)
                .eventType("PAYOUT_BOUNCE_REVERSAL")
                .severity(RealtimeEventCmd.SEV_CRITICAL)
                .bizNo(reversalNo)
                .orgCode(reversal.getOrgCode())
                .title((crossDay ? "跨日退票冲正" : "退票冲正") + (clawbackPending ? "（待追回余额）：" : "完成：") + locked.getBillNo())
                .detail("凭证=" + reversalNo + " · 原状态=" + origStatus + " · 冲正流水="
                        + (reversalBankTxnNo != null ? reversalBankTxnNo : "无") + " · " + reason)
                .targetPath("/settlement")
                .build());

        log.warn("[bounceBillFromGateway] billNo={} origStatus={} -> {}, reversalNo={}, bankRev={}, fundRev={}",
                locked.getBillNo(), origStatus, nextBillStatus, reversalNo, reversalBankTxnNo, fundReversalTxnNo);
        return reversal;
    }

    @Transactional(rollbackFor = Exception.class)
    public SettlementBounceReversalDO retryBounceClawbackAtomically(SettlementBounceReversalDO rev, String operator) {
        SettlementBounceReversalDO lockedRev = bounceReversalMapper.selectOne(
                new LambdaQueryWrapper<SettlementBounceReversalDO>()
                        .eq(SettlementBounceReversalDO::getId, rev.getId())
                        .last("FOR UPDATE"));
        if (lockedRev == null) {
            throw new ServiceException(404, "退票冲正凭证不存在");
        }
        if ("COMPLETED".equals(lockedRev.getStatus())) {
            return lockedRev;
        }
        SettlementBillDO bill = billMapper.selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, lockedRev.getBillId())
                .last("FOR UPDATE"));
        if (bill == null) {
            throw ErrorCodeConstants.BILL_NOT_EXISTS.exception();
        }
        TradeOrderDO linkedOrder = (bill.getSourceType() != null && bill.getSourceType() == SOURCE_ORDER && bill.getOrderId() != null)
                ? tradeOrderService.getValidOrder(bill.getOrderId()) : null;
        Long preferredAccId = linkedOrder != null ? linkedOrder.getFundAccountId() : null;
        CustomerFundAccountService.BounceReversalResult fundRev = fundAccountService.reversePayoutInflow(
                bill.getCustomerId(), preferredAccId, bill.getOrderNo(), bill.getBillNo(),
                lockedRev.getReversalNo(), lockedRev.getBounceReason());
        if (!fundRev.reversed()) {
            throw new ServiceException(409, fundRev.message());
        }
        int orderRolledBack = lockedRev.getOrderRolledBack() != null ? lockedRev.getOrderRolledBack() : 0;
        if (linkedOrder != null && "COMPLETED".equals(linkedOrder.getStatus())) {
            tradeOrderService.advanceStatus(linkedOrder.getId(), OrderActionEnum.PAYOUT_BOUNCE, operator,
                    "跨日退票余额追回成功回退 [" + lockedRev.getReversalNo() + "]");
            orderRolledBack = 1;
        }
        billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .eq(SettlementBillDO::getStatus, "BOUNCE_HOLD")
                .set(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getUpdater, operator));
        bounceReversalMapper.update(null, new LambdaUpdateWrapper<SettlementBounceReversalDO>()
                .eq(SettlementBounceReversalDO::getId, lockedRev.getId())
                .eq(SettlementBounceReversalDO::getStatus, "CLAWBACK_PENDING")
                .set(SettlementBounceReversalDO::getStatus, "COMPLETED")
                .set(SettlementBounceReversalDO::getFundReversalTxnNo, fundRev.reversalTxnNo())
                .set(SettlementBounceReversalDO::getOrderRolledBack, orderRolledBack)
                .set(SettlementBounceReversalDO::getUpdater, operator));
        return bounceReversalMapper.selectById(lockedRev.getId());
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
        java.util.List<SettlementBillDO> existing = billMapper.selectList(
                new LambdaQueryWrapper<SettlementBillDO>()
                        .eq(SettlementBillDO::getOrderId, orderId)
                        .eq(SettlementBillDO::getBizType, BIZ_REDEEM_BILL));
        for (SettlementBillDO b : existing) {
            String st = b.getStatus();
            if ("PROCESSING".equals(st) || "TRANSFERRED".equals(st)
                    || "COMPLETED".equals(st) || "BOUNCE_HOLD".equals(st)) {
                throw new ServiceException(409,
                        "关联赎回返款单已进入处理中或已放款完成（" + b.getBillNo() + " / " + st
                                + "），禁止直接红冲；请先取消划款或完成退票资金回冲");
            }
        }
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
        return insertSourceRefBillIdempotentAtomically(bill, SOURCE_LIQUIDATION);
    }

    @Transactional(rollbackFor = Exception.class)
    public SettlementBillDO insertSourceRefBillIdempotentAtomically(SettlementBillDO bill, int sourceType) {
        try {
            billMapper.insert(bill);
            return bill;
        } catch (DuplicateKeyException ex) {
            return billMapper.selectBySourceRef(sourceType, bill.getSourceRefNo());
        }
    }
}
