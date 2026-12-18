package com.sam.invest.dashboard.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.service.AmlReportService;
import com.sam.invest.dashboard.service.ExportCenterService;
import com.sam.invest.system.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

@Tag(name = "反洗钱大额与可疑交易监管报送")
@RestController
@RequestMapping("/aml")
@RequiredArgsConstructor
public class AmlReportController {

    private final AmlReportService amlReportService;
    private final ExportCenterService exportCenterService;

    @Operation(summary = "分页查询反洗钱大额(LVTR)/可疑(STR)报送台账（按账套隔离）")
    @SaCheckPermission("compliance:aml:query")
    @GetMapping("/reports")
    public CommonResult<PageResult<AmlReportRecordDO>> page(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "reportType", required = false) String reportType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(value = "pageNo", defaultValue = "1") @Min(1) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") @Min(1) @Max(200) int pageSize) {
        return CommonResult.success(amlReportService.getReportPage(
                bookCode, reportType, status, beginDate, endDate, pageNo, pageSize));
    }

    @Operation(summary = "查看单条反洗钱监管报送详情及 XML 报文")
    @SaCheckPermission("compliance:aml:query")
    @GetMapping("/reports/{id}")
    public CommonResult<AmlReportRecordDO> detail(@PathVariable("id") Long id) {
        return CommonResult.success(amlReportService.getValidReport(id));
    }

    @Operation(summary = "执行日度反洗钱大额及可疑交易自动筛查并生成报送草稿")
    @SaCheckPermission("compliance:aml:manage")
    @OperLog(module = "合规报送", operation = "反洗钱筛查")
    @PostMapping("/screen")
    public CommonResult<Map<String, Object>> screen(
            @RequestParam(value = "reportDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate reportDate,
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "personThresholdFen", required = false) Long personThresholdFen,
            @RequestParam(value = "instThresholdFen", required = false) Long instThresholdFen) {
        return CommonResult.success(amlReportService.screenDailyAml(
                reportDate, bookCode, personThresholdFen, instThresholdFen, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "登记人行监管报送回执号，确认 SUBMITTED 状态")
    @SaCheckPermission("compliance:aml:manage")
    @OperLog(module = "合规报送", operation = "登记AML报送回执")
    @PostMapping("/reports/{id}/submit")
    public CommonResult<AmlReportRecordDO> submit(
            @PathVariable("id") Long id,
            @RequestBody Map<String, Object> body) {
        String receiptNo = body != null && body.get("receiptNo") != null
                ? String.valueOf(body.get("receiptNo")) : "";
        return CommonResult.success(amlReportService.markSubmitted(
                id, receiptNo, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "导出单条反洗钱人行标准 XML 报送报文并写入导出审计台账")
    @SaCheckPermission("compliance:aml:manage")
    @OperLog(module = "合规报送", operation = "导出AML标准XML报文")
    @GetMapping("/reports/{id}/export-xml")
    public ResponseEntity<byte[]> exportSingleXml(@PathVariable("id") Long id) {
        ExportCenterService.ExportFileResult res = exportCenterService.exportAmlXml(
                id, null, null, null, SecurityUtils.getUsernameOrSystem());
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
