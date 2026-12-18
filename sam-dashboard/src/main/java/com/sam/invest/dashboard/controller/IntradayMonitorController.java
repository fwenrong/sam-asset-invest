package com.sam.invest.dashboard.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.service.FundAnomalyService;
import com.sam.invest.dashboard.service.IntradayMonitorService;
import com.sam.invest.system.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@Tag(name = "盘中异常监控台")
@RestController
@RequestMapping("/monitor")
@RequiredArgsConstructor
public class IntradayMonitorController {

    private final IntradayMonitorService intradayMonitorService;
    private final FundAnomalyService fundAnomalyService;

    @Operation(summary = "盘中实时异常总览（卡单/退票/对账差异/待复核/缺失净值/风控拦截）")
    @SaCheckPermission("monitor:intraday:view")
    @GetMapping("/intraday")
    public CommonResult<Map<String, Object>> intraday() {
        return CommonResult.success(intradayMonitorService.getIntradayOverview());
    }

    @Operation(summary = "立即执行一次全量盘中异常规则扫描并触发告警")
    @SaCheckPermission("monitor:alert:manage")
    @PostMapping("/scan")
    public CommonResult<Map<String, Object>> scan() {
        return CommonResult.success(intradayMonitorService.scanAndTriggerAlerts());
    }

    @Operation(summary = "分页查询资金账户细粒度异常监控台账（快进快出/拆单规避/睡眠户激活/认证失败）")
    @SaCheckPermission("monitor:intraday:view")
    @GetMapping("/fund-anomalies/page")
    public CommonResult<PageResult<FundAccountAnomalyDO>> fundAnomalies(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "anomalyType", required = false) String anomalyType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "pageNo", defaultValue = "1") @Min(1) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") @Min(1) @Max(200) int pageSize) {
        return CommonResult.success(fundAnomalyService.getAnomalyPage(
                bookCode, anomalyType, status, severity, pageNo, pageSize));
    }

    @Operation(summary = "触发指定账套或全量资金账户异常行为扫描")
    @SaCheckPermission("monitor:alert:manage")
    @OperLog(module = "异常监控", operation = "扫描资金账户异常")
    @PostMapping("/fund-anomalies/scan")
    public CommonResult<Map<String, Object>> scanFundAnomalies(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "bizDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate bizDate) {
        return CommonResult.success(fundAnomalyService.scanFundAccountAnomalies(bookCode, bizDate));
    }

    @Operation(summary = "核查处置资金账户异常（可选一键升级为 AML 可疑交易报送）")
    @SaCheckPermission("monitor:alert:manage")
    @OperLog(module = "异常监控", operation = "处置资金账户异常")
    @PostMapping("/fund-anomalies/{id}/handle")
    public CommonResult<FundAccountAnomalyDO> handleFundAnomaly(
            @PathVariable("id") Long id,
            @RequestBody(required = false) Map<String, Object> body) {
        String targetStatus = body != null && body.get("targetStatus") != null
                ? String.valueOf(body.get("targetStatus")) : "INVESTIGATING";
        String handleRemark = body != null && body.get("handleRemark") != null
                ? String.valueOf(body.get("handleRemark")) : "";
        boolean escalateToAml = body != null && Boolean.TRUE.equals(body.get("escalateToAml"));
        return CommonResult.success(fundAnomalyService.handleAnomaly(
                id, targetStatus, handleRemark, escalateToAml, SecurityUtils.getUsernameOrSystem()));
    }
}
