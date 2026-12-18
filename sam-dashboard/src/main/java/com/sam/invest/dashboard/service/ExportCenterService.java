package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.CryptoHashUtil;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.ExportRecordDO;
import com.sam.invest.dashboard.dal.mysql.AmlReportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.ExportRecordMapper;
import com.sam.invest.dashboard.service.manager.AmlComplianceManager;
import com.sam.invest.dashboard.service.manager.ExportCenterManager;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.holding.dal.mysql.HoldingSnapshotMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.FinVoucherEntryMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 统一对账单与交易交割凭证导出中心（强制写 export_record SHA-256 不可篡改审计台账）。
 */
@Service
@RequiredArgsConstructor
public class ExportCenterService {

    private final ExportRecordMapper exportRecordMapper;
    private final BankStatementReconcileMapper reconcileMapper;
    private final SettlementBillMapper billMapper;
    private final BankTransactionMapper bankTransactionMapper;
    private final TradeOrderMapper tradeOrderMapper;
    private final TradeRiskEvidenceMapper riskEvidenceMapper;
    private final HoldingMapper holdingMapper;
    private final HoldingSnapshotMapper holdingSnapshotMapper;
    private final ProductMapper productMapper;
    private final CustomerMapper customerMapper;
    private final AmlReportRecordMapper amlReportMapper;
    private final CustomerFundTxnMapper customerFundTxnMapper;
    private final FinVoucherEntryMapper finVoucherEntryMapper;
    private final FinLedgerBookService ledgerBookService;
    private final AmlComplianceManager amlComplianceManager;
    private final DataScopeService dataScopeService;
    private final SerialService serialService;
    private final ExportCenterManager exportCenterManager;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public record ExportFileResult(byte[] bytes, String fileName, String contentType,
                                   String exportNo, String sha256, int rowCount) {
    }

