package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLock;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.service.NavCorrectionPort;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.enums.ApprovalActionType;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmAggRow;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.ta.service.manager.TaManager;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.FundSwitchService;
import com.sam.invest.trade.service.TradeOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * TA 确认与登记实现（服务层负责参数校验、交易日历解析、分块扫描与事件广播；原子事务下沉至 {@link TaManager}）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaServiceImpl implements TaService, NavCorrectionPort {

    private static final int SHARES_SCALE = 2;
    private static final int BATCH_SCAN_SIZE = 500;
    private static final int BIZ_TYPE_PURCHASE = 0;
    private static final int BIZ_TYPE_REDEEM = 1;
    private static final int BIZ_TYPE_REINVEST = 2;
    private static final int BIZ_TYPE_SWITCH_OUT = 4;
    private static final int BIZ_TYPE_SWITCH_IN = 5;
    private static final BigDecimal DAYS_PER_YEAR = BigDecimal.valueOf(365);

    private final TaConfirmMapper confirmMapper;
    private final ShareLedgerEntryMapper ledgerMapper;
    private final HugeRedeemDecisionMapper hugeRedeemDecisionMapper;
    private final MoneyFundAccrualMapper moneyFundAccrualMapper;
    private final ProductFeeAccrualMapper feeAccrualMapper;
    private final ProductNavCorrectionMapper navCorrectionMapper;
    private final TradeOrderService tradeOrderService;
    private final FundSwitchService fundSwitchService;
    private final ProductService productService;
    private final HoldingService holdingService;
    private final CustomerService customerService;
    private final SettlementService settlementService;
    private final FeeCalculator feeCalculator;
    private final SerialService serialService;
    private final TradeCalendarService tradeCalendarService;
    private final DataScopeService dataScopeService;
    private final ApprovalPolicyChecker approvalPolicyChecker;
    private final TaManager taManager;

    @Autowired(required = false)
    private com.sam.invest.settlement.service.FinVoucherService finVoucherService;

    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    @Override
    public TaConfirmDO confirmOrder(Long orderId, String operator) {
        LocalDate bizDate = bizTradingDate();
        TaManager.ConfirmResult res = taManager.confirmOrderNewTx(orderId, operator, bizDate);
        if (eventPublisher != null && res != null && res.confirm() != null) {
            TradeOrderDO order = res.order();
            TaConfirmDO confirm = res.confirm();
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_TA)
                    .eventType("TA_CONFIRMED")
                    .severity(RealtimeEventCmd.SEV_INFO)
                    .bizNo(confirm.getConfirmNo())
                    .orgCode(order.getOrgCode())
                    .title("TA 确认完成：" + order.getOrderNo())
                    .detail(order.getCustomerName() + " · " + order.getProductName()
                            + " · 确认份额 " + confirm.getConfirmShares() + " · 净值 " + confirm.getNav())
                    .targetPath("/ta")
                    .build());
        }
        return res != null ? res.confirm() : null;
    }

    @Override
    public void confirmFromOfd(Long orderId, OfdConfirmation report, String operator) {
        LocalDate bizDate = bizTradingDate();
        taManager.confirmFromOfdNewTx(orderId, report, operator, bizDate);
    }

    private ProductNavDO requireOfficialNav(Long productId, LocalDate navDate) {
        ProductNavDO point = productService.findOfficialNav(productId, navDate);
        if (point == null) {
            throw ErrorCodeConstants.PRODUCT_NAV_MISSING.exception("缺少申请日 " + navDate + " 的正式净值");
        }
        return point;
    }

    @Override
    public TaConfirmDO registerPurchase(Long orderId, String operator) {
        LocalDate bizDate = bizTradingDate();
        TaManager.RegisterResult res = taManager.registerPurchaseNewTx(orderId, operator, bizDate);
        if (eventPublisher != null && res != null && res.confirm() != null) {
            TradeOrderDO order = res.order();
            TaConfirmDO confirm = res.confirm();
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_TA)
                    .eventType("TA_REGISTERED")
                    .severity(RealtimeEventCmd.SEV_INFO)
                    .bizNo(order.getOrderNo())
                    .orgCode(order.getOrgCode())
                    .title("TA 份额登记完成：" + order.getOrderNo())
                    .detail(order.getCustomerName() + " · 份额 +" + confirm.getConfirmShares() + " 已登记入持仓")
                    .targetPath("/ta")
                    .build());
        }
        return res != null ? res.confirm() : null;
    }

    @Override
    public TaConfirmDO confirmSwitch(Long switchId, String operator) {
        LocalDate confirmDate = bizTradingDate();
        return taManager.confirmSwitchNewTx(switchId, operator, confirmDate);
    }

    private static String truncate(String str, int maxLen) {
        if (str == null || str.length() <= maxLen) {
            return str;
        }
        return str.substring(0, maxLen);
    }

    /**
     * T+1 批量确认登记（分布式锁防多节点重入 + 游标分块扫描 + 单笔独立新事务，防止千万级 OOM 与事务级联回滚）。
     */
    @Override
    @DistributedLock(prefix = "sam:lock:ta:", key = "'batch-confirm'", waitMs = 3000L, leaseMs = 120_000L,
            message = "批量份额确认正在执行中，请稍后再试")
    public Map<String, Integer> batchConfirm(String operator) {
        int confirmedPurchase = 0;
        int confirmedRedeem = 0;
        int confirmedSwitch = 0;
        int registeredRecovered = 0;
        int failed = 0;

        // 1. 已缴款申购：确认 + 登记（各自独立事务，便于单步失败后由恢复扫描续跑）
        long afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.PAID, BIZ_TYPE_PURCHASE, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    confirmOrder(order.getId(), operator);
                    registerPurchase(order.getId(), operator);
                    confirmedPurchase++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] purchase orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        // 2. 恢复扫描：已确认未登记（上轮登记失败的订单），仅登记
        afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.CONFIRMED, BIZ_TYPE_PURCHASE, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    registerPurchase(order.getId(), operator);
                    registeredRecovered++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] recover register orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        // 3. 待确认赎回：确认（行锁校验扣减 + 生成返款单）
        afterId = 0L;
        while (true) {
            List<TradeOrderDO> batch = tradeOrderService.findOrdersByStatusAfterId(
                    OrderStatusEnum.SUBMIT, BIZ_TYPE_REDEEM, afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (TradeOrderDO order : batch) {
                try {
                    confirmOrder(order.getId(), operator);
                    confirmedRedeem++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] redeem orderId={} failed: {}", order.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        // 4. 待确认基金转换：双边份额确认与台账登记
        afterId = 0L;
        while (true) {
            List<FundSwitchOrderDO> batch = fundSwitchService.findPendingSwitchesAfterId(afterId, BATCH_SCAN_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            for (FundSwitchOrderDO sw : batch) {
                try {
                    confirmSwitch(sw.getId(), operator);
                    confirmedSwitch++;
                } catch (Exception ex) {
                    failed++;
                    log.warn("[batchConfirm] switchId={} failed: {}", sw.getId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        Map<String, Integer> summary = new HashMap<>();
        summary.put("confirmedPurchase", confirmedPurchase);
        summary.put("confirmedRedeem", confirmedRedeem);
        summary.put("confirmedSwitch", confirmedSwitch);
        summary.put("registeredRecovered", registeredRecovered);
        summary.put("failed", failed);
        return summary;
    }

    @Override
    public List<Map<String, Object>> dailyCheck() {
        // 下推 SQL 侧直接进行台账聚合与持仓差量比对，千万级持仓零差异时仅返回 0 行
        return holdingService.findHoldingLedgerDiffs();
    }

    @Override
    public String reinvestForDividend(Long planId, String planNo, Long customerId, String customerName,
                                      Long productId, Long reinvestAmount, BigDecimal reinvestNav, String operator) {
        LocalDate bizDate = bizTradingDate();
        return taManager.reinvestForDividendNewTx(
                planId, planNo, customerId, customerName, productId, reinvestAmount, reinvestNav, bizDate);
    }

    @Override
    public PageResult<TaConfirmDO> getConfirmPage(Long customerId, Long productId, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<TaConfirmDO> qw = new LambdaQueryWrapper<TaConfirmDO>()
                .eq(customerId != null, TaConfirmDO::getCustomerId, customerId)
                .eq(productId != null, TaConfirmDO::getProductId, productId)
                .orderByDesc(TaConfirmDO::getId);
        if (!scope.isAllOrg()) {
            qw.inSql(TaConfirmDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND org_code = '" + scope.getOrgCode().replace("'", "") + "'");
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(TaConfirmDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<TaConfirmDO> page = confirmMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public PageResult<ShareLedgerEntryDO> getLedgerPage(PageParam pageParam, Integer bizType) {
        Page<ShareLedgerEntryDO> page = ledgerMapper.selectPage(pageParam, bizType);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> getTodaySummary() {
        TaConfirmAggRow agg = confirmMapper.aggregateByDate(bizTradingDate());
        Map<String, Object> summary = new HashMap<>();
        summary.put("count", agg != null && agg.getCnt() != null ? agg.getCnt() : 0L);
        summary.put("shares", agg != null && agg.getShares() != null ? agg.getShares() : BigDecimal.ZERO);
        summary.put("amount", agg != null && agg.getAmount() != null ? agg.getAmount() : 0L);
        summary.put("fee", agg != null && agg.getFee() != null ? agg.getFee() : 0L);
        return summary;
    }

    /** 确认与台账归属交易日：开市日取当日，非交易日顺延至下一开市日 */
    private LocalDate bizTradingDate() {
        return tradeCalendarService.nextOrSameTradingDay(LocalDate.now());
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:ipo:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "募集成立份额折算正在执行，请勿重复操作")
    public Map<String, Object> establishIpo(Long productId, LocalDate establishDate, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.STATUS_RAISING).equals(product.getStatus())) {
            throw new ServiceException(400, "仅募集中（status=3）的产品可执行基金成立折算");
        }
        Map<String, Object> summary = computeRaiseSummary(product);
        if (!Boolean.TRUE.equals(summary.get("eligible"))) {
            throw new ServiceException(400, "未达到产品最低成立门槛（"
                    + summary.get("shortfallReason") + "），请继续募集或执行募集失败自动退款");
        }
        LocalDate estDate = establishDate != null ? establishDate : bizTradingDate();
        List<TradeOrderDO> subs = tradeOrderService.findPaidSubscriptions(productId);
        int converted = 0;
        int failed = 0;
        BigDecimal totalShares = BigDecimal.ZERO;
        BigDecimal parNav = BigDecimal.ONE;
        BigDecimal interestRate = product.getRaiseInterestRate() == null
                ? BigDecimal.ZERO : product.getRaiseInterestRate();

        for (TradeOrderDO order : subs) {
            try {
                BigDecimal added = taManager.establishIpoSingleOrderNewTx(
                        order.getId(), product, estDate, interestRate, parNav, operator);
                if (added != null && added.compareTo(BigDecimal.ZERO) > 0) {
                    converted++;
                    totalShares = totalShares.add(added);
                }
            } catch (Exception ex) {
                failed++;
                log.warn("[establishIpo] orderId={} failed: {}", order.getId(), ex.getMessage());
            }
        }
        productService.markEstablished(productId, estDate);
        ProductDO updated = productService.getValidProduct(productId);
        Map<String, Object> res = new HashMap<>();
        res.put("productId", productId);
        res.put("establishDate", estDate.toString());
        res.put("newStatus", updated.getStatus());
        res.put("convertedCount", converted);
        res.put("failedCount", failed);
        res.put("totalShares", totalShares);
        return res;
    }

    @Override
    public Map<String, Object> getRaiseSummary(Long productId) {
        ProductDO product = productService.getValidProduct(productId);
        return computeRaiseSummary(product);
    }

    private Map<String, Object> computeRaiseSummary(ProductDO product) {
        List<TradeOrderDO> paidSubs = tradeOrderService.findPaidSubscriptions(product.getId());
        List<TradeOrderDO> submitOrders = tradeOrderService.findSubmitOrdersByProduct(product.getId());
        long paidAmountFen = 0L;
        Set<Long> holderIds = new HashSet<>();
        for (TradeOrderDO order : paidSubs) {
            paidAmountFen += nonNullLong(order.getAmount());
            if (order.getCustomerId() != null) {
                holderIds.add(order.getCustomerId());
            }
        }
        Long minAmt = product.getMinEstablishAmount();
        Integer minHolders = product.getMinEstablishHolders();
        List<String> gaps = new ArrayList<>();
        if (minAmt != null && minAmt > 0 && paidAmountFen < minAmt) {
            gaps.add("已缴款募集额 ¥" + MoneyUtil.toYuanPlain(paidAmountFen)
                    + " 低于最低成立规模 ¥" + MoneyUtil.toYuanPlain(minAmt));
        }
        if (minHolders != null && minHolders > 0 && holderIds.size() < minHolders) {
            gaps.add("有效认购户数 " + holderIds.size() + " 户低于最低成立户数 " + minHolders + " 户");
        }
        boolean eligible = gaps.isEmpty();

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", product.getId());
        res.put("productCode", product.getProductCode());
        res.put("productName", product.getName());
        res.put("status", product.getStatus());
        res.put("raiseStartDate", product.getRaiseStartDate());
        res.put("raiseEndDate", product.getRaiseEndDate());
        res.put("paidOrderCount", paidSubs.size());
        res.put("paidAmountFen", paidAmountFen);
        res.put("paidHolderCount", holderIds.size());
        res.put("submitOrderCount", submitOrders.size());
        res.put("minEstablishAmount", minAmt);
        res.put("minEstablishHolders", minHolders);
        res.put("eligible", eligible);
        res.put("shortfallReason", eligible ? "" : String.join("；", gaps));
        return res;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:ipo:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "募集失败退款处理正在执行，请勿重复操作")
    public Map<String, Object> failIpoAndRefund(Long productId, String reason, LocalDate refundDate, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (Integer.valueOf(ProductDO.STATUS_RAISE_FAILED).equals(product.getStatus())) {
            Map<String, Object> noop = new LinkedHashMap<>();
            noop.put("productId", productId);
            noop.put("newStatus", product.getStatus());
            noop.put("cancelledSubmitCount", 0);
            noop.put("refundedPaidCount", 0);
            noop.put("failedCount", 0);
            noop.put("totalRefundFen", 0L);
            noop.put("totalInterestFen", 0L);
            return noop;
        }
        if (!Integer.valueOf(ProductDO.STATUS_RAISING).equals(product.getStatus())) {
            throw new ServiceException(400, "仅募集中（status=3）的产品可执行募集失败退款");
        }

        LocalDate targetDate = refundDate != null ? refundDate : bizTradingDate();
        String safeReason = StringUtils.hasText(reason) ? reason.trim() : "募集期未达成立门槛退款";
        String op = StringUtils.hasText(operator) ? operator : "system";
        BigDecimal annualRate = product.getRaiseInterestRate() == null ? BigDecimal.ZERO : product.getRaiseInterestRate();

        int cancelledSubmit = 0;
        int refundedPaid = 0;
        int failedCount = 0;
        long totalRefundFen = 0L;
        long totalInterestFen = 0L;

        for (TradeOrderDO submitOrder : tradeOrderService.findSubmitOrdersByProduct(productId)) {
            try {
                tradeOrderService.cancelOrderNewTx(submitOrder.getId(), "募集失败自动撤单解冻：" + safeReason, op);
                cancelledSubmit++;
            } catch (Exception ex) {
                failedCount++;
                log.warn("[failIpoAndRefund] cancel submit orderId={} failed: {}", submitOrder.getId(), ex.getMessage());
            }
        }

        for (TradeOrderDO paidOrder : tradeOrderService.findPaidSubscriptions(productId)) {
            long principalFen = nonNullLong(paidOrder.getAmount());
            long interestFen = 0L;
            if (annualRate.compareTo(BigDecimal.ZERO) > 0 && principalFen > 0) {
                LocalDate start = paidOrder.getApplyDate() != null ? paidOrder.getApplyDate() : targetDate;
                long days = Math.max(0L, ChronoUnit.DAYS.between(start, targetDate));
                if (days > 0) {
                    interestFen = BigDecimal.valueOf(principalFen)
                            .multiply(annualRate)
                            .multiply(BigDecimal.valueOf(days))
                            .divide(DAYS_PER_YEAR, 0, RoundingMode.HALF_UP)
                            .longValue();
                }
            }
            long refundTotal = principalFen + interestFen;
            try {
                boolean refunded = settlementService.refundPaidRaiseOrderNewTx(
                        paidOrder.getId(), refundTotal, interestFen, "产品募集失败自动退款：" + safeReason, op);
                if (refunded) {
                    refundedPaid++;
                    totalRefundFen += refundTotal;
                    totalInterestFen += interestFen;
                }
            } catch (Exception ex) {
                failedCount++;
                log.warn("[failIpoAndRefund] refund paid orderId={} failed: {}", paidOrder.getId(), ex.getMessage());
            }
        }

        boolean cleanRemain = failedCount == 0
                && tradeOrderService.findSubmitOrdersByProduct(productId).isEmpty()
                && tradeOrderService.findPaidSubscriptions(productId).isEmpty();
        if (cleanRemain) {
            productService.markRaiseFailed(productId, safeReason, op);
            if (eventPublisher != null) {
                eventPublisher.publishEvent(RealtimeEventCmd.builder()
                        .topic(RealtimeEventCmd.TOPIC_TA)
                        .eventType("PRODUCT_RAISE_FAILED")
                        .severity(RealtimeEventCmd.SEV_WARN)
                        .bizNo(product.getProductCode())
                        .orgCode(product.getOrgCode())
                        .title("产品募集失败并完成自动退款：" + product.getProductCode() + " " + product.getName())
                        .detail("撤销未缴款 " + cancelledSubmit + " 笔 · 退款已缴款 " + refundedPaid
                                + " 笔（含息合计 ¥" + MoneyUtil.toYuanPlain(totalRefundFen) + "）")
                        .targetPath("/product")
                        .build());
            }
        }
        ProductDO latest = productService.getValidProduct(productId);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", productId);
        res.put("refundDate", targetDate.toString());
        res.put("newStatus", latest.getStatus());
        res.put("cancelledSubmitCount", cancelledSubmit);
        res.put("refundedPaidCount", refundedPaid);
        res.put("failedCount", failedCount);
        res.put("totalRefundFen", totalRefundFen);
        res.put("totalInterestFen", totalInterestFen);
        return res;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:liquidate:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "产品清盘冻结正在执行，请勿重复操作")
    public Map<String, Object> initiateLiquidation(Long productId, LocalDate liquidateDate, String reason, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        LocalDate targetDate = liquidateDate != null ? liquidateDate : bizTradingDate();
        String safeReason = StringUtils.hasText(reason) ? reason.trim() : "发起产品清盘";
        String op = StringUtils.hasText(operator) ? operator : "system";
        productService.markLiquidating(productId, targetDate, safeReason, op);

        int cancelledSubmit = 0;
        int failedCancel = 0;
        for (TradeOrderDO submitOrder : tradeOrderService.findSubmitOrdersByProduct(productId)) {
            try {
                tradeOrderService.cancelOrderNewTx(submitOrder.getId(), "产品发起清盘自动撤单解冻：" + safeReason, op);
                cancelledSubmit++;
            } catch (Exception ex) {
                failedCancel++;
                log.warn("[initiateLiquidation] cancel submit orderId={} failed: {}", submitOrder.getId(), ex.getMessage());
            }
        }
        List<TradeOrderDO> remainNonFinal = tradeOrderService.findNonFinalOrdersByProduct(productId);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_TA)
                    .eventType("PRODUCT_LIQUIDATING")
                    .severity(RealtimeEventCmd.SEV_WARN)
                    .bizNo(product.getProductCode())
                    .orgCode(product.getOrgCode())
                    .title("产品已进入清盘冻结：" + product.getProductCode() + " " + product.getName())
                    .detail("已撤未缴款/待确认委托 " + cancelledSubmit + " 笔 · 尚余在途阻塞单 " + remainNonFinal.size() + " 笔")
                    .targetPath("/product")
                    .build());
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", productId);
        res.put("productCode", product.getProductCode());
        res.put("liquidateDate", targetDate.toString());
        res.put("newStatus", ProductDO.STATUS_LIQUIDATING);
        res.put("cancelledSubmitCount", cancelledSubmit);
        res.put("failedCancelCount", failedCancel);
        res.put("blockingOrderCount", remainNonFinal.size());
        return res;
    }

    @Override
    public Map<String, Object> previewLiquidation(Long productId, BigDecimal liquidateNav) {
        ProductDO product = productService.getValidProduct(productId);
        BigDecimal liqNav = (liquidateNav != null && liquidateNav.compareTo(BigDecimal.ZERO) > 0)
                ? liquidateNav
                : (product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0 ? product.getNav() : BigDecimal.ONE);
        List<TradeOrderDO> blockingOrders = tradeOrderService.findNonFinalOrdersByProduct(productId);
        List<HoldingRespVO> holdings = holdingService.getHoldingsByProduct(productId).stream()
                .filter(h -> h.getShares() != null && h.getShares().compareTo(BigDecimal.ZERO) > 0)
                .toList();

        BigDecimal totalShares = BigDecimal.ZERO;
        long totalPayoutFen = 0L;
        List<Map<String, Object>> items = new ArrayList<>();
        for (HoldingRespVO h : holdings) {
            BigDecimal sh = h.getShares();
            long payoutFen = MoneyUtil.toFen(sh.multiply(liqNav));
            totalShares = totalShares.add(sh);
            totalPayoutFen += payoutFen;
            if (items.size() < 20) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("customerId", h.getCustomerId());
                item.put("customerName", h.getCustomerName());
                item.put("shares", sh);
                item.put("frozenShares", h.getFrozenShares());
                item.put("estimatedPayoutFen", payoutFen);
                items.add(item);
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", product.getId());
        res.put("productCode", product.getProductCode());
        res.put("productName", product.getName());
        res.put("status", product.getStatus());
        res.put("liquidateNav", liqNav);
        res.put("holderCount", holdings.size());
        res.put("totalShares", totalShares);
        res.put("estimatedPayoutFen", totalPayoutFen);
        res.put("blockingOrderCount", blockingOrders.size());
        res.put("blockingOrderNos", blockingOrders.stream().limit(10).map(TradeOrderDO::getOrderNo).toList());
        res.put("items", items);
        return res;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:liquidate:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "产品清盘资产结算正在执行，请勿重复操作")
    public Map<String, Object> executeLiquidation(Long productId, LocalDate liquidateDate, BigDecimal liquidateNav,
                                                  Long approvalRequestId, String makerUsername, String checkerUsername) {
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.PRODUCT_LIQUIDATE, 0L,
                "产品清盘资产结算与资金返还必须通过双人复核工作流执行");
        ProductDO product = productService.getValidProduct(productId);
        if (Integer.valueOf(ProductDO.STATUS_LIQUIDATED).equals(product.getStatus())) {
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("productId", productId);
            done.put("newStatus", ProductDO.STATUS_LIQUIDATED);
            done.put("settledHolders", 0);
            done.put("failedHolders", 0);
            done.put("totalPayoutFen", 0L);
            return done;
        }
        if (!Integer.valueOf(ProductDO.STATUS_LIQUIDATING).equals(product.getStatus())) {
            throw new ServiceException(400, "仅清算中（status=2）产品可执行清盘结算，请先发起清盘冻结");
        }
        List<TradeOrderDO> blocking = tradeOrderService.findNonFinalOrdersByProduct(productId);
        if (!blocking.isEmpty()) {
            throw new ServiceException(409, "产品尚存在 " + blocking.size() + " 笔在途未终结订单，请先确认或撤单后再清盘结算");
        }

        LocalDate targetDate = liquidateDate != null ? liquidateDate
                : (product.getLiquidateDate() != null ? product.getLiquidateDate() : bizTradingDate());
        BigDecimal liqNav = (liquidateNav != null && liquidateNav.compareTo(BigDecimal.ZERO) > 0)
                ? liquidateNav
                : (product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0 ? product.getNav() : BigDecimal.ONE);
        String op = StringUtils.hasText(checkerUsername) ? checkerUsername : "system";
        String billRemark = "产品清盘结算返款 " + product.getProductCode()
                + (approvalRequestId != null ? "（复核单#" + approvalRequestId + "）" : "");

        int settledHolders = 0;
        int failedHolders = 0;
        long totalPayoutFen = 0L;
        long afterId = 0L;
        while (true) {
            List<HoldingDO> batch = holdingService.listPositiveHoldingsByProductAfterId(productId, afterId, 200);
            if (batch.isEmpty()) {
                break;
            }
            for (HoldingDO h : batch) {
                try {
                    CustomerDO customer = customerService.getValidCustomer(h.getCustomerId());
                    String key = serialService.dateKey("TA");
                    String confirmNo = key + serialService.nextFormatted(key, 8);
                    long payoutFen = taManager.liquidateSingleHoldingAtomically(
                            h.getCustomerId(), customer.getName(), product, targetDate, liqNav, confirmNo, billRemark, op);
                    settledHolders++;
                    totalPayoutFen += payoutFen;
                } catch (Exception ex) {
                    if (approvalRequestId != null) {
                        throw ex;
                    }
                    failedHolders++;
                    log.warn("[executeLiquidation] holdingId={}, custId={} failed: {}", h.getId(), h.getCustomerId(), ex.getMessage());
                }
            }
            afterId = batch.get(batch.size() - 1).getId();
        }

        BigDecimal remainingShares = holdingService.sumProductTotalShares(productId);
        if (failedHolders == 0 && (remainingShares == null || remainingShares.compareTo(BigDecimal.ZERO) == 0)) {
            productService.markLiquidated(productId, targetDate, op);
            if (eventPublisher != null) {
                eventPublisher.publishEvent(RealtimeEventCmd.builder()
                        .topic(RealtimeEventCmd.TOPIC_TA)
                        .eventType("PRODUCT_LIQUIDATED")
                        .severity(RealtimeEventCmd.SEV_INFO)
                        .bizNo(product.getProductCode())
                        .orgCode(product.getOrgCode())
                        .title("产品已清盘结算归档：" + product.getProductCode() + " " + product.getName())
                        .detail("清零持有人 " + settledHolders + " 户 · 生成返款单合计 ¥" + MoneyUtil.toYuanPlain(totalPayoutFen)
                                + (StringUtils.hasText(makerUsername) ? " · 经办 " + makerUsername + " / 复核 " + op : ""))
                        .targetPath("/settlement")
                        .build());
            }
        }
        ProductDO latest = productService.getValidProduct(productId);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", productId);
        res.put("liquidateDate", targetDate.toString());
        res.put("liquidateNav", liqNav);
        res.put("newStatus", latest.getStatus());
        res.put("settledHolders", settledHolders);
        res.put("failedHolders", failedHolders);
        res.put("totalPayoutFen", totalPayoutFen);
        res.put("remainingShares", remainingShares == null ? BigDecimal.ZERO : remainingShares);
        return res;
    }

    @Override
    public Map<String, Object> checkHugeRedeem(Long productId, LocalDate tradeDate) {
        ProductDO product = productService.getValidProduct(productId);
        LocalDate targetDate = tradeDate != null ? tradeDate : bizTradingDate();
        BigDecimal nav = product.getNav() != null && product.getNav().compareTo(BigDecimal.ZERO) > 0
                ? product.getNav() : BigDecimal.ONE;
        BigDecimal prevTotalShares = holdingService.sumProductTotalShares(productId);
        BigDecimal redeemShares = nonNullDec(tradeOrderService.sumDayRedeemShares(productId, targetDate));
        long purchaseAmt = nonNullLong(tradeOrderService.sumDayPurchaseAmountByProduct(productId, targetDate));
        BigDecimal purchaseShares = MoneyUtil.toYuan(purchaseAmt).divide(nav, SHARES_SCALE, RoundingMode.HALF_UP);
        BigDecimal netRedeem = redeemShares.subtract(purchaseShares);
        BigDecimal threshold = product.effectiveHugeRedeemThreshold();
        BigDecimal ratio = prevTotalShares.compareTo(BigDecimal.ZERO) > 0
                ? netRedeem.divide(prevTotalShares, 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        boolean triggered = prevTotalShares.compareTo(BigDecimal.ZERO) > 0 && ratio.compareTo(threshold) > 0;
        BigDecimal quotaShares = prevTotalShares.multiply(threshold).add(purchaseShares)
                .setScale(SHARES_SCALE, RoundingMode.DOWN).max(BigDecimal.ZERO);

        Map<String, Object> map = new HashMap<>();
        map.put("productId", productId);
        map.put("tradeDate", targetDate.toString());
        map.put("prevTotalShares", prevTotalShares);
        map.put("redeemAppliedShares", redeemShares);
        map.put("purchaseAppliedShares", purchaseShares);
        map.put("netRedeemShares", netRedeem);
        map.put("ratio", ratio);
        map.put("threshold", threshold);
        map.put("policy", product.effectiveHugeRedeemPolicy());
        map.put("quotaShares", quotaShares);
        map.put("triggered", triggered);
        return map;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:huge:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "巨额赎回处置正在执行，请勿重复操作")
    public HugeRedeemDecisionDO processHugeRedeem(Long productId, LocalDate tradeDate, String policy, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        LocalDate targetDate = tradeDate != null ? tradeDate : bizTradingDate();
        String chosenPolicy = StringUtils.hasText(policy) ? policy.trim().toUpperCase() : product.effectiveHugeRedeemPolicy();
        Map<String, Object> stats = checkHugeRedeem(productId, targetDate);

        BigDecimal prevTotal = (BigDecimal) stats.get("prevTotalShares");
        BigDecimal redeemApplied = (BigDecimal) stats.get("redeemAppliedShares");
        BigDecimal purchaseApplied = (BigDecimal) stats.get("purchaseAppliedShares");
        BigDecimal netRedeem = (BigDecimal) stats.get("netRedeemShares");
        BigDecimal ratio = (BigDecimal) stats.get("ratio");
        BigDecimal threshold = (BigDecimal) stats.get("threshold");
        BigDecimal quotaShares = (BigDecimal) stats.get("quotaShares");
        boolean triggered = Boolean.TRUE.equals(stats.get("triggered"));
        if (!triggered) {
            throw new ServiceException(400, "当日净赎回比例未超过巨额赎回阈值，无需巨额赎回处置");
        }

        LocalDate nextTradeDate = tradeCalendarService.addTradingDays(targetDate, 1);
        LocalDate nextConfirmDate = tradeCalendarService.addTradingDays(nextTradeDate, 1);
        List<TradeOrderDO> submitRedeems = tradeOrderService.findDaySubmitRedeems(productId, targetDate);

        BigDecimal confirmedTotal = BigDecimal.ZERO;
        BigDecimal deferredTotal = BigDecimal.ZERO;
        BigDecimal cancelledTotal = BigDecimal.ZERO;
        BigDecimal confirmRatio = BigDecimal.ZERO;

        if (ProductDO.HUGE_POLICY_DEFER.equals(chosenPolicy)) {
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal sh = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                taManager.hugeRedeemDeferOrderNewTx(
                        order.getId(), nextTradeDate, nextConfirmDate, operator,
                        "触发巨额赎回(" + ratio.multiply(BigDecimal.valueOf(100)) + "%)，整单顺延至 " + nextTradeDate);
                deferredTotal = deferredTotal.add(sh);
            }
        } else if (ProductDO.HUGE_POLICY_CANCEL.equals(chosenPolicy)) {
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal sh = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                taManager.hugeRedeemCancelOrderNewTx(order.getId(), "触发巨额赎回（超额整单撤销，释放冻结份额）");
                cancelledTotal = cancelledTotal.add(sh);
            }
        } else if (ProductDO.HUGE_POLICY_PRORATA.equals(chosenPolicy)) {
            confirmRatio = redeemApplied.compareTo(BigDecimal.ZERO) > 0
                    ? quotaShares.divide(redeemApplied, 6, RoundingMode.DOWN).min(BigDecimal.ONE)
                    : BigDecimal.ZERO;
            final BigDecimal ratioUsed = confirmRatio;
            ProductNavDO officialNav = requireOfficialNav(productId, targetDate);
            for (TradeOrderDO order : submitRedeems) {
                BigDecimal origShares = nonNullDec(order.getFrozenShares() != null ? order.getFrozenShares() : order.getShares());
                BigDecimal partShares = origShares.multiply(ratioUsed).setScale(SHARES_SCALE, RoundingMode.DOWN);
                BigDecimal remainShares = origShares.subtract(partShares).max(BigDecimal.ZERO);
                boolean cancelRemain = Integer.valueOf(1).equals(order.getLargeRedeemAction());

                if (partShares.compareTo(BigDecimal.ZERO) <= 0) {
                    if (cancelRemain) {
                        taManager.hugeRedeemCancelOrderNewTx(order.getId(), "巨额赎回按比例确认额度为 0，撤销剩余份额");
                        cancelledTotal = cancelledTotal.add(origShares);
                    } else {
                        taManager.hugeRedeemDeferOrderNewTx(
                                order.getId(), nextTradeDate, nextConfirmDate, operator,
                                "巨额赎回比例额度已满，顺延至 " + nextTradeDate);
                        deferredTotal = deferredTotal.add(origShares);
                    }
                    continue;
                }

                taManager.hugeRedeemProrataConfirmNewTx(
                        order, product, officialNav, targetDate, nextTradeDate,
                        partShares, remainShares, origShares, cancelRemain, ratioUsed, operator);
                confirmedTotal = confirmedTotal.add(partShares);
                if (remainShares.compareTo(BigDecimal.ZERO) > 0) {
                    if (cancelRemain) {
                        cancelledTotal = cancelledTotal.add(remainShares);
                    } else {
                        deferredTotal = deferredTotal.add(remainShares);
                    }
                }
            }
        } else {
            throw new ServiceException(400, "不支持的巨额赎回策略：" + chosenPolicy);
        }

        HugeRedeemDecisionDO decision = hugeRedeemDecisionMapper.selectByProductAndDate(productId, targetDate);
        boolean isUpdate = decision != null;
        if (!isUpdate) {
            decision = new HugeRedeemDecisionDO();
            decision.setProductId(productId);
            decision.setProductCode(product.getProductCode());
            decision.setProductName(product.getName());
            decision.setTradeDate(targetDate);
            decision.setPrevTotalShares(prevTotal);
            decision.setRedeemAppliedShares(redeemApplied);
            decision.setPurchaseAppliedShares(purchaseApplied);
            decision.setNetRedeemShares(netRedeem);
            decision.setRatio(ratio);
            decision.setThreshold(threshold);
            decision.setPolicy(chosenPolicy);
            decision.setQuotaShares(quotaShares);
            decision.setConfirmRatio(confirmRatio);
            decision.setConfirmedShares(confirmedTotal);
            decision.setDeferredShares(deferredTotal);
            decision.setCancelledShares(cancelledTotal);
            decision.setStatus("PROCESSED");
            decision.setOperator(operator);
            decision.setRemark("触发巨额赎回并完成处置：" + chosenPolicy);
        } else {
            decision.setPolicy(chosenPolicy);
            decision.setConfirmRatio(confirmRatio);
            decision.setConfirmedShares(confirmedTotal);
            decision.setDeferredShares(deferredTotal);
            decision.setCancelledShares(cancelledTotal);
            decision.setStatus("PROCESSED");
            decision.setOperator(operator);
        }
        return taManager.saveHugeRedeemDecisionAtomically(decision, isUpdate);
    }

    @Override
    public PageResult<HugeRedeemDecisionDO> getHugeRedeemPage(Long productId, int pageNo, int pageSize) {
        Page<HugeRedeemDecisionDO> page = hugeRedeemDecisionMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<HugeRedeemDecisionDO>()
                        .eq(productId != null, HugeRedeemDecisionDO::getProductId, productId)
                        .orderByDesc(HugeRedeemDecisionDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:mf:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "货币基金收益结转正在执行，请勿重复操作")
    public Map<String, Object> settleMoneyFundYield(Long productId, LocalDate yieldDate,
                                                    BigDecimal profit10k, BigDecimal annualized7d, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())) {
            throw new ServiceException(400, "仅货币型基金（type=3）支持万份收益每日结转");
        }
        if (profit10k == null || profit10k.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "每万份收益必须大于 0");
        }
        LocalDate targetDate = yieldDate != null ? yieldDate : bizTradingDate();
        BigDecimal effective7d = annualized7d != null ? annualized7d
                : profit10k.multiply(BigDecimal.valueOf(365))
                        .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);

        int settledCount = 0;
        int skippedCount = 0;
        BigDecimal totalGainShares = BigDecimal.ZERO;
        BigDecimal parNav = BigDecimal.ONE;
        long afterId = 0L;

        while (true) {
            List<HoldingDO> chunk = holdingService.listPositiveHoldingsByProductAfterId(productId, afterId, BATCH_SCAN_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (HoldingDO h : chunk) {
                BigDecimal gained = taManager.settleMoneyFundYieldSingleNewTx(
                        product, h.getCustomerId(), targetDate, profit10k, parNav);
                if (gained == null) {
                    skippedCount++;
                } else if (gained.compareTo(BigDecimal.ZERO) > 0) {
                    settledCount++;
                    totalGainShares = totalGainShares.add(gained);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }
        productService.updateMoneyFundYield(productId, targetDate, profit10k, effective7d);

        Map<String, Object> summary = new HashMap<>();
        summary.put("productId", productId);
        summary.put("yieldDate", targetDate.toString());
        summary.put("profit10k", profit10k);
        summary.put("annualized7d", effective7d);
        summary.put("settledCount", settledCount);
        summary.put("skippedCount", skippedCount);
        summary.put("totalGainShares", totalGainShares);
        return summary;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:mf:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "货币基金未付收益计提正在执行，请勿重复操作")
    public Map<String, Object> accrueMoneyFundUnpaidYield(Long productId, LocalDate yieldDate,
                                                           BigDecimal profit10k, BigDecimal annualized7d,
                                                           String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())) {
            throw new ServiceException(400, "仅货币型基金（type=3）支持收益计提");
        }
        if (profit10k == null || profit10k.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "每万份收益必须大于 0");
        }
        LocalDate targetDate = yieldDate != null ? yieldDate : bizTradingDate();
        BigDecimal effective7d = annualized7d != null ? annualized7d
                : profit10k.multiply(BigDecimal.valueOf(365))
                        .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP);

        int accruedCount = 0;
        int skippedCount = 0;
        BigDecimal totalUnpaidGain = BigDecimal.ZERO;
        long afterId = 0L;

        while (true) {
            List<HoldingDO> chunk = holdingService.listPositiveHoldingsByProductAfterId(productId, afterId, BATCH_SCAN_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (HoldingDO h : chunk) {
                BigDecimal gained = taManager.accrueMoneyFundUnpaidSingleNewTx(
                        product, h.getCustomerId(), targetDate, profit10k);
                if (gained == null) {
                    skippedCount++;
                } else if (gained.compareTo(BigDecimal.ZERO) > 0) {
                    accruedCount++;
                    totalUnpaidGain = totalUnpaidGain.add(gained);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }
        productService.updateMoneyFundYield(productId, targetDate, profit10k, effective7d);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("productId", productId);
        summary.put("yieldDate", targetDate.toString());
        summary.put("profit10k", profit10k);
        summary.put("annualized7d", effective7d);
        summary.put("accruedCount", accruedCount);
        summary.put("skippedCount", skippedCount);
        summary.put("totalUnpaidGainShares", totalUnpaidGain);
        return summary;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:mf:", key = "#productId", waitMs = 3000L, leaseMs = 60_000L,
            message = "货币基金月度结转正在执行，请勿重复操作")
    public Map<String, Object> carryForwardMoneyFundMonthly(Long productId, LocalDate carryDate, String operator) {
        ProductDO product = productService.getValidProduct(productId);
        if (!Integer.valueOf(ProductDO.TYPE_MONEY).equals(product.getType())) {
            throw new ServiceException(400, "仅货币型基金（type=3）支持月度未付收益结转");
        }
        LocalDate targetDate = carryDate != null ? carryDate : bizTradingDate();
        int carriedCount = 0;
        int skippedCount = 0;
        BigDecimal totalCarriedShares = BigDecimal.ZERO;
        long afterId = 0L;

        while (true) {
            List<HoldingDO> chunk = holdingService.listHoldingsWithUnpaidYieldByProductAfterId(
                    productId, afterId, BATCH_SCAN_SIZE);
            if (chunk.isEmpty()) {
                break;
            }
            for (HoldingDO h : chunk) {
                BigDecimal carried = taManager.carryForwardMoneyFundSingleNewTx(
                        product, h.getCustomerId(), targetDate, "MONTHLY_CARRY");
                if (carried == null) {
                    skippedCount++;
                } else if (carried.compareTo(BigDecimal.ZERO) > 0) {
                    carriedCount++;
                    totalCarriedShares = totalCarriedShares.add(carried);
                }
            }
            afterId = chunk.get(chunk.size() - 1).getId();
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", productId);
        res.put("carryDate", targetDate.toString());
        res.put("carriedCount", carriedCount);
        res.put("skippedCount", skippedCount);
        res.put("totalCarriedShares", totalCarriedShares);
        return res;
    }

    @Override
    public Map<String, Object> runEodMoneyFundAccrual(LocalDate bizDate, String operator) {
        LocalDate targetDate = bizDate != null ? bizDate : bizTradingDate();
        String op = StringUtils.hasText(operator) ? operator : "eod-job";
        boolean isMonthEndTradingDay = tradeCalendarService.addTradingDays(targetDate, 1)
                .getMonthValue() != targetDate.getMonthValue();

        List<ProductDO> moneyFunds = productService.listActiveProducts().stream()
                .filter(p -> Integer.valueOf(ProductDO.TYPE_MONEY).equals(p.getType())
                        && !Integer.valueOf(2).equals(p.getStatus()))
                .toList();

        int productsProcessed = 0;
        int holdersAccrued = 0;
        int monthlyCarriedHolders = 0;
        BigDecimal totalMonthlyShares = BigDecimal.ZERO;

        for (ProductDO mf : moneyFunds) {
            if (mf.getProfit10k() != null && mf.getProfit10k().compareTo(BigDecimal.ZERO) > 0) {
                Map<String, Object> accRes = accrueMoneyFundUnpaidYield(
                        mf.getId(), targetDate, mf.getProfit10k(), mf.getAnnualized7d(), op);
                holdersAccrued += ((Number) accRes.getOrDefault("accruedCount", 0)).intValue();
                productsProcessed++;
            }
            if (isMonthEndTradingDay) {
                Map<String, Object> carryRes = carryForwardMoneyFundMonthly(mf.getId(), targetDate, op);
                monthlyCarriedHolders += ((Number) carryRes.getOrDefault("carriedCount", 0)).intValue();
                totalMonthlyShares = totalMonthlyShares.add((BigDecimal) carryRes.getOrDefault("totalCarriedShares", BigDecimal.ZERO));
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("bizDate", targetDate.toString());
        res.put("monthEndCarryTriggered", isMonthEndTradingDay);
        res.put("productsProcessed", productsProcessed);
        res.put("holdersAccrued", holdersAccrued);
        res.put("monthlyCarriedHolders", monthlyCarriedHolders);
        res.put("totalMonthlyCarriedShares", totalMonthlyShares);
        return res;
    }

    @Override
    public PageResult<MoneyFundAccrualDO> getMoneyFundAccrualPage(Long productId, Long customerId, int pageNo, int pageSize) {
        Page<MoneyFundAccrualDO> page = moneyFundAccrualMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<MoneyFundAccrualDO>()
                        .eq(productId != null, MoneyFundAccrualDO::getProductId, productId)
                        .eq(customerId != null, MoneyFundAccrualDO::getCustomerId, customerId)
                        .orderByDesc(MoneyFundAccrualDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public TaConfirmDO reverseConfirm(Long confirmId, String reason, boolean refundCash, String operator) {
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写错账冲正原因");
        }
        TaConfirmDO preCheck = confirmMapper.selectById(confirmId);
        if (preCheck != null) {
            productService.getValidProduct(preCheck.getProductId());
            approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.TA_REVERSAL_ADJUST,
                    preCheck.getConfirmAmount(), "TA 错账冲正已启用双人复核，请提交复核工单审批后生效");
        }
        LocalDate bizDate = bizTradingDate();
        return taManager.reverseConfirmNewTx(confirmId, reason, refundCash, operator, bizDate);
    }

    @Override
    public TaConfirmDO manualAdjustLedger(Long customerId, Long productId, BigDecimal deltaShares,
                                          Long deltaAmountFen, BigDecimal nav, String reason, String operator) {
        if (deltaShares == null || deltaShares.compareTo(BigDecimal.ZERO) == 0) {
            throw new ServiceException(400, "调账份额变动不能为 0");
        }
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写人工调账原因");
        }
        customerService.getValidCustomer(customerId);
        productService.getValidProduct(productId);
        approvalPolicyChecker.checkDirectAllowed(ApprovalActionType.TA_REVERSAL_ADJUST,
                deltaAmountFen != null ? Math.abs(deltaAmountFen) : 0L,
                "TA 人工调账已启用双人复核，请提交复核工单审批后生效");
        LocalDate bizDate = bizTradingDate();
        BigDecimal useNav = nav != null && nav.compareTo(BigDecimal.ZERO) > 0
                ? nav : productService.getNavForApplyDate(productId, bizDate);
        if (useNav == null || useNav.compareTo(BigDecimal.ZERO) <= 0) {
            useNav = BigDecimal.ONE;
        }
        return taManager.manualAdjustLedgerNewTx(
                customerId, productId, deltaShares, deltaAmountFen, useNav, reason, operator, bizDate);
    }

    @Override
    public Map<String, Object> accrueProductFees(LocalDate accrualDate, Long productId, String operator) {
        LocalDate targetDate = accrualDate != null ? accrualDate : bizTradingDate();
        boolean isHistorical = targetDate.isBefore(LocalDate.now());
        List<ProductDO> targets = productId != null
                ? List.of(productService.getValidProduct(productId))
                : productService.listActiveProducts();

        int accruedCount = 0;
        int skippedCount = 0;
        int snapshotUsedCount = 0;
        long totalMgmtFen = 0L;
        long totalCustFen = 0L;
        long totalSalesServiceFen = 0L;

        for (ProductDO prod : targets) {
            if (Integer.valueOf(2).equals(prod.getStatus()) || Integer.valueOf(6).equals(prod.getStatus())) {
                skippedCount++;
                continue;
            }
            ProductFeeAccrualDO existing = feeAccrualMapper.selectByProductAndDate(prod.getId(), targetDate);
            if (existing != null) {
                skippedCount++;
                continue;
            }
            boolean usedSnapshot = isHistorical && holdingService.hasProductSnapshot(prod.getId(), targetDate);
            BigDecimal totalShares = usedSnapshot
                    ? nonNullDec(holdingService.sumProductSnapshotShares(prod.getId(), targetDate))
                    : nonNullDec(holdingService.sumProductTotalShares(prod.getId()));
            if (usedSnapshot) {
                snapshotUsedCount++;
            }
            BigDecimal nav = productService.getNavForApplyDate(prod.getId(), targetDate);
            if (nav == null || nav.compareTo(BigDecimal.ZERO) <= 0) {
                nav = BigDecimal.ONE;
            }
            long aumFen = MoneyUtil.toFen(totalShares.multiply(nav));
            BigDecimal mgmtRate = prod.getFeeManagement() != null ? prod.getFeeManagement() : BigDecimal.ZERO;
            BigDecimal custRate = prod.getFeeCustodian() != null ? prod.getFeeCustodian() : new BigDecimal("0.0020");
            boolean applySalesService = "C".equalsIgnoreCase(prod.getShareClass())
                    || (prod.getFeeSalesService() != null && prod.getFeeSalesService().compareTo(BigDecimal.ZERO) > 0);
            BigDecimal salesServiceRate = applySalesService && prod.getFeeSalesService() != null
                    ? prod.getFeeSalesService() : BigDecimal.ZERO;

            long mgmtFen = calcDailyFeeFen(aumFen, mgmtRate);
            long custFen = calcDailyFeeFen(aumFen, custRate);
            long salesServiceFen = calcDailyFeeFen(aumFen, salesServiceRate);
            long sumFen = mgmtFen + custFen + salesServiceFen;

            ProductFeeAccrualDO record = new ProductFeeAccrualDO();
            record.setProductId(prod.getId());
            record.setProductCode(prod.getProductCode());
            record.setProductName(prod.getName());
            record.setAccrualDate(targetDate);
            record.setTotalShares(totalShares);
            record.setNav(nav);
            record.setAumFen(aumFen);
            record.setManagementFeeRate(mgmtRate);
            record.setCustodianFeeRate(custRate);
            record.setSalesServiceFeeRate(salesServiceRate);
            record.setManagementFeeFen(mgmtFen);
            record.setCustodianFeeFen(custFen);
            record.setSalesServiceFeeFen(salesServiceFen);
            record.setTotalFeeFen(sumFen);
            record.setStatus("ACCRUED");
            record.setBookCode(org.springframework.util.StringUtils.hasText(prod.getBookCode())
                    ? prod.getBookCode() : "BOOK-HQ");
            record.setRemark(usedSnapshot ? "按历史持仓快照规模/365补提" : "按日持仓净值规模/365计提");
            record.setCreator(operator);
            record.setUpdater(operator);
            if (!taManager.insertFeeAccrualNewTx(record)) {
                skippedCount++;
                continue;
            }
            if (finVoucherService != null && sumFen > 0L) {
                finVoucherService.postFeeAccrualVoucher(
                        record.getBookCode(), prod.getOrgCode(), targetDate,
                        prod.getId(), prod.getProductCode(), sumFen, operator);
            }

            accruedCount++;
            totalMgmtFen += mgmtFen;
            totalCustFen += custFen;
            totalSalesServiceFen += salesServiceFen;
        }

        Map<String, Object> res = new HashMap<>();
        res.put("accrualDate", targetDate.toString());
        res.put("accruedCount", accruedCount);
        res.put("skippedCount", skippedCount);
        res.put("snapshotUsedCount", snapshotUsedCount);
        res.put("totalMgmtFeeFen", totalMgmtFen);
        res.put("totalCustodianFeeFen", totalCustFen);
        res.put("totalSalesServiceFeeFen", totalSalesServiceFen);
        res.put("totalFeeFen", totalMgmtFen + totalCustFen + totalSalesServiceFen);
        return res;
    }

    @Override
    @DistributedLock(prefix = "sam:lock:ta:fee-settle:", key = "#productId != null ? #productId : 'all'",
            waitMs = 3000L, leaseMs = 60_000L, message = "产品费用汇总划付正在处理中，请勿重复操作")
    public Map<String, Object> settleProductFees(Long productId, String periodType, String periodValue,
                                                 LocalDate startDate, LocalDate endDate, String operator) {
        LocalDate[] range = resolveFeePeriodRange(periodType, periodValue, startDate, endDate);
        LocalDate from = range[0];
        LocalDate to = range[1];
        String periodTag = StringUtils.hasText(periodValue) ? periodValue.trim().toUpperCase()
                : from.toString().replace("-", "") + "_" + to.toString().replace("-", "");
        String op = StringUtils.hasText(operator) ? operator : "system";

        List<ProductFeeAccrualDO> accruedList = feeAccrualMapper.selectList(
                new LambdaQueryWrapper<ProductFeeAccrualDO>()
                        .eq(productId != null, ProductFeeAccrualDO::getProductId, productId)
                        .eq(ProductFeeAccrualDO::getStatus, "ACCRUED")
                        .ge(ProductFeeAccrualDO::getAccrualDate, from)
                        .le(ProductFeeAccrualDO::getAccrualDate, to)
                        .orderByAsc(ProductFeeAccrualDO::getAccrualDate));

        Map<Long, List<ProductFeeAccrualDO>> byProduct = accruedList.stream()
                .collect(Collectors.groupingBy(ProductFeeAccrualDO::getProductId, LinkedHashMap::new, Collectors.toList()));

        List<Map<String, Object>> bills = new ArrayList<>();
        long grandTotalFen = 0L;
        int settledAccrualRows = 0;

        for (Map.Entry<Long, List<ProductFeeAccrualDO>> entry : byProduct.entrySet()) {
            Long pid = entry.getKey();
            List<ProductFeeAccrualDO> rows = entry.getValue();
            long sumFen = rows.stream().mapToLong(r -> nonNullLong(r.getTotalFeeFen())).sum();
            if (sumFen <= 0L) {
                continue;
            }
            ProductDO prod = productService.getValidProduct(pid);
            String basePrefix = "PF" + prod.getProductCode() + "_" + periodTag.replaceAll("[^A-Za-z0-9_]", "");
            if (basePrefix.length() > 28) {
                basePrefix = basePrefix.substring(0, 28);
            }
            String seqKey = serialService.dateKey("PF");
            String feeBatchNo = basePrefix + "_" + serialService.nextFormatted(seqKey, 6);
            String payeeName = StringUtils.hasText(prod.getManager())
                    ? prod.getManager() + " / " + (StringUtils.hasText(prod.getCustodian()) ? prod.getCustodian() : "托管人")
                    : "产品管理人/托管人费用专户";
            String remark = "产品费用汇总结算[" + from + "~" + to + "](" + rows.size() + "日)";

            SettlementBillDO bill = settlementService.createProductFeePayoutBill(
                    pid, prod.getOrgCode(), payeeName, null, null, feeBatchNo, sumFen, remark, op);
            List<Long> ids = rows.stream().map(ProductFeeAccrualDO::getId).toList();
            int updated = taManager.bindFeeSettlementBillAtomically(ids, bill.getBillNo(), op);

            grandTotalFen += sumFen;
            settledAccrualRows += updated;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("productId", pid);
            item.put("productCode", prod.getProductCode());
            item.put("billId", bill.getId());
            item.put("billNo", bill.getBillNo());
            item.put("feeBatchNo", feeBatchNo);
            item.put("accrualCount", updated);
            item.put("amountFen", sumFen);
            bills.add(item);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("startDate", from.toString());
        res.put("endDate", to.toString());
        res.put("billCount", bills.size());
        res.put("accrualRowsBound", settledAccrualRows);
        res.put("totalAmountFen", grandTotalFen);
        res.put("bills", bills);
        return res;
    }

    private LocalDate[] resolveFeePeriodRange(String periodType, String periodValue,
                                              LocalDate startDate, LocalDate endDate) {
        if (startDate != null && endDate != null) {
            if (endDate.isBefore(startDate)) {
                throw new ServiceException(400, "费用结算结束日期不能早于开始日期");
            }
            return new LocalDate[]{startDate, endDate};
        }
        String type = StringUtils.hasText(periodType) ? periodType.trim().toUpperCase() : "MONTH";
        if ("QUARTER".equals(type)) {
            int year;
            int quarter;
            if (StringUtils.hasText(periodValue) && periodValue.trim().toUpperCase().matches("^\\d{4}-Q[1-4]$")) {
                String[] parts = periodValue.trim().toUpperCase().split("-Q");
                year = Integer.parseInt(parts[0]);
                quarter = Integer.parseInt(parts[1]);
            } else {
                LocalDate now = LocalDate.now();
                year = now.getYear();
                quarter = (now.getMonthValue() - 1) / 3 + 1;
            }
            int startMonth = (quarter - 1) * 3 + 1;
            LocalDate from = LocalDate.of(year, startMonth, 1);
            LocalDate to = from.plusMonths(2).withDayOfMonth(from.plusMonths(2).lengthOfMonth());
            return new LocalDate[]{from, to};
        }
        YearMonth ym;
        if (StringUtils.hasText(periodValue) && periodValue.trim().matches("^\\d{4}-\\d{2}$")) {
            ym = YearMonth.parse(periodValue.trim());
        } else {
            ym = YearMonth.from(LocalDate.now());
        }
        return new LocalDate[]{ym.atDay(1), ym.atEndOfMonth()};
    }

    @Override
    public PageResult<ProductFeeAccrualDO> getFeeAccrualPage(Long productId, LocalDate accrualDate, int pageNo, int pageSize) {
        Page<ProductFeeAccrualDO> page = feeAccrualMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<ProductFeeAccrualDO>()
                        .eq(productId != null, ProductFeeAccrualDO::getProductId, productId)
                        .eq(accrualDate != null, ProductFeeAccrualDO::getAccrualDate, accrualDate)
                        .orderByDesc(ProductFeeAccrualDO::getAccrualDate)
                        .orderByDesc(ProductFeeAccrualDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    private long calcDailyFeeFen(long aumFen, BigDecimal annualRate) {
        if (aumFen <= 0 || annualRate == null || annualRate.compareTo(BigDecimal.ZERO) <= 0) {
            return 0L;
        }
        return BigDecimal.valueOf(aumFen)
                .multiply(annualRate)
                .divide(DAYS_PER_YEAR, 0, RoundingMode.HALF_UP)
                .longValue();
    }

    private static BigDecimal nonNullDec(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static long nonNullLong(Long v) {
        return v == null ? 0L : v;
    }

    // ===================== P0-2: 正式净值更正与关联订单差额重算 =====================

    @Override
    public Map<String, Object> previewNavCorrection(Long productId, LocalDate navDate, BigDecimal newNav) {
        if (productId == null || navDate == null || newNav == null || newNav.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "请指定产品、净值日期和有效的新单位净值（>0）");
        }
        ProductDO product = productService.getValidProduct(productId);
        ProductNavDO officialNav = requireOfficialNav(productId, navDate);
        List<TaConfirmDO> affected = taManager.findActiveConfirmsByOfficialNav(productId, officialNav.getId(), navDate);

        BigDecimal totalShareDelta = BigDecimal.ZERO;
        long totalPayoutDeltaFen = 0L;
        List<Map<String, Object>> items = new ArrayList<>();
        for (TaConfirmDO c : affected) {
            int biz = c.getBizType() == null ? 0 : c.getBizType();
            BigDecimal oldShares = nonNullDec(c.getConfirmShares());
            BigDecimal newShares = oldShares;
            BigDecimal holdingShareDelta;
            long payoutDeltaFen = 0L;
            String impactType = "NO_CHANGE";
            if (biz == BIZ_TYPE_PURCHASE) {
                long netFen = Math.max(0L, nonNullLong(c.getConfirmAmount()) - nonNullLong(c.getFee()));
                newShares = MoneyUtil.toYuan(netFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                impactType = "PURCHASE_SHARES_DELTA";
            } else if (biz == BIZ_TYPE_REINVEST) {
                long cashFen = Math.max(0L, nonNullLong(c.getConfirmAmount()));
                newShares = MoneyUtil.toYuan(cashFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                impactType = "REINVEST_SHARES_DELTA";
            } else if (biz == BIZ_TYPE_SWITCH_IN) {
                long netFen = Math.max(0L, nonNullLong(c.getConfirmAmount()));
                newShares = MoneyUtil.toYuan(netFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                holdingShareDelta = newShares.subtract(oldShares);
                impactType = "SWITCH_IN_SHARES_DELTA";
            } else if (biz == BIZ_TYPE_SWITCH_OUT) {
                TaConfirmDO inConfirm = c.getOrderId() != null ? taManager.findActiveSwitchInConfirm(c.getOrderId()) : null;
                TaManager.SwitchOutRecalc recalc = taManager.recalcSwitchOutByNewFromNav(c, product, inConfirm, newNav);
                if (inConfirm != null) {
                    oldShares = recalc.oldInShares();
                    newShares = recalc.newInShares();
                    holdingShareDelta = recalc.toHoldingShareDelta();
                    impactType = "SWITCH_OUT_TARGET_SHARES_DELTA";
                } else {
                    holdingShareDelta = BigDecimal.ZERO;
                    impactType = "SWITCH_OUT_AMOUNT_DELTA";
                }
            } else if (biz == BIZ_TYPE_REDEEM) {
                TradeOrderDO order = c.getOrderId() != null ? tradeOrderService.getValidOrder(c.getOrderId()) : null;
                boolean byShares = order != null && order.getRedeemMode() != null && order.getRedeemMode() > 0;
                if (!byShares) {
                    long grossFen = Math.max(0L, nonNullLong(c.getConfirmAmount()) + nonNullLong(c.getFee()));
                    newShares = MoneyUtil.toYuan(grossFen).divide(newNav, SHARES_SCALE, RoundingMode.HALF_UP);
                    holdingShareDelta = oldShares.subtract(newShares);
                    impactType = "REDEEM_SHARES_DELTA";
                } else {
                    BigDecimal rate = c.getAppliedFeeRate() != null ? c.getAppliedFeeRate() : BigDecimal.ZERO;
                    long newGross = MoneyUtil.toFen(oldShares.multiply(newNav));
                    FeeCalculator.RedeemBreakdown rb = feeCalculator.calcRedeem(newGross, rate);
                    payoutDeltaFen = rb.payout() - nonNullLong(c.getConfirmAmount());
                    holdingShareDelta = BigDecimal.ZERO;
                    impactType = "REDEEM_PAYOUT_DELTA";
                }
            } else {
                continue;
            }
            totalShareDelta = totalShareDelta.add(holdingShareDelta);
            totalPayoutDeltaFen += payoutDeltaFen;

            if (items.size() < 50) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("confirmNo", c.getConfirmNo());
                row.put("orderNo", c.getOrderNo());
                row.put("customerName", c.getCustomerName());
                row.put("bizType", biz);
                row.put("impactType", impactType);
                row.put("oldShares", oldShares);
                row.put("newShares", newShares);
                row.put("holdingShareDelta", holdingShareDelta);
                row.put("payoutDeltaFen", payoutDeltaFen);
                items.add(row);
            }
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("productId", product.getId());
        res.put("productCode", product.getProductCode());
        res.put("productName", product.getName());
        res.put("navDate", navDate.toString());
        res.put("oldNav", officialNav.getNav());
        res.put("newNav", newNav);
        res.put("oldVersion", officialNav.getVersion() == null ? 1 : officialNav.getVersion());
        res.put("affectedOrderCount", affected.size());
        res.put("totalShareDelta", totalShareDelta);
        res.put("totalPayoutDeltaFen", totalPayoutDeltaFen);
        res.put("items", items);
        return res;
    }

    @Override
    public ProductNavCorrectionDO executeNavCorrection(Long productId, LocalDate navDate, BigDecimal newNav,
                                                       BigDecimal newAccNav, String reason,
                                                       Long approvalRequestId, String makerUsername,
                                                       String checkerUsername) {
        if (!StringUtils.hasText(reason)) {
            throw new ServiceException(400, "请填写正式净值更正原因");
        }
        if (newNav == null || newNav.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException(400, "更正后净值必须大于 0");
        }
        ProductDO product = productService.getValidProduct(productId);
        ProductNavDO beforeNav = requireOfficialNav(productId, navDate);
        if (newNav.compareTo(beforeNav.getNav()) == 0) {
            throw new ServiceException(400, "更正后单位净值与原正式净值一致，无需重算");
        }
        BigDecimal resolvedAccNav = newAccNav != null ? newAccNav : newNav;
        String ncKey = serialService.dateKey("NC");
        String correctionNo = ncKey + serialService.nextFormatted(ncKey, 6);
        return taManager.executeNavCorrectionAtomically(
                product, beforeNav, navDate, newNav, resolvedAccNav, reason,
                correctionNo, approvalRequestId, makerUsername, checkerUsername);
    }

    @Override
    public PageResult<ProductNavCorrectionDO> getNavCorrectionPage(Long productId, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<ProductNavCorrectionDO> qw = new LambdaQueryWrapper<ProductNavCorrectionDO>()
                .eq(productId != null, ProductNavCorrectionDO::getProductId, productId)
                .orderByDesc(ProductNavCorrectionDO::getId);
        if (!scope.isAllOrg()) {
            qw.inSql(ProductNavCorrectionDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND org_code = '" + scope.getOrgCode().replace("'", "") + "'");
        }
        if (scope.isProductTypeRestricted()) {
            String ptList = scope.getAllowedProductTypes().stream().map(String::valueOf).collect(Collectors.joining(","));
            qw.inSql(ProductNavCorrectionDO::getProductId,
                    "SELECT id FROM product WHERE deleted = 0 AND type IN (" + ptList + ")");
        }
        Page<ProductNavCorrectionDO> page = navCorrectionMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }
}
