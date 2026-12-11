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
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.enums.ErrorCodeConstants;
import com.sam.invest.settlement.service.BankTransactionService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.event.OrderCancelledEvent;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
    private final TradeOrderService tradeOrderService;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final CustomerFundAccountService fundAccountService;
    private final ProductService productService;
    private final BankTransactionService bankTransactionService;
    private final BankChannel bankChannel;
    private final SamGatewayProperties gatewayProperties;
    private final SerialService serialService;
    private final ObjectProvider<BankGatewayService> bankGatewayServiceProvider;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int ensurePurchaseBills() {
        // SQL NOT EXISTS 精准扫描缺失缴款单的「待缴款」申购单，避免前 200 单已有单据时饿死后续订单
        List<Long> missingOrderIds = billMapper.selectOrderIdsMissingPurchaseBill(ENSURE_BATCH_LIMIT);
        if (missingOrderIds.isEmpty()) {
            return 0;
        }
        List<TradeOrderDO> orders = tradeOrderService.getOrderListByIds(missingOrderIds);
        int created = 0;
        for (TradeOrderDO order : orders) {
            try {
                createPurchaseBill(order);
                created++;
            } catch (DuplicateKeyException ex) {
                log.info("[ensurePurchaseBills] bill exists for orderId={}, skipped", order.getId());
            }
        }
        return created;
    }

    /** 监听订单撤单事件：同事务内作废关联的未决（PENDING）清算单据 */
    @EventListener
    public void onOrderCancelled(OrderCancelledEvent event) {
        if (billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, event.orderId())
                .last("FOR UPDATE")).stream().anyMatch(bill -> "PROCESSING".equals(bill.getStatus()))) {
            throw new ServiceException(409, "清算指令在途，需查证资金结果后再撤单");
        }
        int cancelled = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, event.orderId())
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getStatus, "CANCELLED")
                .set(SettlementBillDO::getRemark, "关联订单撤单：" + event.orderNo())
                .set(SettlementBillDO::getUpdater, event.operator()));
        if (cancelled > 0) {
            log.info("[onOrderCancelled] cancelled {} pending bills for orderNo={}", cancelled, event.orderNo());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmArrival(Long billId) {
        SettlementBillDO bill = getValidBill(billId);
        String operator = getUsernameOrSystem();
        LocalDateTime now = LocalDateTime.now();

        LambdaUpdateWrapper<SettlementBillDO> guard = new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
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
                gw.settleMatchedBillGatewayTxn(billId, null, "CONFIRM_ARRIVAL");
            }
        }
        // 申购订单 SUBMIT → PAID（同事务联动；失败整体回滚）+ 实时实扣资金账户冻结余额
        if (bill.getSourceType() == SOURCE_ORDER && bill.getOrderId() != null) {
            TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
            if (order.getFundAccountId() != null) {
                fundAccountService.deductFrozenForPurchase(
                        order.getFundAccountId(), bill.getAmount(), order.getOrderNo(), bill.getBillNo());
            }
            tradeOrderService.advanceStatus(bill.getOrderId(), OrderActionEnum.PAY_CONFIRM, operator, "缴款到账 " + bill.getBillNo());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void executeTransfer(Long billId) {
        executeTransfer(billId, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void executeTransfer(Long billId, String channelCode) {
        SettlementBillDO bill = getValidBill(billId);
        if (bill.getBizType() == null || bill.getBizType() != BIZ_REDEEM_BILL) {
            throw new ServiceException(400, "仅返款单可发起划款");
        }
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.PAYOUT_RELEASE, bill.getAmount(),
                "该返款单金额触发或策略开启双人复核，请先提交复核工单并在复核中心审批后放行");
        if (!claimGatewayBill(billId, bill.getStatus())) {
            return;
        }
        String operator = getUsernameOrSystem();
        BankGatewayService gateway = bankGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            if (!gatewayProperties.isAllowMock()) {
                throw new ServiceException(503, "生产环境严禁使用 MockBankChannel 模拟划款");
            }
            // 兜底旧同步模拟通道
            TransferResult result = bankChannel.transfer(new TransferInstruction(
                    bill.getBillNo(), bill.getCustomerId(), bill.getCustomerName(),
                    bill.getBankName(), bill.getBankAccountNo(), bill.getAmount(),
                    bill.getChannelAccountNo(), bill.getChannelAccountName()));
            if (!result.success()) {
                throw new ServiceException(400, "通道划款失败：" + result.message());
            }
            int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                    .eq(SettlementBillDO::getId, billId)
                    .eq(SettlementBillDO::getStatus, "PROCESSING")
                    .set(SettlementBillDO::getStatus, "TRANSFERRED")
                    .set(SettlementBillDO::getChannelName, bankChannel.name())
                    .set(SettlementBillDO::getChannelCode, "mock")
                    .set(SettlementBillDO::getChannelTxnNo, result.channelTxnNo())
                    .set(SettlementBillDO::getAsyncFlag, 0)
                    .set(SettlementBillDO::getConfirmTime, LocalDateTime.now())
                    .set(SettlementBillDO::getUpdater, operator));
            if (updated == 0) {
                throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
            }
            bankTransactionService.recordOutflow(bill, result.channelTxnNo(), bankChannel.name());
            return;
        }

        BankGatewayService.GatewaySubmitOutcome outcome = gateway.submitBillOrder(
                bill, "BILL_PAYOUT", channelCode, "返款划款 " + bill.getBillNo());
        String nextStatus = outcome.asyncProcessing() ? "PROCESSING" : "TRANSFERRED";
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void executeWithhold(Long billId, String channelCode) {
        SettlementBillDO bill = getValidBill(billId);
        if (bill.getBizType() == null || bill.getBizType() != BIZ_PURCHASE_BILL) {
            throw new ServiceException(400, "仅缴款单可发起银行代扣");
        }
        if (!claimGatewayBill(billId, bill.getStatus())) {
            return;
        }
        String operator = getUsernameOrSystem();
        BankGatewayService gateway = bankGatewayServiceProvider.getIfAvailable();
        if (gateway == null) {
            confirmArrival(billId);
            return;
        }
        BankGatewayService.GatewaySubmitOutcome outcome = gateway.submitBillOrder(
                bill, "BILL_WITHHOLD", channelCode, "申购银行代扣 " + bill.getBillNo());
        String nextStatus = outcome.asyncProcessing() ? "PROCESSING" : "PENDING";
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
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
            confirmArrival(billId);
        }
    }

    private boolean claimGatewayBill(Long billId, String status) {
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmPayoutArrival(Long billId) {
        SettlementBillDO bill = getValidBill(billId);
        String operator = getUsernameOrSystem();

        LambdaUpdateWrapper<SettlementBillDO> guard = new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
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
                gw.settleMatchedBillGatewayTxn(billId, null, "PAYOUT_CONFIRM");
            }
        }
        Long preferredAccId = null;
        if (bill.getSourceType() == SOURCE_ORDER && bill.getOrderId() != null) {
            TradeOrderDO order = tradeOrderService.getValidOrder(bill.getOrderId());
            preferredAccId = order.getFundAccountId();
            tradeOrderService.advanceStatus(bill.getOrderId(), OrderActionEnum.PAYOUT_DONE, operator, "返款到账 " + bill.getBillNo());
        }
        String bizType = bill.getSourceType() == SOURCE_DIVIDEND ? "DIVIDEND_INFLOW" : "REDEEM_INFLOW";
        String inflowRemark = bill.getSourceType() == SOURCE_DIVIDEND
                ? "现金分红到账 " + bill.getBillNo()
                : "赎回返款到账 " + bill.getBillNo();
        fundAccountService.creditInflow(
                bill.getCustomerId(), preferredAccId, bizType, bill.getAmount(),
                bill.getOrderNo(), bill.getBillNo(), inflowRemark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeBillFromGateway(Long billId, String providerTxnNo, String source) {
        if (billId == null) {
            return;
        }
        SettlementBillDO bill = getValidBill(billId);
        if (bill.getBizType() != null && bill.getBizType() == BIZ_PURCHASE_BILL) {
            if ("PENDING".equals(bill.getStatus()) || "PROCESSING".equals(bill.getStatus())) {
                confirmArrival(billId);
            }
            return;
        }
        if ("PROCESSING".equals(bill.getStatus()) || "TRANSFERRED".equals(bill.getStatus())) {
            if (StringUtils.hasText(providerTxnNo) && StringUtils.hasText(bill.getChannelAccountNo())) {
                // 自动记一笔已匹配的银行出金流水用于三方勾兑台账闭环
                String txnNo = providerTxnNo.trim();
                bankTransactionService.recordOutflow(bill, txnNo,
                        StringUtils.hasText(bill.getChannelName()) ? bill.getChannelName() : source);
            }
            SettlementBillDO refreshed = billMapper.selectById(billId);
            if (refreshed != null && ("PROCESSING".equals(refreshed.getStatus()) || "TRANSFERRED".equals(refreshed.getStatus()))) {
                confirmPayoutArrival(billId);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void bounceBillFromGateway(Long billId, String failReason) {
        if (billId == null) {
            return;
        }
        SettlementBillDO bill = getValidBill(billId);
        String reason = StringUtils.hasText(failReason) ? failReason.trim() : "银行通道退票回退";
        if (reason.length() > 280) {
            reason = reason.substring(0, 280);
        }
        String newRemark = "退票回退：" + reason;
        if (newRemark.length() > 195) {
            newRemark = newRemark.substring(0, 195);
        }
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, billId)
                .in(SettlementBillDO::getStatus, "PROCESSING", "TRANSFERRED")
                .set(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getAsyncFlag, 0)
                .set(SettlementBillDO::getFailReason, reason)
                .set(SettlementBillDO::getBounceTime, LocalDateTime.now())
                .set(SettlementBillDO::getRemark, newRemark)
                .set(SettlementBillDO::getUpdater, getUsernameOrSystem()));
        if (updated == 0) {
            throw ErrorCodeConstants.BILL_STATUS_TRANSFER_INVALID.exception();
        }
        log.warn("[bounceBillFromGateway] billNo={} bounced back to PENDING: {}", bill.getBillNo(), reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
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
        bill.setAmount(order.getAmount());
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(order.getOrgCode()));
        fillBankInfo(bill, order.getCustomerId());
        fillChannelAccount(bill, order.getProductId());
        bill.setStatus("PENDING");
        try {
            billMapper.insert(bill);
        } catch (DuplicateKeyException ex) {
            // uk_order_biz 兜底并发：返回既有单据
            return billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
        }
        return bill;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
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
        try {
            billMapper.insert(bill);
        } catch (DuplicateKeyException ex) {
            // uk_div_detail 兜底并发双发
            return billMapper.selectByDividendDetailId(dividendDetailId);
        }
        return bill;
    }

    @Override
    public PageResult<SettlementBillDO> getBillPage(Integer bizType, String status, String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<SettlementBillDO> qw = new LambdaQueryWrapper<SettlementBillDO>()
                .eq(!scope.isAllOrg(), SettlementBillDO::getOrgCode, scope.getOrgCode())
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
        // 单次聚合 SQL 替代 4 次全状态扫描（百万级单据友好）
        List<BillAggRow> rows = billMapper.aggregateByBizStatus();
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

    private void createPurchaseBill(TradeOrderDO order) {
        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo(nextBillNo("JK"));
        bill.setBizType(BIZ_PURCHASE_BILL);
        bill.setSourceType(SOURCE_ORDER);
        bill.setOrderId(order.getId());
        bill.setOrderNo(order.getOrderNo());
        bill.setCustomerId(order.getCustomerId());
        bill.setCustomerName(order.getCustomerName());
        bill.setAmount(order.getAmount());
        bill.setOrgCode(DataScopeServiceImpl.normalizeOrg(order.getOrgCode()));
        fillBankInfo(bill, order.getCustomerId());
        fillChannelAccount(bill, order.getProductId());
        bill.setStatus("PENDING");
        billMapper.insert(bill);
    }

    /**
     * 产品侧账户：缴款单=募集户（应入账，缴款到账核对）；返款单=产品专户（出金，流水匹配键）。
     * 产品未配置对应账户时留空，匹配转人工。
     */
    private void fillChannelAccount(SettlementBillDO bill, Long productId) {
        ProductDO product = productService.getValidProduct(productId);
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
    @Transactional(rollbackFor = Exception.class)
    public boolean adjustPendingRedeemBillAmount(Long orderId, Long newAmountFen, String reason) {
        if (orderId == null || newAmountFen == null || newAmountFen < 0L) {
            return false;
        }
        SettlementBillDO bill = billMapper.selectByOrderId(orderId, BIZ_REDEEM_BILL);
        if (bill == null || !"PENDING".equals(bill.getStatus())) {
            return false;
        }
        int updated = billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getId, bill.getId())
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getAmount, newAmountFen)
                .set(SettlementBillDO::getRemark, reason)
                .set(SettlementBillDO::getUpdater, getUsernameOrSystem()));
        return updated > 0;
    }

    private String nextBillNo(String prefix) {
        String key = serialService.dateKey(prefix);
        return key + serialService.nextFormatted(key, 8);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelPendingBillsByOrderId(Long orderId, String reason) {
        if (orderId == null) {
            return;
        }
        billMapper.update(null, new LambdaUpdateWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId)
                .eq(SettlementBillDO::getStatus, "PENDING")
                .set(SettlementBillDO::getStatus, "CANCELLED")
                .set(SettlementBillDO::getRemark, reason)
                .set(SettlementBillDO::getUpdater, getUsernameOrSystem()));
    }
}
