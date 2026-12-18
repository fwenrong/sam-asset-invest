package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.dal.mysql.AlertRecordMapper;
import com.sam.invest.system.dal.mysql.AlertRuleMapper;
import com.sam.invest.system.dal.mysql.ApprovalRequestMapper;
import com.sam.invest.system.enums.ApprovalStatus;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 盘中异常监控与自动化告警扫描引擎。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntradayMonitorService {

    private final BankGatewayTxnMapper gatewayTxnMapper;
    private final BankStatementReconcileMapper reconcileMapper;
    private final SettlementBillMapper billMapper;
    private final BankTransactionMapper bankTransactionMapper;
    private final CustomerMapper customerMapper;
    private final CustomerFundAccountMapper fundAccountMapper;
    private final TradeOrderMapper tradeOrderMapper;
    private final TradeRiskEvidenceMapper riskEvidenceMapper;
    private final ProductMapper productMapper;
    private final ProductNavMapper productNavMapper;
    private final ApprovalRequestMapper approvalRequestMapper;
    private final AlertRuleMapper alertRuleMapper;
    private final AlertRecordMapper alertRecordMapper;
    private final FundAccountAnomalyMapper fundAnomalyMapper;
    private final FundAnomalyService fundAnomalyService;
    private final AlertService alertService;
    private final DataScopeService dataScopeService;
    private final TradeCalendarService tradeCalendarService;

    @Value("${sam.monitor.gateway-stuck-minutes:5}")
    private long gatewayStuckMinutes;

    @Value("${sam.monitor.unpaid-order-warn-minutes:30}")
    private long unpaidOrderWarnMinutes;

    public Map<String, Object> getIntradayOverview() {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LocalDate today = LocalDate.now();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime stuckCutoff = LocalDateTime.now().minusMinutes(Math.max(1L, gatewayStuckMinutes));
        LocalDateTime unpaidCutoff = LocalDateTime.now().minusMinutes(Math.max(1L, unpaidOrderWarnMinutes));

        boolean scopeRestricted = !scope.isAllOrg() || scope.isBookRestricted();
        LambdaQueryWrapper<BankGatewayTxnDO> stuckQw = new LambdaQueryWrapper<BankGatewayTxnDO>()
                .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING")
                .le(BankGatewayTxnDO::getCreateTime, stuckCutoff)
                .orderByAsc(BankGatewayTxnDO::getId);
        if (!scopeRestricted) {
            stuckQw.last("LIMIT 20");
        }
        List<BankGatewayTxnDO> stuckTxns = filterGatewayTxnsByScope(
                gatewayTxnMapper.selectList(stuckQw), scope, 20);

        LambdaQueryWrapper<BankGatewayTxnDO> failedQw = new LambdaQueryWrapper<BankGatewayTxnDO>()
                .in(BankGatewayTxnDO::getStatus, "BOUNCED", "FAILED")
                .ge(BankGatewayTxnDO::getUpdateTime, todayStart)
                .orderByDesc(BankGatewayTxnDO::getId);
        if (!scopeRestricted) {
            failedQw.last("LIMIT 20");
        }
        List<BankGatewayTxnDO> failedTxnsToday = filterGatewayTxnsByScope(
                gatewayTxnMapper.selectList(failedQw), scope, 20);

        LambdaQueryWrapper<BankStatementReconcileDO> diffQw = new LambdaQueryWrapper<BankStatementReconcileDO>()
                .ne(BankStatementReconcileDO::getMatchStatus, "MATCHED")
                .eq(BankStatementReconcileDO::getResolved, 0)
                .orderByDesc(BankStatementReconcileDO::getId);
        if (!scopeRestricted) {
            diffQw.last("LIMIT 20");
        }
        List<BankStatementReconcileDO> openDiffs = filterReconcileRowsByScope(
                reconcileMapper.selectList(diffQw), scope, 20);

        List<TradeOrderDO> unpaidTimeoutWarn = tradeOrderMapper.selectList(
                new LambdaQueryWrapper<TradeOrderDO>()
                        .eq(!scope.isAllOrg(), TradeOrderDO::getOrgCode, scope.getOrgCode())
                        .eq(TradeOrderDO::getBizType, 0)
                        .eq(TradeOrderDO::getStatus, "SUBMIT")
                        .le(TradeOrderDO::getCreateTime, unpaidCutoff)
                        .orderByAsc(TradeOrderDO::getId)
                        .last("LIMIT 20"));

        List<TradeOrderDO> coolingOrders = tradeOrderMapper.selectList(
                new LambdaQueryWrapper<TradeOrderDO>()
                        .eq(!scope.isAllOrg(), TradeOrderDO::getOrgCode, scope.getOrgCode())
                        .eq(TradeOrderDO::getCallbackConfirmed, 1)
                        .ne(TradeOrderDO::getStatus, "CANCELLED")
                        .orderByAsc(TradeOrderDO::getCoolingUntil)
                        .last("LIMIT 20"));

        List<TradeRiskEvidenceDO> riskBlocksToday = riskEvidenceMapper.selectList(
                new LambdaQueryWrapper<TradeRiskEvidenceDO>()
                        .eq(!scope.isAllOrg(), TradeRiskEvidenceDO::getOrgCode, scope.getOrgCode())
                        .eq(TradeRiskEvidenceDO::getDecision, "BLOCK")
                        .ge(TradeRiskEvidenceDO::getCreateTime, todayStart)
                        .orderByDesc(TradeRiskEvidenceDO::getId)
                        .last("LIMIT 20"));

        List<ApprovalRequestDO> pendingApprovals = approvalRequestMapper.selectList(
                new LambdaQueryWrapper<ApprovalRequestDO>()
                        .eq(!scope.isAllOrg(), ApprovalRequestDO::getOrgCode, scope.getOrgCode())
                        .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING)
                        .orderByAsc(ApprovalRequestDO::getId)
                        .last("LIMIT 20"));

        boolean isTradingDay = tradeCalendarService.isTradingDay(today);
        List<ProductDO> missingNavProducts = findMissingNavProducts(today, scope.isAllOrg() ? null : scope.getOrgCode(), isTradingDay);

        long openAlertCount = alertRecordMapper.selectCount(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(AlertRecordDO::getStatus, "OPEN"));
        long criticalAlertCount = alertRecordMapper.selectCount(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(AlertRecordDO::getStatus, "OPEN")
                .eq(AlertRecordDO::getSeverity, "CRITICAL"));

        LambdaQueryWrapper<FundAccountAnomalyDO> anomalyQw = new LambdaQueryWrapper<FundAccountAnomalyDO>()
                .in(FundAccountAnomalyDO::getStatus, List.of("OPEN", "INVESTIGATING"))
                .orderByDesc(FundAccountAnomalyDO::getId)
                .last("LIMIT 20");
        if (!scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                anomalyQw.in(FundAccountAnomalyDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                anomalyQw.eq(FundAccountAnomalyDO::getBookCode, scope.getBookCode());
            }
        }
        List<FundAccountAnomalyDO> openAnomalies = fundAnomalyMapper.selectList(anomalyQw);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("bizDate", today.toString());
        summary.put("tradingDay", isTradingDay);
        summary.put("stuckGatewayCount", stuckTxns.size());
        summary.put("failedGatewayTodayCount", failedTxnsToday.size());
        summary.put("openReconcileDiffCount", openDiffs.size());
        summary.put("unpaidOrderWarnCount", unpaidTimeoutWarn.size());
        summary.put("coolingOrderCount", coolingOrders.size());
        summary.put("missingNavCount", missingNavProducts.size());
        summary.put("riskBlockTodayCount", riskBlocksToday.size());
        summary.put("pendingApprovalCount", pendingApprovals.size());
        summary.put("openAlertCount", openAlertCount);
        summary.put("criticalAlertCount", criticalAlertCount);
        summary.put("fundAnomalyCount", openAnomalies.size());

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("summary", summary);
        res.put("stuckGatewayTxns", stuckTxns);
        res.put("failedGatewayTxns", failedTxnsToday);
        res.put("openReconcileDiffs", openDiffs);
        res.put("unpaidOrderWarns", unpaidTimeoutWarn);
        res.put("coolingOrders", coolingOrders);
        res.put("missingNavProducts", missingNavProducts);
        res.put("riskBlocksToday", riskBlocksToday);
        res.put("pendingApprovals", pendingApprovals);
        res.put("fundAnomalies", openAnomalies);
        return res;
    }

    @Scheduled(fixedDelayString = "${sam.alert.scan-delay-ms:60000}")
    public void scheduledScan() {
        try {
            scanAndTriggerAlerts();
        } catch (Exception ex) {
            log.warn("[intradayScan] scheduled alert scan failed: {}", ex.getMessage());
        }
    }

    public Map<String, Object> scanAndTriggerAlerts() {
        LocalDate today = LocalDate.now();
        LocalDateTime todayStart = today.atStartOfDay();
        boolean isTradingDay = tradeCalendarService.isTradingDay(today);
        List<AlertRuleDO> rules = alertRuleMapper.selectAllEnabled();
        int triggered = 0;
        boolean fundAnomalyScanned = false;

        for (AlertRuleDO rule : rules) {
            long threshold = rule.getThresholdVal() != null && rule.getThresholdVal() > 0 ? rule.getThresholdVal() : 1L;
            switch (rule.getCategory()) {
                case "GATEWAY_STUCK" -> {
                    LocalDateTime cutoff = LocalDateTime.now().minusMinutes(threshold);
                    List<BankGatewayTxnDO> stuck = gatewayTxnMapper.selectList(
                            new LambdaQueryWrapper<BankGatewayTxnDO>()
                                    .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING")
                                    .le(BankGatewayTxnDO::getCreateTime, cutoff)
                                    .last("LIMIT 10"));
                    for (BankGatewayTxnDO txn : stuck) {
                        AlertRecordDO rec = alertService.triggerAlert(
                                rule.getRuleCode(),
                                "GW:" + txn.getGatewayTxnNo(),
                                "HQ",
                                "网关指令长时间滞留：" + txn.getGatewayTxnNo(),
                                "通道 " + txn.getChannelCode() + " / 状态 " + txn.getStatus()
                                        + " / 金额 " + txn.getAmount() + " 分，请查证回执",
                                "{\"gatewayTxnNo\":\"" + txn.getGatewayTxnNo() + "\",\"channel\":\"" + txn.getChannelCode() + "\"}");
                        if (rec != null) {
                            triggered++;
                        }
                    }
                }
                case "GATEWAY_FAIL" -> {
                    List<BankGatewayTxnDO> failed = gatewayTxnMapper.selectList(
                            new LambdaQueryWrapper<BankGatewayTxnDO>()
                                    .in(BankGatewayTxnDO::getStatus, "BOUNCED", "FAILED")
                                    .ge(BankGatewayTxnDO::getUpdateTime, todayStart)
                                    .last("LIMIT 10"));
                    for (BankGatewayTxnDO txn : failed) {
                        AlertRecordDO rec = alertService.triggerAlert(
                                rule.getRuleCode(),
                                "GW_FAIL:" + txn.getGatewayTxnNo(),
                                "HQ",
                                "网关退票/失败告警：" + txn.getGatewayTxnNo(),
                                "通道 " + txn.getChannelCode() + " · 状态 " + txn.getStatus()
                                        + " · 原因：" + (txn.getFailReason() != null ? txn.getFailReason() : "未知"),
                                "{\"gatewayTxnNo\":\"" + txn.getGatewayTxnNo() + "\",\"status\":\"" + txn.getStatus() + "\"}");
                        if (rec != null) {
                            triggered++;
                        }
                    }
                }
                case "RECONCILE_DIFF" -> {
                    Long openDiffs = reconcileMapper.selectCount(
                            new LambdaQueryWrapper<BankStatementReconcileDO>()
                                    .ne(BankStatementReconcileDO::getMatchStatus, "MATCHED")
                                    .eq(BankStatementReconcileDO::getResolved, 0));
                    long cnt = openDiffs == null ? 0L : openDiffs;
                    if (cnt >= threshold) {
                        AlertRecordDO rec = alertService.triggerAlert(
                                rule.getRuleCode(),
                                "RECON:" + today,
                                "HQ",
                                "银行对账单存在未核销差异（" + cnt + " 条）",
                                "请前往资金清算-三方对账单台账核查并人工平账或提交复核",
                                "{\"openDiffCount\":" + cnt + "}");
                        if (rec != null) {
                            triggered++;
                        }
                    }
                }
                case "NAV_MISSING" -> {
                    if (isTradingDay) {
                        List<ProductDO> missing = findMissingNavProducts(today, null, true);
                        if (missing.size() >= threshold) {
                            String codes = missing.stream().limit(5).map(ProductDO::getProductCode)
                                    .collect(Collectors.joining(","));
                            AlertRecordDO rec = alertService.triggerAlert(
                                    rule.getRuleCode(),
                                    "NAV:" + today,
                                    "HQ",
                                    today + " 有 " + missing.size() + " 只正常产品尚未发布当日净值",
                                    "缺失产品代码：" + codes + (missing.size() > 5 ? " 等" : ""),
                                    "{\"missingCount\":" + missing.size() + "}");
                            if (rec != null) {
                                triggered++;
                            }
                        }
                    }
                }
                case "APPROVAL_BACKLOG" -> {
                    Long pending = approvalRequestMapper.selectCount(
                            new LambdaQueryWrapper<ApprovalRequestDO>()
                                    .eq(ApprovalRequestDO::getStatus, ApprovalStatus.PENDING));
                    long cnt = pending == null ? 0L : pending;
                    if (cnt >= threshold) {
                        AlertRecordDO rec = alertService.triggerAlert(
                                rule.getRuleCode(),
                                "APPROVAL:" + today,
                                "HQ",
                                "双人复核工单待审积压（" + cnt + " 单）",
                                "请复核岗及时处理待审核的高风险业务工单",
                                "{\"pendingCount\":" + cnt + "}");
                        if (rec != null) {
                            triggered++;
                        }
                    }
                }
                case "FUND_ANOMALY" -> {
                    if (!fundAnomalyScanned) {
                        fundAnomalyScanned = true;
                        Map<String, Object> anoRes = fundAnomalyService.scanFundAccountAnomalies(null, today);
                        Object cntObj = anoRes.get("newAnomalies");
                        if (cntObj instanceof Number n) {
                            triggered += n.intValue();
                        }
                    }
                }
                default -> {
                    // RISK_BLOCK 由交易风控决策发生时实时触发，不需批扫描
                }
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("scannedRules", rules.size());
        res.put("triggeredOrActiveAlerts", triggered);
        res.put("scannedAt", LocalDateTime.now().toString());
        return res;
    }

    private List<ProductDO> findMissingNavProducts(LocalDate today, String orgFilter, boolean isTradingDay) {
        if (!isTradingDay) {
            return List.of();
        }
        List<ProductDO> activeProducts = productMapper.selectList(
                new LambdaQueryWrapper<ProductDO>()
                        .eq(ProductDO::getStatus, 0)
                        .eq(orgFilter != null, ProductDO::getOrgCode, orgFilter)
                        .orderByAsc(ProductDO::getId));
        if (activeProducts.isEmpty()) {
            return List.of();
        }
        Set<Long> navPresentIds = productNavMapper.selectList(
                        new LambdaQueryWrapper<ProductNavDO>().eq(ProductNavDO::getNavDate, today))
                .stream()
                .map(ProductNavDO::getProductId)
                .collect(Collectors.toSet());
        List<ProductDO> missing = new ArrayList<>();
        for (ProductDO p : activeProducts) {
            if (!navPresentIds.contains(p.getId())) {
                missing.add(p);
            }
        }
        return missing;
    }

    private List<BankGatewayTxnDO> filterGatewayTxnsByScope(List<BankGatewayTxnDO> txns, DataScopeInfo scope, int limit) {
        if (txns.isEmpty() || (scope.isAllOrg() && !scope.isBookRestricted())) {
            return txns.size() > limit ? txns.subList(0, limit) : txns;
        }
        Set<Long> billIds = txns.stream()
                .filter(t -> t.getRefId() != null && t.getBizType() != null && t.getBizType().startsWith("BILL_"))
                .map(BankGatewayTxnDO::getRefId)
                .collect(Collectors.toSet());
        Map<Long, SettlementBillDO> billMap = billIds.isEmpty()
                ? Collections.emptyMap()
                : billMapper.selectList(new LambdaQueryWrapper<SettlementBillDO>().in(SettlementBillDO::getId, billIds))
                        .stream().collect(Collectors.toMap(SettlementBillDO::getId, b -> b, (a, b) -> a));

        Set<Long> custIds = txns.stream().map(BankGatewayTxnDO::getCustomerId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, CustomerDO> custMap = custIds.isEmpty()
                ? Collections.emptyMap()
                : customerMapper.selectList(new LambdaQueryWrapper<CustomerDO>().in(CustomerDO::getId, custIds))
                        .stream().collect(Collectors.toMap(CustomerDO::getId, c -> c, (a, b) -> a));

        Set<Long> faIds = txns.stream().map(BankGatewayTxnDO::getFundAccountId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, CustomerFundAccountDO> faMap = faIds.isEmpty()
                ? Collections.emptyMap()
                : fundAccountMapper.selectList(new LambdaQueryWrapper<CustomerFundAccountDO>().in(CustomerFundAccountDO::getId, faIds))
                        .stream().collect(Collectors.toMap(CustomerFundAccountDO::getId, f -> f, (a, b) -> a));

        Map<String, ProductDO> prodByAcc = DashboardScopeFilter.loadProductByAccountMap(productMapper);

        return txns.stream().filter(t -> {
            if (t.getRefId() != null && t.getBizType() != null && t.getBizType().startsWith("BILL_")) {
                SettlementBillDO bill = billMap.get(t.getRefId());
                if (bill != null) {
                    return DashboardScopeFilter.isOrgAndBookAllowed(scope, bill.getOrgCode(), bill.getBookCode());
                }
            }
            if (t.getCustomerId() != null || t.getFundAccountId() != null) {
                CustomerDO c = t.getCustomerId() != null ? custMap.get(t.getCustomerId()) : null;
                CustomerFundAccountDO fa = t.getFundAccountId() != null ? faMap.get(t.getFundAccountId()) : null;
                if (!scope.isAllOrg() && (c == null
                        || !Objects.equals(scope.getOrgCode(), DataScopeServiceImpl.normalizeOrg(c.getOrgCode())))) {
                    return false;
                }
                if (fa != null) {
                    return scope.isBookAllowed(fa.getBookCode());
                }
                if (scope.isBookRestricted()) {
                    ProductDO p = StringUtils.hasText(t.getOurAccountNo()) ? prodByAcc.get(t.getOurAccountNo().trim()) : null;
                    return p != null && scope.isBookAllowed(p.getBookCode());
                }
                return c != null;
            }
            if (StringUtils.hasText(t.getOurAccountNo())) {
                ProductDO p = prodByAcc.get(t.getOurAccountNo().trim());
                if (p != null) {
                    return DashboardScopeFilter.isOrgAndBookAllowed(scope, p.getOrgCode(), p.getBookCode());
                }
            }
            return false;
        }).limit(limit).collect(Collectors.toList());
    }

    private List<BankStatementReconcileDO> filterReconcileRowsByScope(List<BankStatementReconcileDO> rows,
                                                                      DataScopeInfo scope, int limit) {
        List<BankStatementReconcileDO> filtered = DashboardScopeFilter.filterReconcileRows(
                rows, scope, billMapper, bankTransactionMapper, productMapper);
        return filtered.size() > limit ? filtered.subList(0, limit) : filtered;
    }
}