    public PageResult<ExportRecordDO> getHistory(String exportType, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<ExportRecordDO> qw = new LambdaQueryWrapper<ExportRecordDO>()
                .eq(!scope.isAllOrg(), ExportRecordDO::getOrgCode, scope.getOrgCode())
                .eq(StringUtils.hasText(exportType), ExportRecordDO::getExportType, exportType)
                .orderByDesc(ExportRecordDO::getId);
        Page<ExportRecordDO> page = exportRecordMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    public ExportFileResult exportReconcileStatement(LocalDate statementDate, String matchStatus,
                                                     Integer resolved, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LocalDate targetDate = statementDate != null ? statementDate : LocalDate.now();
        List<BankStatementReconcileDO> rows = reconcileMapper.selectList(
                new LambdaQueryWrapper<BankStatementReconcileDO>()
                        .eq(BankStatementReconcileDO::getStatementDate, targetDate)
                        .eq(StringUtils.hasText(matchStatus), BankStatementReconcileDO::getMatchStatus, matchStatus)
                        .eq(resolved != null, BankStatementReconcileDO::getResolved, resolved)
                        .orderByAsc(BankStatementReconcileDO::getId));
        rows = filterReconcileRowsByScope(rows, scope);

        StringBuilder sb = new StringBuilder();
        sb.append(CryptoHashUtil.toCsvLine(List.of(
                "对账批次号", "对账日期", "银行流水号", "方向", "银行金额(元)",
                "系统单据号", "系统金额(元)", "我方账号", "对方账号", "对方户名",
                "勾兑状态", "平账状态", "核销人", "摘要")));
        for (BankStatementReconcileDO r : rows) {
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    nonNullStr(r.getBatchNo()),
                    r.getStatementDate() != null ? r.getStatementDate().toString() : "",
                    nonNullStr(r.getBankTxnNo()),
                    Objects.equals(r.getDirection(), 0) ? "入金" : (Objects.equals(r.getDirection(), 1) ? "出金" : ""),
                    r.getBankAmount() != null ? MoneyUtil.toYuanPlain(r.getBankAmount()) : "",
                    nonNullStr(r.getBillNo()),
                    r.getBillAmount() != null ? MoneyUtil.toYuanPlain(r.getBillAmount()) : "",
                    nonNullStr(r.getOurAccountNo()),
                    nonNullStr(r.getCounterAccountNo()),
                    nonNullStr(r.getCounterAccountName()),
                    nonNullStr(r.getMatchStatus()),
                    Objects.equals(r.getResolved(), 1) ? "已平账" : "待处理",
                    nonNullStr(r.getResolveOperator()),
                    nonNullStr(r.getSummary()))));
        }

        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        String fileName = "reconcile_statement_" + targetDate + ".csv";
        return saveAuditRecord("RECONCILE_STATEMENT", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("statementDate", targetDate.toString(), "matchStatus", nonNullStr(matchStatus)),
                rows.size(), bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    public ExportFileResult exportTradeOrderLedger(LocalDate beginDate, LocalDate endDate, String status,
                                                   Integer bizType, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<TradeOrderDO> qw = new LambdaQueryWrapper<TradeOrderDO>()
                .eq(!scope.isAllOrg(), TradeOrderDO::getOrgCode, scope.getOrgCode())
                .ge(beginDate != null, TradeOrderDO::getApplyDate, beginDate)
                .le(endDate != null, TradeOrderDO::getApplyDate, endDate)
                .eq(StringUtils.hasText(status), TradeOrderDO::getStatus, status)
                .eq(bizType != null, TradeOrderDO::getBizType, bizType)
                .orderByDesc(TradeOrderDO::getId)
                .last("LIMIT 2000");
        List<TradeOrderDO> rows = tradeOrderMapper.selectList(qw);

        StringBuilder sb = new StringBuilder();
        sb.append(CryptoHashUtil.toCsvLine(List.of(
                "订单号", "机构", "业务类型", "客户名称", "产品代码", "产品名称",
                "申请日", "预计确认日", "申请金额(元)", "确认份额", "适用净值", "手续费(元)", "订单状态", "创建时间")));
        for (TradeOrderDO o : rows) {
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    o.getOrderNo(),
                    nonNullStr(o.getOrgCode()),
                    Objects.equals(o.getBizType(), 0) ? "申购" : "赎回",
                    o.getCustomerName(),
                    o.getProductCode(),
                    o.getProductName(),
                    o.getApplyDate() != null ? o.getApplyDate().toString() : "",
                    o.getConfirmDate() != null ? o.getConfirmDate().toString() : "",
                    MoneyUtil.toYuanPlain(o.getAmount()),
                    o.getShares() != null ? o.getShares().toPlainString() : "",
                    o.getNav() != null ? o.getNav().toPlainString() : "",
                    o.getFee() != null ? MoneyUtil.toYuanPlain(o.getFee()) : "0.00",
                    o.getStatus(),
                    o.getCreateTime() != null ? o.getCreateTime().toString() : "")));
        }

        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        String fileName = "trade_orders_" + LocalDate.now() + ".csv";
        return saveAuditRecord("TRADE_ORDER_LEDGER", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("status", nonNullStr(status), "beginDate", String.valueOf(beginDate), "endDate", String.valueOf(endDate)),
                rows.size(), bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    public ExportFileResult exportTradeVoucher(Long orderId, String operator) {
        TradeOrderDO order = tradeOrderMapper.selectById(orderId);
        if (order == null) {
            throw new ServiceException(404, "交易订单不存在，无法生成交割凭证");
        }
        dataScopeService.checkOrg(order.getOrgCode());

        String html = """
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                  <meta charset="UTF-8" />
                  <title>汇盈通交易交割电子凭证 - %s</title>
                  <style>
                    body { font-family: "PingFang SC", "Microsoft YaHei", sans-serif; margin: 32px; color: #1e293b; }
                    .voucher { max-width: 780px; margin: 0 auto; border: 1px solid #cbd5e1; border-radius: 8px; padding: 24px 28px; }
                    h1 { font-size: 20px; margin: 0 0 6px; color: #0f172a; }
                    .sub { font-size: 12px; color: #64748b; margin-bottom: 18px; }
                    table { width: 100%%; border-collapse: collapse; margin-top: 10px; }
                    th, td { border: 1px solid #e2e8f0; padding: 8px 12px; text-align: left; font-size: 13px; }
                    th { background: #f8fafc; width: 150px; color: #475569; font-weight: 600; }
                    .evidence { margin-top: 16px; padding: 10px 12px; background: #f8fafc; border: 1px dashed #cbd5e1; font-family: monospace; font-size: 12px; word-break: break-all; }
                    .foot { margin-top: 16px; font-size: 12px; color: #64748b; display: flex; justify-content: space-between; }
                  </style>
                </head>
                <body>
                  <div class="voucher">
                    <h1>汇盈通 · 场外基金交易电子交割凭证</h1>
                    <div class="sub">订单号：%s &nbsp;|&nbsp; 机构：%s &nbsp;|&nbsp; 生成时间：%s</div>
                    <table>
                      <tr><th>客户名称</th><td>%s</td><th>业务类型</th><td>%s</td></tr>
                      <tr><th>产品代码</th><td>%s</td><th>产品名称</th><td>%s</td></tr>
                      <tr><th>申请日期</th><td>%s</td><th>确认日期</th><td>%s</td></tr>
                      <tr><th>申请金额(元)</th><td>¥%s</td><th>手续费(元)</th><td>¥%s</td></tr>
                      <tr><th>确认净值</th><td>%s</td><th>确认份额</th><td>%s</td></tr>
                      <tr><th>订单状态</th><td>%s</td><th>经办/操作人</th><td>%s</td></tr>
                    </table>
                    <div class="evidence"><strong>下单合规与风控证据快照：</strong><br/>%s</div>
                    <div class="foot">
                      <span>导出操作员：%s</span>
                      <span>本凭证经系统 SHA-256 存证并计入 export_record 审计台账</span>
                    </div>
                  </div>
                </body>
                </html>
                """.formatted(
                esc(order.getOrderNo()),
                esc(order.getOrderNo()),
                esc(order.getOrgCode()),
                esc(LocalDateTime.now().toString()),
                esc(order.getCustomerName()),
                Objects.equals(order.getBizType(), 0) ? "基金申购" : "基金赎回",
                esc(order.getProductCode()),
                esc(order.getProductName()),
                esc(order.getApplyDate() != null ? order.getApplyDate().toString() : "-"),
                esc(order.getConfirmDate() != null ? order.getConfirmDate().toString() : "-"),
                esc(MoneyUtil.toYuanPlain(order.getAmount())),
                esc(order.getFee() != null ? MoneyUtil.toYuanPlain(order.getFee()) : "0.00"),
                esc(order.getNav() != null ? order.getNav().toPlainString() : "-"),
                esc(order.getShares() != null ? order.getShares().toPlainString() : "-"),
                esc(order.getStatus()),
                esc(nonNullStr(order.getCreator())),
                esc(nonNullStr(order.getRiskEvidenceJson())),
                esc(operator));

        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        String fileName = "voucher_" + order.getOrderNo() + ".html";
        return saveAuditRecord("TRADE_VOUCHER", fileName, "text/html; charset=UTF-8", "HTML",
                Map.of("orderId", orderId, "orderNo", order.getOrderNo()),
                1, bytes, DataScopeServiceImpl.normalizeOrg(order.getOrgCode()), operator);
    }

    public ExportFileResult exportHoldingStatement(Long customerId, LocalDate snapshotDate, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        if (customerId != null) {
            CustomerDO targetCustomer = customerMapper.selectById(customerId);
            if (targetCustomer != null) {
                dataScopeService.checkOrgAndOwner(targetCustomer.getOrgCode(), targetCustomer.getOwnerUserId());
            }
        }
        StringBuilder sb = new StringBuilder();
        int rowCount;
        String fileName;

        Map<Long, ProductDO> prodMap = productMapper.selectList(null).stream()
                .collect(Collectors.toMap(ProductDO::getId, p -> p, (a, b) -> a));
        Map<Long, CustomerDO> custMap = (scope.isSelfOnly() || !scope.isAllOrg())
                ? customerMapper.selectList(null).stream()
                        .collect(Collectors.toMap(CustomerDO::getId, c -> c, (a, b) -> a))
                : Collections.emptyMap();

        if (snapshotDate != null) {
            List<HoldingSnapshotDO> snaps = holdingSnapshotMapper.selectList(
                    new LambdaQueryWrapper<HoldingSnapshotDO>()
                            .eq(!scope.isAllOrg(), HoldingSnapshotDO::getOrgCode, scope.getOrgCode())
                            .eq(HoldingSnapshotDO::getSnapshotDate, snapshotDate)
                            .eq(customerId != null, HoldingSnapshotDO::getCustomerId, customerId)
                            .orderByAsc(HoldingSnapshotDO::getCustomerId, HoldingSnapshotDO::getProductId));
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    "快照日期", "客户ID", "客户名称", "产品代码", "产品名称",
                    "持有份额", "可用份额", "冻结份额", "单位净值", "持有成本(元)", "快照市值(元)", "浮动盈亏(元)")));
            int cnt = 0;
            for (HoldingSnapshotDO s : snaps) {
                if (!scope.isAllOrg()
                        && !Objects.equals(scope.getOrgCode(), DataScopeServiceImpl.normalizeOrg(s.getOrgCode()))) {
                    continue;
                }
                ProductDO p = prodMap.get(s.getProductId());
                if (!isProductAllowedInScope(scope, p)) {
                    continue;
                }
                CustomerDO c = custMap.get(s.getCustomerId());
                if (!isCustomerAllowedInScope(scope, c)) {
                    continue;
                }
                sb.append(CryptoHashUtil.toCsvLine(List.of(
                        s.getSnapshotDate().toString(),
                        String.valueOf(s.getCustomerId()),
                        s.getCustomerName(),
                        s.getProductCode(),
                        s.getProductName(),
                        s.getShares().toPlainString(),
                        s.getAvailableShares().toPlainString(),
                        s.getFrozenShares().toPlainString(),
                        s.getNav().toPlainString(),
                        MoneyUtil.toYuanPlain(s.getCostAmount()),
                        MoneyUtil.toYuanPlain(s.getMarketValue()),
                        MoneyUtil.toYuanPlain(s.getUnrealizedProfit()))));
                cnt++;
            }
            rowCount = cnt;
            fileName = "holding_snapshot_statement_" + snapshotDate + ".csv";
        } else {
            List<HoldingDO> holdings = holdingMapper.selectList(
                    new LambdaQueryWrapper<HoldingDO>()
                            .eq(customerId != null, HoldingDO::getCustomerId, customerId)
                            .gt(HoldingDO::getShares, java.math.BigDecimal.ZERO)
                            .orderByAsc(HoldingDO::getCustomerId, HoldingDO::getProductId));
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    "客户ID", "产品ID", "产品代码", "产品名称", "持有份额", "冻结份额", "持仓成本(元)", "最新净值")));
            int cnt = 0;
            for (HoldingDO h : holdings) {
                ProductDO p = prodMap.get(h.getProductId());
                if (!isProductAllowedInScope(scope, p)) {
                    continue;
                }
                CustomerDO c = custMap.get(h.getCustomerId());
                if (!isCustomerAllowedInScope(scope, c)) {
                    continue;
                }
                sb.append(CryptoHashUtil.toCsvLine(List.of(
                        String.valueOf(h.getCustomerId()),
                        String.valueOf(h.getProductId()),
                        p != null ? p.getProductCode() : "",
                        p != null ? p.getName() : "",
                        h.getShares().toPlainString(),
                        h.getFrozenShares() != null ? h.getFrozenShares().toPlainString() : "0",
                        MoneyUtil.toYuanPlain(h.getCostAmount()),
                        p != null && p.getNav() != null ? p.getNav().toPlainString() : "")));
                cnt++;
            }
            rowCount = cnt;
            fileName = "holding_live_statement_" + LocalDate.now() + ".csv";
        }

        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        return saveAuditRecord("HOLDING_STATEMENT", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("customerId", String.valueOf(customerId), "snapshotDate", String.valueOf(snapshotDate)),
                rowCount, bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    public ExportFileResult exportRiskEvidenceLedger(String decision, Integer blacklistHit, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        List<TradeRiskEvidenceDO> rows = riskEvidenceMapper.selectList(
                new LambdaQueryWrapper<TradeRiskEvidenceDO>()
                        .eq(!scope.isAllOrg(), TradeRiskEvidenceDO::getOrgCode, scope.getOrgCode())
                        .eq(StringUtils.hasText(decision), TradeRiskEvidenceDO::getDecision, decision)
                        .eq(blacklistHit != null, TradeRiskEvidenceDO::getBlacklistHit, blacklistHit)
                        .orderByDesc(TradeRiskEvidenceDO::getId)
                        .last("LIMIT 2000"));
        StringBuilder sb = new StringBuilder();
        sb.append(CryptoHashUtil.toCsvLine(List.of(
                "证据编号", "决策结果", "命中黑名单", "规则版本号", "订单号", "客户名称",
                "产品代码", "TraceId", "SHA256摘要", "命中/拦截原因", "创建时间")));
        for (TradeRiskEvidenceDO e : rows) {
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    e.getEvidenceNo(),
                    e.getDecision(),
                    Objects.equals(e.getBlacklistHit(), 1) ? "是" : "否",
                    e.getRuleVersionNo() != null ? String.valueOf(e.getRuleVersionNo()) : "",
                    nonNullStr(e.getOrderNo()),
                    nonNullStr(e.getCustomerName()),
                    nonNullStr(e.getProductCode()),
                    nonNullStr(e.getTraceId()),
                    e.getEvidenceSha256(),
                    nonNullStr(e.getHitReason()),
                    e.getCreateTime() != null ? e.getCreateTime().toString() : "")));
        }
        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        String fileName = "risk_evidence_ledger_" + LocalDate.now() + ".csv";
        return saveAuditRecord("RISK_EVIDENCE", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("decision", nonNullStr(decision)),
                rows.size(), bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    public ExportFileResult exportAmlXml(Long reportId, String bookCode, LocalDate reportDate,
                                         String reportType, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        if (reportId != null) {
            AmlReportRecordDO rec = amlReportMapper.selectById(reportId);
            if (rec == null) {
                throw new ServiceException(1_010_002_001, "反洗钱监管报送记录不存在");
            }
            dataScopeService.checkBook(rec.getBookCode());
            FinLedgerBookDO book = ledgerBookService.getByBookCode(rec.getBookCode());
            String xml = rec.getXmlContent();
            if (!StringUtils.hasText(xml)) {
                List<CustomerFundTxnDO> txns = customerFundTxnMapper.selectList(
                        new LambdaQueryWrapper<CustomerFundTxnDO>()
                                .eq(CustomerFundTxnDO::getBookCode, rec.getBookCode())
                                .eq(CustomerFundTxnDO::getCustomerId, rec.getCustomerId())
                                .ge(rec.getReportDate() != null, CustomerFundTxnDO::getCreateTime,
                                        rec.getReportDate() != null ? rec.getReportDate().atStartOfDay() : LocalDate.now().atStartOfDay())
                                .lt(rec.getReportDate() != null, CustomerFundTxnDO::getCreateTime,
                                        rec.getReportDate() != null ? rec.getReportDate().plusDays(1).atStartOfDay() : LocalDate.now().plusDays(1).atStartOfDay()));
                xml = AmlXmlBuilder.buildSingleReportXml(rec, book, txns);
            }
            byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
            String exportType = "LARGE_VALUE".equals(rec.getReportType()) ? "AML_LVTR_XML" : "AML_STR_XML";
            String fileName = "AML_" + rec.getBookCode() + "_" + rec.getReportNo() + ".xml";
            ExportFileResult audit = saveAuditRecord(exportType, fileName, "application/xml; charset=UTF-8", "XML",
                    Map.of("reportId", reportId, "reportNo", rec.getReportNo(), "bookCode", rec.getBookCode()),
                    1, bytes, rec.getOrgCode(), operator);
            amlComplianceManager.markAmlExportedAtomically(
                    List.of(rec.getId()), audit.exportNo(), xml, audit.sha256());
            return audit;
        }

        String reqBook = null;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            reqBook = bookCode.trim().toUpperCase();
        }
        LocalDate targetDate = reportDate != null ? reportDate : LocalDate.now();
        LambdaQueryWrapper<AmlReportRecordDO> qw = new LambdaQueryWrapper<AmlReportRecordDO>()
                .eq(reqBook != null, AmlReportRecordDO::getBookCode, reqBook)
                .eq(AmlReportRecordDO::getReportDate, targetDate)
                .eq(StringUtils.hasText(reportType), AmlReportRecordDO::getReportType, reportType)
                .orderByAsc(AmlReportRecordDO::getId);
        if (reqBook == null && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                qw.in(AmlReportRecordDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                qw.eq(AmlReportRecordDO::getBookCode, scope.getBookCode());
            }
        }
        List<AmlReportRecordDO> records = amlReportMapper.selectList(qw);
        String effectiveBook = reqBook != null ? reqBook
                : (!records.isEmpty() ? records.get(0).getBookCode() : scope.getBookCode());
        FinLedgerBookDO book = ledgerBookService.getByBookCode(effectiveBook);
        List<List<CustomerFundTxnDO>> txnsPerRecord = records.stream()
                .map(r -> customerFundTxnMapper.selectList(
                        new LambdaQueryWrapper<CustomerFundTxnDO>()
                                .eq(CustomerFundTxnDO::getBookCode, r.getBookCode())
                                .eq(CustomerFundTxnDO::getCustomerId, r.getCustomerId())
                                .ge(CustomerFundTxnDO::getCreateTime, targetDate.atStartOfDay())
                                .lt(CustomerFundTxnDO::getCreateTime, targetDate.plusDays(1).atStartOfDay())))
                .toList();
        String packetNo = "PBOC-" + effectiveBook + "-" + targetDate.toString().replace("-", "");
        String xml = AmlXmlBuilder.buildBatchXml(packetNo, targetDate, book, records, txnsPerRecord);
        byte[] bytes = xml.getBytes(StandardCharsets.UTF_8);
        String fileName = "AML_PACKET_" + effectiveBook + "_" + targetDate + ".xml";
        String auditOrg = book != null ? book.getOrgCode() : (scope.isAllOrg() ? "HQ" : scope.getOrgCode());
        ExportFileResult audit = saveAuditRecord("AML_PACKET_XML", fileName, "application/xml; charset=UTF-8", "XML",
                Map.of("bookCode", nonNullStr(reqBook), "reportDate", targetDate.toString(), "reportType", nonNullStr(reportType)),
                records.size(), bytes, auditOrg, operator);
        if (!records.isEmpty()) {
            amlComplianceManager.markAmlExportedAtomically(
                    records.stream().map(AmlReportRecordDO::getId).toList(),
                    audit.exportNo(), null, audit.sha256());
        }
        return audit;
    }

    public ExportFileResult exportAmlLedger(String bookCode, String reportType,
                                            LocalDate beginDate, LocalDate endDate, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String reqBook = null;
        if (StringUtils.hasText(bookCode)) {
            dataScopeService.checkBook(bookCode);
            reqBook = bookCode.trim().toUpperCase();
        }
        LambdaQueryWrapper<AmlReportRecordDO> qw = new LambdaQueryWrapper<AmlReportRecordDO>()
                .eq(reqBook != null, AmlReportRecordDO::getBookCode, reqBook)
                .eq(StringUtils.hasText(reportType), AmlReportRecordDO::getReportType, reportType)
                .ge(beginDate != null, AmlReportRecordDO::getReportDate, beginDate)
                .le(endDate != null, AmlReportRecordDO::getReportDate, endDate)
                .orderByDesc(AmlReportRecordDO::getId)
                .last("LIMIT 2000");
        if (reqBook == null && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                qw.in(AmlReportRecordDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                qw.eq(AmlReportRecordDO::getBookCode, scope.getBookCode());
            }
        }
        List<AmlReportRecordDO> rows = amlReportMapper.selectList(qw);
        StringBuilder sb = new StringBuilder();
        sb.append(CryptoHashUtil.toCsvLine(List.of(
                "报送编号", "账套编码", "法人主体", "人行机构码", "类型", "特征码", "业务日期",
                "客户名称", "客户类别", "证件号", "资金账号", "涉及金额(元)", "交易笔数", "风险评分",
                "报送状态", "人行回执号", "报文SHA256", "触发依据")));
        for (AmlReportRecordDO r : rows) {
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    r.getReportNo(), r.getBookCode(), nonNullStr(r.getLegalEntityName()), nonNullStr(r.getPbocOrgCode()),
                    r.getReportType(), r.getFeatureCode(), r.getReportDate() != null ? r.getReportDate().toString() : "",
                    r.getCustomerName(), Integer.valueOf(1).equals(r.getCustomerType()) ? "机构" : "自然人",
                    nonNullStr(r.getCertNo()), nonNullStr(r.getAccountNo()),
                    MoneyUtil.toYuanPlain(r.getTotalAmountFen()),
                    String.valueOf(r.getTxnCount() != null ? r.getTxnCount() : 0),
                    String.valueOf(r.getRiskScore() != null ? r.getRiskScore() : 0),
                    r.getStatus(), nonNullStr(r.getPbocReceiptNo()), nonNullStr(r.getXmlSha256()),
                    nonNullStr(r.getReason()))));
        }
        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        String fileName = "aml_report_ledger_" + LocalDate.now() + ".csv";
        return saveAuditRecord("AML_REPORT_CSV", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("bookCode", nonNullStr(reqBook), "reportType", nonNullStr(reportType)),
                rows.size(), bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    public ExportFileResult exportFinVouchers(String bookCode, String voucherType,
                                              LocalDate beginDate, LocalDate endDate, String operator) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String targetBook = StringUtils.hasText(bookCode)
                ? bookCode.trim().toUpperCase()
                : (scope.isAllOrg() ? null : scope.getBookCode());
        if (StringUtils.hasText(targetBook)) {
            dataScopeService.checkBook(targetBook);
        }
        LambdaQueryWrapper<FinVoucherEntryDO> qw = new LambdaQueryWrapper<FinVoucherEntryDO>()
                .eq(StringUtils.hasText(targetBook), FinVoucherEntryDO::getBookCode, targetBook)
                .eq(StringUtils.hasText(voucherType), FinVoucherEntryDO::getVoucherType, voucherType)
                .ge(beginDate != null, FinVoucherEntryDO::getBizDate, beginDate)
                .le(endDate != null, FinVoucherEntryDO::getBizDate, endDate)
                .orderByAsc(FinVoucherEntryDO::getBookCode, FinVoucherEntryDO::getId)
                .last("LIMIT 5000");
        if (!StringUtils.hasText(targetBook) && !scope.isAllOrg()) {
            if (scope.getAllowedBookCodes() != null && !scope.getAllowedBookCodes().isEmpty()) {
                qw.in(FinVoucherEntryDO::getBookCode, scope.getAllowedBookCodes());
            } else {
                qw.eq(FinVoucherEntryDO::getBookCode, scope.getBookCode());
            }
        }
        List<FinVoucherEntryDO> rows = finVoucherEntryMapper.selectList(qw);
        StringBuilder sb = new StringBuilder();
        sb.append(CryptoHashUtil.toCsvLine(List.of(
                "账套编码", "机构编码", "凭证号", "业务日期", "凭证类型", "来源单号",
                "会计科目编码", "会计科目名称", "借贷方向", "发生额(元)", "摘要", "过账人")));
        for (FinVoucherEntryDO v : rows) {
            sb.append(CryptoHashUtil.toCsvLine(List.of(
                    v.getBookCode(), v.getOrgCode(), v.getVoucherNo(),
                    v.getBizDate() != null ? v.getBizDate().toString() : "",
                    v.getVoucherType(), v.getSourceBizNo(),
                    v.getSubjectCode(), v.getSubjectName(),
                    "D".equals(v.getDcFlag()) ? "借" : "贷",
                    MoneyUtil.toYuanPlain(v.getAmount()),
                    nonNullStr(v.getSummary()), nonNullStr(v.getPostedBy()))));
        }
        byte[] bytes = CryptoHashUtil.toUtf8BomBytes(sb.toString());
        String fileName = "fin_vouchers_" + (targetBook != null ? targetBook : "ALL") + "_" + LocalDate.now() + ".csv";
        return saveAuditRecord("FIN_VOUCHER_CSV", fileName, "text/csv; charset=UTF-8", "CSV",
                Map.of("bookCode", nonNullStr(targetBook), "voucherType", nonNullStr(voucherType)),
                rows.size(), bytes, scope.isAllOrg() ? "HQ" : scope.getOrgCode(), operator);
    }

    private ExportFileResult saveAuditRecord(String exportType, String fileName, String contentType, String format,
                                             Map<String, Object> params, int rowCount, byte[] bytes,
                                             String orgCode, String operator) {
        String key = serialService.dateKey("EX");
        String exportNo = key + serialService.nextFormatted(key, 8);
        String sha256 = CryptoHashUtil.sha256Hex(bytes);

        ExportRecordDO rec = new ExportRecordDO();
        rec.setExportNo(exportNo);
        rec.setExportType(exportType);
        rec.setFileName(fileName);
        rec.setFormat(format);
        try {
            rec.setParamsJson(jsonMapper.writeValueAsString(params));
        } catch (Exception ex) {
            rec.setParamsJson("{}");
        }
        rec.setRowCount(rowCount);
        rec.setFileSha256(sha256);
        rec.setOrgCode(DataScopeServiceImpl.normalizeOrg(orgCode));
        rec.setOperator(operator);
        rec.setCreateTime(LocalDateTime.now());
        exportCenterManager.saveAuditRecordAtomically(rec);
        return new ExportFileResult(bytes, fileName, contentType, exportNo, sha256, rowCount);
    }

    private List<BankStatementReconcileDO> filterReconcileRowsByScope(List<BankStatementReconcileDO> rows,
                                                                      DataScopeInfo scope) {
        return DashboardScopeFilter.filterReconcileRows(rows, scope, billMapper, bankTransactionMapper, productMapper);
    }

    private static boolean isProductAllowedInScope(DataScopeInfo scope, ProductDO p) {
        boolean orgOrBookRestricted = !scope.isAllOrg() || scope.isBookRestricted();
        if (orgOrBookRestricted
                && (p == null || !DashboardScopeFilter.isOrgAndBookAllowed(scope, p.getOrgCode(), p.getBookCode()))) {
            return false;
        }
        if (scope.isProductTypeRestricted()
                && (p == null || p.getType() == null || !scope.getAllowedProductTypes().contains(p.getType()))) {
            return false;
        }
        return true;
    }

    private static boolean isCustomerAllowedInScope(DataScopeInfo scope, CustomerDO c) {
        if (scope.isSelfOnly() && (c == null || !Objects.equals(scope.getUserId(), c.getOwnerUserId()))) {
            return false;
        }
        if (!scope.isAllOrg() && c != null
                && !Objects.equals(scope.getOrgCode(), DataScopeServiceImpl.normalizeOrg(c.getOrgCode()))) {
            return false;
        }
        return true;
    }

    private static String nonNullStr(String s) {
        return s == null ? "" : s;
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s == null ? "" : s);
    }
}
