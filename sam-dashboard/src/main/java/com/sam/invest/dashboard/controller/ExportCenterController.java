package com.sam.invest.dashboard.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dashboard.dal.dataobject.ExportRecordDO;
import com.sam.invest.dashboard.service.ExportCenterService;
import com.sam.invest.system.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@Tag(name = "对账单与凭证导出中心")
@RestController
@RequestMapping("/export")
@RequiredArgsConstructor
public class ExportCenterController {

    private final ExportCenterService exportCenterService;

    @Operation(summary = "分页查询对账单与凭证导出审计历史")
    @SaCheckPermission("export:center:query")
    @GetMapping("/history")
    public CommonResult<PageResult<ExportRecordDO>> history(
            @RequestParam(value = "exportType", required = false) String exportType,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(exportCenterService.getHistory(exportType, pageNo, pageSize));
    }

    @Operation(summary = "导出银行三方对账单勾兑明细（CSV + SHA256 审计留痕）")
    @SaCheckPermission("export:center:run")
    @OperLog(module = "导出中心", operation = "导出银行对账单")
    @GetMapping("/reconcile-statement")
    public ResponseEntity<byte[]> exportReconcileStatement(
            @RequestParam(value = "statementDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate statementDate,
            @RequestParam(value = "matchStatus", required = false) String matchStatus,
            @RequestParam(value = "resolved", required = false) Integer resolved) {
        return buildDownload(exportCenterService.exportReconcileStatement(
                statementDate, matchStatus, resolved, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出交易订单台账（CSV + SHA256 审计留痕）")
    @SaCheckPermission("export:center:run")
    @OperLog(module = "导出中心", operation = "导出交易台账")
    @GetMapping("/trade-orders")
    public ResponseEntity<byte[]> exportTradeOrders(
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "bizType", required = false) Integer bizType) {
        return buildDownload(exportCenterService.exportTradeOrderLedger(
                beginDate, endDate, status, bizType, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出单笔交易电子交割凭证（可打印 HTML + 风控快照）")
    @SaCheckPermission("export:center:run")
    @OperLog(module = "导出中心", operation = "导出交易电子交割凭证")
    @GetMapping("/trade-voucher/{orderId}")
    public ResponseEntity<byte[]> exportTradeVoucher(@PathVariable("orderId") Long orderId) {
        return buildDownload(exportCenterService.exportTradeVoucher(orderId, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出客户持仓对账单（实时持仓或指定日终快照 CSV）")
    @SaCheckPermission("export:center:run")
    @OperLog(module = "导出中心", operation = "导出持仓对账单")
    @GetMapping("/holding-statement")
    public ResponseEntity<byte[]> exportHoldingStatement(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "snapshotDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate snapshotDate) {
        return buildDownload(exportCenterService.exportHoldingStatement(
                customerId, snapshotDate, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出不可篡改交易风控证据台账（CSV）")
    @SaCheckPermission("export:center:run")
    @OperLog(module = "导出中心", operation = "导出风控证据台账")
    @GetMapping("/risk-evidence")
    public ResponseEntity<byte[]> exportRiskEvidence(
            @RequestParam(value = "decision", required = false) String decision,
            @RequestParam(value = "blacklistHit", required = false) Integer blacklistHit) {
        return buildDownload(exportCenterService.exportRiskEvidenceLedger(
                decision, blacklistHit, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出反洗钱人行标准报送 XML 报文（单条或按日/账套批量打包 + SHA256 审计留痕）")
    @SaCheckPermission("compliance:aml:manage")
    @OperLog(module = "导出中心", operation = "导出AML人行XML报文")
    @GetMapping("/aml-xml")
    public ResponseEntity<byte[]> exportAmlXml(
            @RequestParam(value = "reportId", required = false) Long reportId,
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "reportDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate,
            @RequestParam(value = "reportType", required = false) String reportType) {
        return buildDownload(exportCenterService.exportAmlXml(
                reportId, bookCode, reportDate, reportType, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出反洗钱监管报送台账明细（CSV + SHA256 审计留痕）")
    @SaCheckPermission("compliance:aml:query")
    @OperLog(module = "导出中心", operation = "导出AML报送台账")
    @GetMapping("/aml-ledger")
    public ResponseEntity<byte[]> exportAmlLedger(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "reportType", required = false) String reportType,
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return buildDownload(exportCenterService.exportAmlLedger(
                bookCode, reportType, beginDate, endDate, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出多法人账套复式记账凭证分录（CSV + 按账套严格隔离）")
    @SaCheckPermission("system:book:query")
    @OperLog(module = "导出中心", operation = "导出财务账套凭证")
    @GetMapping("/fin-vouchers")
    public ResponseEntity<byte[]> exportFinVouchers(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "voucherType", required = false) String voucherType,
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return buildDownload(exportCenterService.exportFinVouchers(
                bookCode, voucherType, beginDate, endDate, SecurityUtils.getUsernameOrSystem()));
    }

    private ResponseEntity<byte[]> buildDownload(ExportCenterService.ExportFileResult res) {
        String encoded = URLEncoder.encode(res.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, res.contentType())
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .header("X-Sam-Export-No", res.exportNo())
                .header("X-Sam-Sha256", res.sha256())
                .header("X-Sam-Row-Count", String.valueOf(res.rowCount()))
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        "Content-Disposition, X-Sam-Export-No, X-Sam-Sha256, X-Sam-Row-Count")
                .body(res.bytes());
    }
}
