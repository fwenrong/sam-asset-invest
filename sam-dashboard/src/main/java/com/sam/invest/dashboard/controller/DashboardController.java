package com.sam.invest.dashboard.controller;

import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.dashboard.service.DashboardService;
import com.sam.invest.dashboard.vo.DashboardSummaryRespVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "工作台")
@RestController
@RequestMapping("/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @Operation(summary = "工作台汇总（KPI + 待办）")
    @GetMapping("/summary")
    public CommonResult<DashboardSummaryRespVO> getSummary() {
        return CommonResult.success(dashboardService.getSummary());
    }

    @Operation(summary = "产品净值走势")
    @GetMapping("/nav-trend")
    public CommonResult<List<Map<String, Object>>> getNavTrend() {
        return CommonResult.success(dashboardService.getNavTrend());
    }

    @Operation(summary = "近 7 日申赎对比")
    @GetMapping("/purchase-redeem")
    public CommonResult<List<Map<String, Object>>> getPurchaseRedeem() {
        return CommonResult.success(dashboardService.getPurchaseRedeem7d());
    }

    @Operation(summary = "产品规模分布")
    @GetMapping("/product-distribution")
    public CommonResult<List<Map<String, Object>>> getProductDistribution() {
        return CommonResult.success(dashboardService.getProductDistribution());
    }

    @Operation(summary = "实时动态（最近订单与清算事件）")
    @GetMapping("/recent-events")
    public CommonResult<List<Map<String, Object>>> getRecentEvents() {
        return CommonResult.success(dashboardService.getRecentEvents());
    }
}
