package com.sam.invest.dashboard.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.dashboard.service.IntradayMonitorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "盘中异常监控台")
@RestController
@RequestMapping("/monitor")
@RequiredArgsConstructor
public class IntradayMonitorController {

    private final IntradayMonitorService intradayMonitorService;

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
}
