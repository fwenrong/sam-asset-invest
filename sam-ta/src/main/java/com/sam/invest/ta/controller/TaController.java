package com.sam.invest.ta.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageParam;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.service.TaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "份额确认登记（TA）")
@RestController
@RequestMapping("/ta")
@RequiredArgsConstructor
public class TaController {

    private final TaService taService;

    @Operation(summary = "T+1 批量确认登记")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "批量确认登记")
    @PostMapping("/batch-confirm")
    public CommonResult<Map<String, Integer>> batchConfirm() {
        return CommonResult.success(taService.batchConfirm(
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "单笔份额确认")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "单笔份额确认")
    @PostMapping("/confirm")
    public CommonResult<TaConfirmDO> confirmOrder(@RequestParam("orderId") Long orderId) {
        return CommonResult.success(taService.confirmOrder(orderId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "申购份额登记")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "申购份额登记")
    @PostMapping("/register")
    public CommonResult<TaConfirmDO> registerPurchase(@RequestParam("orderId") Long orderId) {
        return CommonResult.success(taService.registerPurchase(orderId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "基金转换份额确认")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "基金转换确认")
    @PostMapping("/switch/confirm")
    public CommonResult<TaConfirmDO> confirmSwitch(@RequestParam("switchId") Long switchId) {
        return CommonResult.success(taService.confirmSwitch(switchId,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "日终核对（台账重算 vs 持仓表）")
    @SaCheckPermission("ta:confirm")
    @OperLog(module = "份额登记", operation = "日终核对")
    @PostMapping("/daily-check")
    public CommonResult<List<Map<String, Object>>> dailyCheck() {
        return CommonResult.success(taService.dailyCheck());
    }

    @Operation(summary = "确认记录分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/confirm/page")
    public CommonResult<PageResult<TaConfirmDO>> getConfirmPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(taService.getConfirmPage(customerId, productId, pageNo, pageSize));
    }

    @Operation(summary = "份额台账分页")
    @SaCheckPermission("ta:query")
    @GetMapping("/ledger/page")
    public CommonResult<PageResult<ShareLedgerEntryDO>> getLedgerPage(PageParam pageParam,
            @RequestParam(value = "bizType", required = false) Integer bizType) {
        return CommonResult.success(taService.getLedgerPage(pageParam, bizType));
    }

    @Operation(summary = "今日汇总")
    @SaCheckPermission("ta:query")
    @GetMapping("/today-summary")
    public CommonResult<Map<String, Object>> getTodaySummary() {
        return CommonResult.success(taService.getTodaySummary());
    }
}
