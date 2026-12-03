package com.sam.invest.trade.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.AipPlanCreateReqVO;
import com.sam.invest.trade.dal.dataobject.AipExecLogDO;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;
import com.sam.invest.trade.service.AipPlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 基金定投计划管理接口（/aip 菜单权限：trade:aip:query / trade:aip:save）。
 */
@Tag(name = "基金定投计划")
@RestController
@RequestMapping("/trade/aip")
@RequiredArgsConstructor
public class AipPlanController {

    private final AipPlanService aipPlanService;

    @Operation(summary = "定投计划分页")
    @SaCheckPermission("trade:aip:query")
    @GetMapping("/page")
    public CommonResult<PageResult<AipPlanDO>> getPlanPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(aipPlanService.getPlanPage(customerId, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "定投计划详情")
    @SaCheckPermission("trade:aip:query")
    @GetMapping("/detail")
    public CommonResult<AipPlanDO> getPlanDetail(@RequestParam("id") Long id) {
        return CommonResult.success(aipPlanService.getValidPlan(id));
    }

    @Operation(summary = "新建定投计划")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "新建定投计划")
    @PostMapping("/create")
    public CommonResult<AipPlanDO> createPlan(@Valid @RequestBody AipPlanCreateReqVO reqVO) {
        return CommonResult.success(aipPlanService.createPlan(reqVO));
    }

    @Operation(summary = "暂停定投计划")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "暂停定投计划")
    @PutMapping("/pause")
    public CommonResult<Void> pausePlan(@RequestParam("id") Long id) {
        aipPlanService.pausePlan(id);
        return CommonResult.success();
    }

    @Operation(summary = "恢复定投计划")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "恢复定投计划")
    @PutMapping("/resume")
    public CommonResult<Void> resumePlan(@RequestParam("id") Long id) {
        aipPlanService.resumePlan(id);
        return CommonResult.success();
    }

    @Operation(summary = "终止定投计划")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "终止定投计划")
    @PutMapping("/terminate")
    public CommonResult<Void> terminatePlan(@RequestParam("id") Long id) {
        aipPlanService.terminatePlan(id);
        return CommonResult.success();
    }

    @Operation(summary = "立即执行一期定投扣款")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "立即执行一期定投")
    @PostMapping("/execute-once")
    public CommonResult<AipExecLogDO> executeOnce(@RequestParam("id") Long id) {
        return CommonResult.success(aipPlanService.executeOnce(id));
    }

    @Operation(summary = "执行所有到期定投计划")
    @SaCheckPermission("trade:aip:save")
    @OperLog(module = "定投计划", operation = "批量执行到期定投")
    @PostMapping("/run-due")
    public CommonResult<Map<String, Integer>> runDuePlans() {
        return CommonResult.success(aipPlanService.runDuePlans());
    }

    @Operation(summary = "定投扣款执行日志分页")
    @SaCheckPermission("trade:aip:query")
    @GetMapping("/logs")
    public CommonResult<PageResult<AipExecLogDO>> getExecLogPage(
            @RequestParam(value = "planId", required = false) Long planId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(aipPlanService.getExecLogPage(planId, pageNo, pageSize));
    }
}
