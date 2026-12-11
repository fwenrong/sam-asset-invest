package com.sam.invest.holding.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.holding.controller.vo.HoldingPageReqVO;
import com.sam.invest.holding.controller.vo.HoldingRespVO;
import com.sam.invest.holding.service.HoldingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "持仓查询")
@RestController
@RequestMapping("/holding")
@RequiredArgsConstructor
public class HoldingController {

    private final HoldingService holdingService;

    @Operation(summary = "持仓分页（支持客户/代码/产品名称及总份额、浮动盈亏、盈亏比例区间筛选）")
    @SaCheckPermission("holding:query")
    @GetMapping("/page")
    public CommonResult<PageResult<HoldingRespVO>> getHoldingPage(HoldingPageReqVO reqVO) {
        return CommonResult.success(holdingService.getHoldingPage(reqVO));
    }

    @Operation(summary = "客户全部持仓（详情抽屉用）")
    @SaCheckPermission("holding:query")
    @GetMapping("/list-by-customer")
    public CommonResult<List<HoldingRespVO>> getHoldingsByCustomer(@RequestParam("customerId") Long customerId) {
        return CommonResult.success(holdingService.getHoldingsByCustomer(customerId));
    }

    @Operation(summary = "生成或刷新每日日终持仓快照（按快照日幂等落表）")
    @SaCheckPermission("ta:confirm")
    @com.sam.invest.common.operlog.OperLog(module = "持仓查询", operation = "生成每日持仓快照")
    @org.springframework.web.bind.annotation.PostMapping("/snapshot/generate")
    public CommonResult<java.util.Map<String, Object>> generateSnapshots(
            @RequestParam(value = "snapshotDate", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate snapshotDate) {
        return CommonResult.success(holdingService.generateDailySnapshots(
                snapshotDate, com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "每日持仓快照分页")
    @SaCheckPermission("holding:query")
    @GetMapping("/snapshot/page")
    public CommonResult<PageResult<com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO>> getSnapshotPage(
            @RequestParam(value = "snapshotDate", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate snapshotDate,
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(holdingService.getSnapshotPage(
                snapshotDate, customerId, productId, keyword, pageNo, pageSize));
    }

    @Operation(summary = "指定快照日持仓规模汇总")
    @SaCheckPermission("holding:query")
    @GetMapping("/snapshot/summary")
    public CommonResult<java.util.Map<String, Object>> getSnapshotSummary(
            @RequestParam(value = "snapshotDate", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate snapshotDate) {
        return CommonResult.success(holdingService.getSnapshotSummary(snapshotDate));
    }
}
