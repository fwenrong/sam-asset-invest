package com.sam.invest.settlement.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.channel.BankChannel;
import com.sam.invest.settlement.channel.TransferInstruction;
import com.sam.invest.settlement.channel.TransferResult;
import com.sam.invest.settlement.gateway.SamGatewayProperties;
import com.sam.invest.settlement.dal.dataobject.BillAggRow;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBounceReversalDO;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBounceReversalMapper;
import com.sam.invest.settlement.enums.ErrorCodeConstants;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.settlement.service.manager.SettlementManager;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.event.OrderCancelledEvent;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 清算单据状态机。
 *
 * <p>并发安全同订单域：单据状态推进一律「update ... where status = 期望原态」；
 * 与订单的联动在同一事务内完成，任一侧失败整体回滚，避免资金与状态不一致。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettlementServiceImpl implements SettlementService {

    private static final int BIZ_PURCHASE_BILL = 0;
    private static final int BIZ_REDEEM_BILL = 1;
    private static final int SOURCE_ORDER = 0;
    private static final int SOURCE_DIVIDEND = 1;

    /** 单次补单上限：防止百万级积压时页面加载触发巨型事务 */
    private static final int ENSURE_BATCH_LIMIT = 200;

    private final SettlementBillMapper billMapper;
    private final SettlementBounceReversalMapper bounceReversalMapper;
    private final TradeOrderService tradeOrderService;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final ProductService productService;
    private final BankChannel bankChannel;
    private final SamGatewayProperties gatewayProperties;
    private final SerialService serialService;
    private final ObjectProvider<BankGatewayService> bankGatewayServiceProvider;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final SettlementManager settlementManager;

    @Override
    public int ensurePurchaseBills() {
        List<Long> missingOrderIds = billMapper.selectOrderIdsMissingPurchaseBill(ENSURE_BATCH_LIMIT);
        if (missingOrderIds.isEmpty()) {
            return 0;
        }
        List<TradeOrderDO> orders = tradeOrderService.getOrderListByIds(missingOrderIds);
        int created = 0;
        for (TradeOrderDO order : orders) {
            SettlementBillDO bill = buildPurchaseBill(order);
            if (settlementManager.insertPurchaseBillNewTx(bill)) {
                created++;
            }
        }
        return created;
    }

    /** 监听订单撤单事件：同事务内作废关联的未决（PENDING）清算单据 */
    @EventListener
    public void onOrderCancelled(OrderCancelledEvent event) {
        settlementManager.cancelPendingBillsOnOrderCancel(event.orderId(), event.orderNo(), event.operator());
    }

    @Override
    public void confirmArrival(Long billId) {
        SettlementBillDO bill = getValidBill(billId);
        settlementManager.confirmArrivalAtomically(bill, getUsernameOrSystem());
    }

    @Override
    public void executeTransfer(Long billId) {
        executeTransfer(billId, null);
    }

    @Override
    public void executeTransfer(Long billId, String channelCode) {
        SettlementBillDO bill = getValidBill(billId);
        if (bill.getBizType() == null || bill.getBizType() != BIZ_REDEEM_BILL) {
            throw new ServiceException(400, "仅返款单可发起划款");
        }
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.PAYOUT_RELEASE, bill.getAmount(),
                "该返款单金额触发或策略开启双人复核，请先提交复核工单并在复核中心审批后放行");
        if (!settlementManager.claimGatewayBillAtomically(billId, bill.getStatus())) {
            return;
        }
        String operator = getUsernameOrSystem();
        BankGatewayService gateway = bankGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            if (!gatewayProperties.isAllowMock()) {
                settlementManager.releaseClaimedBillAtomically(billId, "生产环境严禁使用 MockBankChannel 模拟划款", operator);
                throw new ServiceException(503, "生产环境严禁使用 MockBankChannel 模拟划款");
            }
            TransferResult result;
            try {
                result = bankChannel.transfer(new TransferInstruction(
                        bill.getBillNo(), bill.getCustomerId(), bill.getCustomerName(),
                        bill.getBankName(), bill.getBankAccountNo(), bill.getAmount(),
                        bill.getChannelAccountNo(), bill.getChannelAccountName()));
            } catch (Exception ex) {
                settlementManager.releaseClaimedBillAtomically(billId, ex.getMessage(), operator);
                throw ex;
            }
            if (!result.success()) {
                settlementManager.releaseClaimedBillAtomically(billId, "通道划款失败：" + result.message(), operator);
                throw new ServiceException(400, "通道划款失败：" + result.message());
            }
            settlementManager.finishMockTransferAtomically(bill, bankChannel.name(), result.channelTxnNo(), operator);
            return;
        }

        BankGatewayService.GatewaySubmitOutcome outcome;
        try {
            outcome = gateway.submitBillOrder(bill, "BILL_PAYOUT", channelCode, "返款划款 " + bill.getBillNo());
        } catch (Exception ex) {
            settlementManager.releaseClaimedBillAtomically(billId, ex.getMessage(), operator);
            throw ex;
        }
        settlementManager.finishGatewayTransferAtomically(bill, outcome, operator);
    }

    @Override
    public void executeWithhold(Long billId, String channelCode) {
        SettlementBillDO bill = getValidBill(billId);
        if (bill.getBizType() == null || bill.getBizType() != BIZ_PURCHASE_BILL) {
            throw new ServiceException(400, "仅缴款单可发起银行代扣");
        }
        if (!settlementManager.claimGatewayBillAtomically(billId, bill.getStatus())) {
            return;
        }
        String operator = getUsernameOrSystem();
        BankGatewayService gateway = bankGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            settlementManager.confirmArrivalAtomically(bill, operator);
            return;
        }
        BankGatewayService.GatewaySubmitOutcome outcome;
        try {
            outcome = gateway.submitBillOrder(bill, "BILL_WITHHOLD", channelCode, "申购银行代扣 " + bill.getBillNo());
        } catch (Exception ex) {
            settlementManager.releaseClaimedBillAtomically(billId, ex.getMessage(), operator);
            throw ex;
        }
        settlementManager.finishGatewayWithholdAtomically(bill, outcome, operator);
    }

    @Override
    public void confirmPayoutArrival(Long billId) {
        SettlementBillDO bill = getValidBill(billId);
        settlementManager.confirmPayoutArrivalAtomically(bill, getUsernameOrSystem());
    }

    @Override
    public void completeBillFromGateway(Long billId, String providerTxnNo, String source) {
        if (billId == null) {
            return;
        }
        SettlementBillDO bill = getValidBill(billId);
        settlementManager.completeBillFromGatewayAtomically(bill, providerTxnNo, source, getUsernameOrSystem());
    }

    @Override
    public SettlementBounceReversalDO bounceBillFromGateway(Long billId, String failReason, String bounceChannel) {
        if (billId == null) {
            return null;
        }
        SettlementBillDO bill = getValidBill(billId);
        String reason = StringUtils.hasText(failReason) ? failReason.trim() : "银行通道退票冲正";
        if (reason.length() > 280) {
            reason = reason.substring(0, 280);
        }
        String newRemark = "退票冲正：" + reason;
        if (newRemark.length() > 195) {
            newRemark = newRemark.substring(0, 195);
        }
        String reversalNo = nextBillNo("TP");
        String channel = StringUtils.hasText(bounceChannel) ? bounceChannel.trim() : "GATEWAY";
        return settlementManager.bounceBillFromGatewayAtomically(
                bill, reversalNo, channel, reason, newRemark, getUsernameOrSystem());
    }

    @Override
    public SettlementBounceReversalDO retryBounceClawback(Long reversalId) {
        SettlementBounceReversalDO rev = bounceReversalMapper.selectById(reversalId);
        if (rev == null) {
            throw new ServiceException(404, "退票冲正凭证不存在");
        }
        dataScopeService.checkOrg(rev.getOrgCode());
        return settlementManager.retryBounceClawbackAtomically(rev, getUsernameOrSystem());
    }

    @Override
    public PageResult<SettlementBounceReversalDO> getBounceReversalPage(String status, String keyword,
                                                                        int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<SettlementBounceReversalDO> qw = new LambdaQueryWrapper<SettlementBounceReversalDO>()
                .eq(!scope.isAllOrg(), SettlementBounceReversalDO::getOrgCode, scope.getOrgCode())
                .eq(StringUtils.hasText(status), SettlementBounceReversalDO::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(SettlementBounceReversalDO::getReversalNo, keyword)
                        .or().like(SettlementBounceReversalDO::getBillNo, keyword)
                        .or().like(SettlementBounceReversalDO::getOrderNo, keyword)
                        .or().like(SettlementBounceReversalDO::getCustomerName, keyword))
                .orderByDesc(SettlementBounceReversalDO::getId);
        Page<SettlementBounceReversalDO> page = bounceReversalMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public SettlementBillDO createRedeemBill(Long orderId, Long dividendDetailId) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        SettlementBillDO exists = billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
        if (exists != null) {
            return exists;
        }
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("FK"));
        bill.setBizType(BIZ_REDEEM_BILL);
        bill.setSourceType(dividendDetailId != null ? SOURCE_DIVIDEND : SOURCE_ORDER);
        bill.setOrderId(orderId);
        bill.setOrderNo(order.getOrderNo());
        bill.setDividendDetailId(dividendDetailId);
        bill.setCustomerId(order.getCustomerId());
        bill.setCustomerName(order.getCustomerName());
        bill.setProductId(order.getProductId());
        bill.setAmount(order.getAmount());
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(order.getOrgCode()));
        fillBankInfo(bill, order.getCustomerId());
        fillChannelAccount(bill, order.getProductId());
        bill.setStatus("PENDING");
        return settlementManager.insertRedeemBillIdempotentAtomically(bill, orderId);
    }

    @Override
    public SettlementBillDO createDividendBill(Long dividendDetailId, Long customerId, String customerName,
                                               Long productId, Long amount) {
        SettlementBillDO exists = billMapper.selectByDividendDetailId(dividendDetailId);
        if (exists != null) {
            return exists;
        }
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("FK"));
        bill.setBizType(BIZ_REDEEM_BILL);
        bill.setSourceType(SOURCE_DIVIDEND);
        bill.setDividendDetailId(dividendDetailId);
        bill.setCustomerId(customerId);
        bill.setCustomerName(customerName);
        bill.setAmount(amount);
        fillBankInfo(bill, customerId);
        fillChannelAccount(bill, productId);
        bill.setStatus("PENDING");
        return settlementManager.insertDividendBillIdempotentAtomically(bill, dividendDetailId);
    }

    @Override
    public boolean refundPaidRaiseOrderNewTx(Long orderId, Long refundAmountFen, Long interestFen,
                                             String reason, String operator) {
        TradeOrderDO order = tradeOrderService.getValidOrder(orderId);
        if ("CANCELLED".equals(order.getStatus())) {
            return false;
        }
        long useAmount = refundAmountFen != null && refundAmountFen > 0 ? refundAmountFen : order.getAmount();
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("FK"));
        bill.setBizType(BIZ_REDEEM_BILL);
        bill.setSourceType(2);
        bill.setOrderId(order.getId());
        bill.setOrderNo(order.getOrderNo());
        bill.setSourceRefNo(order.getOrderNo());
        bill.setCustomerId(order.getCustomerId());
        bill.setCustomerName(order.getCustomerName());
        bill.setAmount(useAmount);
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(order.getOrgCode()));
        fillBankInfo(bill, order.getCustomerId());
        fillChannelAccount(bill, order.getProductId());
        bill.setStatus("COMPLETED");
        bill.setChannelName("募集失败自动退款");
        bill.setConfirmTime(java.time.LocalDateTime.now());
        bill.setRemark(reason);
        bill.setCreator(operator);
        bill.setUpdater(operator);
        return settlementManager.refundPaidRaiseOrderNewTx(
                order, bill, interestFen == null ? 0L : interestFen, reason, operator);
    }

    @Override
    public SettlementBillDO createLiquidationPayoutBill(Long customerId, String customerName, Long productId,
                                                        String orgCode, String confirmNo, Long amountFen,
                                                        String remark, String operator) {
        SettlementBillDO existing = billMapper.selectBySourceRef(3, confirmNo);
        if (existing != null) {
            return existing;
        }
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("FK"));
        bill.setBizType(BIZ_REDEEM_BILL);
        bill.setSourceType(3);
        bill.setSourceRefNo(confirmNo);
        bill.setProductId(productId);
        bill.setCustomerId(customerId);
        bill.setCustomerName(customerName);
        bill.setAmount(amountFen);
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(orgCode));
        fillBankInfo(bill, customerId);
        fillChannelAccount(bill, productId);
        bill.setStatus("PENDING");
        bill.setRemark(remark);
        bill.setCreator(operator);
        bill.setUpdater(operator);
        return settlementManager.insertLiquidationBillIdempotentAtomically(bill);
    }

    @Override
    public SettlementBillDO createProductFeePayoutBill(Long productId, String orgCode, String payeeName,
                                                       String payeeBankName, String payeeAccountNo,
                                                       String feeBatchNo, Long amountFen,
                                                       String remark, String operator) {
        SettlementBillDO existing = billMapper.selectBySourceRef(4, feeBatchNo);
        if (existing != null) {
            return existing;
        }
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("FK"));
        bill.setBizType(BIZ_REDEEM_BILL);
        bill.setSourceType(4);
        bill.setSourceRefNo(feeBatchNo);
        bill.setProductId(productId);
        bill.setCustomerId(0L);
        bill.setCustomerName(StringUtils.hasText(payeeName) ? payeeName : "管理人/托管人费用专户");
        bill.setBankName(StringUtils.hasText(payeeBankName) ? payeeBankName : "费用结算专户行");
        bill.setBankAccountNo(StringUtils.hasText(payeeAccountNo) ? payeeAccountNo : "FEE-" + productId);
        bill.setAmount(amountFen);
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(orgCode));
        fillChannelAccount(bill, productId);
        bill.setStatus("PENDING");
        bill.setRemark(remark);
        bill.setCreator(operator);
        bill.setUpdater(operator);
        return settlementManager.insertSourceRefBillIdempotentAtomically(bill, 4);
    }

    @Override
    public PageResult<SettlementBillDO> getBillPage(Integer bizType, String status, String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<SettlementBillDO> qw = new LambdaQueryWrapper<SettlementBillDO>()
                .eq(!scope.isAllOrg(), SettlementBillDO::getOrgCode, scope.getOrgCode())
                .eq(!scope.isAllOrg() && !scope.isBookRestricted(), SettlementBillDO::getBookCode, scope.getBookCode())
                .in(scope.isBookRestricted(), SettlementBillDO::getBookCode, scope.getAllowedBookCodes())
                .eq(bizType != null, SettlementBillDO::getBizType, bizType)
                .eq(StringUtils.hasText(status), SettlementBillDO::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(SettlementBillDO::getCustomerName, keyword)
                        .or().like(SettlementBillDO::getBillNo, keyword)
                        .or().like(SettlementBillDO::getOrderNo, keyword))
                .orderByDesc(SettlementBillDO::getId);
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.and(w -> w.isNull(SettlementBillDO::getOrderId)
                    .or().inSql(SettlementBillDO::getOrderId,
                            "SELECT o.id FROM trade_order o INNER JOIN product p ON o.product_id = p.id WHERE p.type IN (" + ptList + ")"));
        }
        Page<SettlementBillDO> page = billMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> getSummary() {
        // 单次聚合 SQL 替代 4 次全状态扫描（百万级单据友好，遵循机构与账套隔离）
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        List<BillAggRow> rows = (scope.isAllOrg() && !scope.isBookRestricted())
                ? billMapper.aggregateByBizStatus()
                : billMapper.aggregateByBizStatusScoped(
                        scope.isAllOrg() ? null : scope.getOrgCode(),
                        scope.isBookRestricted() ? scope.getAllowedBookCodes() : null);
        Map<String, Map<String, Object>> byKey = new HashMap<>();
        for (BillAggRow row : rows) {
            String key = (row.getBizType() == BIZ_PURCHASE_BILL ? "purchase" : "redeem")
                    + statusKeyOf(row.getStatus());
            Map<String, Object> item = byKey.computeIfAbsent(key, k -> new HashMap<>());
            item.put("count", row.getCnt() == null ? 0 : row.getCnt());
            item.put("amount", row.getTotal() == null ? 0L : row.getTotal());
        }
        Map<String, Object> result = new HashMap<>();
        result.put("purchasePending", byKey.getOrDefault("purchasePending", emptyAgg()));
        result.put("purchaseProcessing", byKey.getOrDefault("purchaseProcessing", emptyAgg()));
        result.put("purchaseArrived", byKey.getOrDefault("purchaseArrived", emptyAgg()));
        result.put("redeemPending", byKey.getOrDefault("redeemPending", emptyAgg()));
        result.put("redeemProcessing", byKey.getOrDefault("redeemProcessing", emptyAgg()));
        result.put("redeemTransferred", byKey.getOrDefault("redeemTransferred", emptyAgg()));
        result.put("redeemCompleted", byKey.getOrDefault("redeemCompleted", emptyAgg()));
        return result;
    }

    private String statusKeyOf(String status) {
        return switch (status) {
            case "PENDING" -> "Pending";
            case "PROCESSING" -> "Processing";
            case "ARRIVED" -> "Arrived";
            case "TRANSFERRED" -> "Transferred";
            case "COMPLETED" -> "Completed";
            default -> "Other";
        };
    }

    private Map<String, Object> emptyAgg() {
        Map<String, Object> item = new HashMap<>();
        item.put("count", 0);
        item.put("amount", 0L);
        return item;
    }

    private SettlementBillDO buildPurchaseBill(TradeOrderDO order) {
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("JK"));
        bill.setBizType(BIZ_PURCHASE_BILL);
        bill.setSourceType(SOURCE_ORDER);
        bill.setOrderId(order.getId());
        bill.setOrderNo(order.getOrderNo());
        bill.setCustomerId(order.getCustomerId());
        bill.setCustomerName(order.getCustomerName());
        bill.setProductId(order.getProductId());
        bill.setAmount(order.getAmount());
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(order.getOrgCode()));
        fillBankInfo(bill, order.getCustomerId());
        fillChannelAccount(bill, order.getProductId());
        bill.setStatus("PENDING");
        return bill;
    }

    /**
     * 产品侧账户：缴款单=募集户（应入账，缴款到账核对）；返款单=产品专户（出金，流水匹配键）。
     * 产品未配置对应账户时留空，匹配转人工。
     */
    private void fillChannelAccount(SettlementBillDO bill, Long productId) {
        ProductDO product = productService.getValidProduct(productId);
        if (bill.getProductId() == null) {
            bill.setProductId(product.getId());
        }
        if (!StringUtils.hasText(bill.getOrgCode()) && StringUtils.hasText(product.getOrgCode())) {
            bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(product.getOrgCode()));
        }
        bill.setBookCode(StringUtils.hasText(product.getBookCode())
                ? product.getBookCode()
                : dataScopeService.resolveBookForWrite(null, bill.getOrgCode()));
        boolean purchase = bill.getBizType() != null && bill.getBizType() == BIZ_PURCHASE_BILL;
        bill.setChannelBankName(purchase ? product.getRaiseBankName() : product.getProductBankName());
        bill.setChannelAccountNo(purchase ? product.getRaiseBankAccountNo() : product.getProductBankAccountNo());
        bill.setChannelAccountName(purchase ? product.getRaiseBankAccountName() : product.getProductBankAccountName());
    }

    /** 取客户第一张正常状态资金账户作为清算收付账户 */
    private void fillBankInfo(SettlementBillDO bill, Long customerId) {
        List<CustomerFundAccountDO> accounts = fundAccountMapper.selectListByCustomerId(customerId);
        accounts.stream().filter(a -> a.getStatus() == 0).findFirst().ifPresent(acc -> {
            bill.setBankName(acc.getBankName());
            bill.setBankAccountNo(acc.getBankAccountNo());
        });
    }

    private SettlementBillDO getValidBill(Long billId) {
        SettlementBillDO bill = billMapper.selectById(billId);
        if (bill == null) {
            throw ErrorCodeConstants.BILL_NOT_EXISTS.exception();
        }
        dataScopeService.checkOrg(bill.getOrgCode());
        if (StringUtils.hasText(bill.getBookCode())) {
            dataScopeService.checkBook(bill.getBookCode());
        }
        return bill;
    }

    @Override
    public SettlementBillDO getBillDetail(Long billId) {
        return getValidBill(billId);
    }

    @Override
    public SettlementBillDO getRedeemBillByOrderId(Long orderId) {
        return billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
    }

    @Override
    public boolean adjustPendingRedeemBillAmount(Long orderId, Long newAmountFen, String reason) {
        if (orderId == null || newAmountFen == null || newAmountFen < 0L) {
            return false;
        }
        SettlementBillDO bill = billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
        if (bill == null || !"PENDING".equals(bill.getStatus())) {
            return false;
        }
        return settlementManager.adjustPendingRedeemBillAmountAtomically(
                bill.getId(), newAmountFen, reason, getUsernameOrSystem());
    }

    private String nextBillNo(String prefix) {
        String key = serialService.dateKey(prefix);
        return key + serialService.nextFormatted(key, 8);
    }

    @Override
    public void cancelPendingBillsByOrderId(Long orderId, String reason) {
        if (orderId == null) {
            return;
        }
        settlementManager.cancelPendingBillsByOrderIdAtomically(orderId, reason, getUsernameOrSystem());
    }
}
