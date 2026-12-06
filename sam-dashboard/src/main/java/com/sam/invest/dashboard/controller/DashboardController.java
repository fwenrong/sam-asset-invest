package com.sam.invest.dashboard.controller;

import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.dashboard.service.DashboardService;
import com.sam.invest.dashboard.vo.DashboardSummaryRespVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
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

    @Operation(summary = "产品净值走势（默认净值最高 Top 10，支持全部/指定产品及自定义时间区间）")
    @GetMapping("/nav-trend")
    public CommonResult<Map<String, Object>> getNavTrend(
            @RequestParam(value = "mode", required = false, defaultValue = "top10") String mode,
            @RequestParam(value = "productIds", required = false) List<Long> productIds,
            @RequestParam(value = "startDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(value = "limit", required = false, defaultValue = "10") Integer limit) {
        return CommonResult.success(dashboardService.getNavTrend(mode, productIds, startDate, endDate, limit));
    }

    @Operation(summary = "工作台净值查询可选产品列表（按最新单位净值降序）")
    @GetMapping("/nav-products")
    public CommonResult<List<Map<String, Object>>> getNavProducts() {
        return CommonResult.success(dashboardService.getNavProducts());
    }

    @Operation(summary = "近 7 日申赎对比")
    @GetMapping("/purchase-redeem")
    public CommonResult<List<Map<String, Object>>> getPurchaseRedeem() {
        return CommonResult.success(dashboardService.getPurchaseRedeem7d());
    }

    @Operation(summary = "产品规模分布（按产品类型：混合型/货币型/债券型/指数型/股票型/QDII）")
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
