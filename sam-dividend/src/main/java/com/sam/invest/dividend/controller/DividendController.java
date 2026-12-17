package com.sam.invest.dividend.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.dividend.controller.vo.DividendMethodChangeReqVO;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.service.DividendService;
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

import java.util.List;

@Tag(name = "分红管理")
@RestController
@RequestMapping("/dividend")
@RequiredArgsConstructor
public class DividendController {

    private final DividendService dividendService;

    @Operation(summary = "方案分页")
    @SaCheckPermission("dividend:query")
    @GetMapping("/plan/page")
    public CommonResult<PageResult<DividendPlanDO>> getPlanPage(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(dividendService.getPlanPage(status, keyword, productId, pageNo, pageSize));
    }

    @Operation(summary = "方案明细")
    @SaCheckPermission("dividend:query")
    @GetMapping("/detail/list")
    public CommonResult<List<DividendDetailDO>> getDetails(@RequestParam("planId") Long planId) {
        return CommonResult.success(dividendService.getDetails(planId));
    }

    @Operation(summary = "新建方案（预案）")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "新建分红方案")
    @PostMapping("/plan/create")
    public CommonResult<DividendPlanDO> createPlan(@RequestBody DividendPlanDO plan) {
        return CommonResult.success(dividendService.createPlan(plan));
    }

    @Operation(summary = "公告")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "公告分红方案")
    @PostMapping("/plan/announce")
    public CommonResult<Void> announce(@RequestParam("planId") Long planId) {
        dividendService.announce(planId);
        return CommonResult.success();
    }

    @Operation(summary = "生成明细")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "生成分红明细")
    @PostMapping("/plan/generate")
    public CommonResult<Void> generateDetails(@RequestParam("planId") Long planId) {
        dividendService.generateDetails(planId);
        return CommonResult.success();
    }

    @Operation(summary = "发放（现金生成返款单 / 再投份额登记）")
    @SaCheckPermission("dividend:pay")
    @OperLog(module = "分红管理", operation = "发放分红")
    @PostMapping("/plan/pay")
    public CommonResult<Void> pay(@RequestParam("planId") Long planId) {
        dividendService.pay(planId);
        return CommonResult.success();
    }

    @Operation(summary = "除息日（XD）产品净值扣减校核")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "除息日净值扣减校核")
    @PostMapping("/plan/xd-check")
    public CommonResult<java.util.Map<String, Object>> verifyExDividendNav(
            @RequestParam("planId") Long planId,
            @RequestParam(value = "strict", defaultValue = "false") boolean strict) {
        return CommonResult.success(dividendService.verifyExDividendNav(planId, strict));
    }

    @Operation(summary = "客户默认分红方式变更单分页")
    @SaCheckPermission("dividend:query")
    @GetMapping("/method-change/page")
    public CommonResult<PageResult<DividendMethodChangeDO>> getMethodChangePage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(dividendService.getMethodChangePage(customerId, productId, status, pageNo, pageSize));
    }

    @Operation(summary = "提交客户默认分红方式变更单（现金分红 ↔ 红利再投）")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "申请分红方式变更")
    @PostMapping("/method-change/create")
    public CommonResult<DividendMethodChangeDO> submitMethodChange(@Valid @RequestBody DividendMethodChangeReqVO reqVO) {
        return CommonResult.success(dividendService.submitMethodChange(reqVO));
    }

    @Operation(summary = "确认生效分红方式变更单")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "生效分红方式变更")
    @PostMapping("/method-change/apply")
    public CommonResult<Void> applyMethodChange(@RequestParam("id") Long id) {
        dividendService.applyMethodChange(id);
        return CommonResult.success();
    }

    @Operation(summary = "撤销待生效分红方式变更单")
    @SaCheckPermission("dividend:save")
    @OperLog(module = "分红管理", operation = "撤销分红方式变更")
    @PutMapping("/method-change/cancel")
    public CommonResult<Void> cancelMethodChange(@RequestParam("id") Long id) {
        dividendService.cancelMethodChange(id);
        return CommonResult.success();
    }
}
