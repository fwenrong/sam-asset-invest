package com.sam.invest.settlement.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.SettlementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "资金清算")
@RestController
@RequestMapping("/settlement")
@RequiredArgsConstructor
public class SettlementController {

    private final SettlementService settlementService;

    @Operation(summary = "单据分页（bizType 0 缴款 / 1 返款）")
    @SaCheckPermission("settle:query")
    @GetMapping("/bill/page")
    public CommonResult<PageResult<SettlementBillDO>> getBillPage(
            @RequestParam(value = "bizType", required = false) @Min(0) @Max(1) Integer bizType,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") @Min(1) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") @Min(1) @Max(200) int pageSize) {
        return CommonResult.success(settlementService.getBillPage(bizType, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "清算汇总 KPI")
    @SaCheckPermission("settle:query")
    @GetMapping("/summary")
    public CommonResult<Map<String, Object>> getSummary() {
        return CommonResult.success(settlementService.getSummary());
    }

    @Operation(summary = "为待缴款申购订单补齐缴款单（幂等）")
    @SaCheckPermission("settle:query")
    @PostMapping("/ensure-bills")
    public CommonResult<Integer> ensureBills() {
        return CommonResult.success(settlementService.ensurePurchaseBills());
    }

    @Operation(summary = "缴款到账确认（联动申购订单 → 已缴款）")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "缴款到账确认")
    @PostMapping("/purchase/confirm-arrival")
    public CommonResult<Void> confirmArrival(@RequestParam("billId") Long billId) {
        settlementService.confirmArrival(billId);
        return CommonResult.success();
    }

    @Operation(summary = "返款执行划款（支持可选网关通道参数）")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "返款执行划款")
    @PostMapping("/redeem/transfer")
    public CommonResult<Void> executeTransfer(
            @RequestParam("billId") Long billId,
            @RequestParam(value = "channelCode", required = false) String channelCode) {
        settlementService.executeTransfer(billId, channelCode);
        return CommonResult.success();
    }

    @Operation(summary = "返款到账确认（联动赎回订单 → 已完成）")
    @SaCheckPermission("settle:confirm")
    @OperLog(module = "资金清算", operation = "返款到账确认")
    @PostMapping("/redeem/confirm-arrival")
    public CommonResult<Void> confirmPayoutArrival(@RequestParam("billId") Long billId) {
        settlementService.confirmPayoutArrival(billId);
        return CommonResult.success();
    }
}
