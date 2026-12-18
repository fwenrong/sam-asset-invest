package com.sam.invest.settlement.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.service.FinVoucherService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@Tag(name = "多账套财务凭证与总账")
@RestController
@RequestMapping("/settlement/ledger")
@RequiredArgsConstructor
public class FinVoucherController {

    private final FinVoucherService finVoucherService;

    @Operation(summary = "分账套分页查询复式记账财务凭证分录")
    @SaCheckPermission("system:book:query")
    @GetMapping("/vouchers")
    public CommonResult<PageResult<FinVoucherEntryDO>> vouchers(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "voucherType", required = false) String voucherType,
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") @Min(1) int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "20") @Min(1) @Max(200) int pageSize) {
        return CommonResult.success(finVoucherService.getVoucherPage(
                bookCode, voucherType, beginDate, endDate, keyword, pageNo, pageSize));
    }

    @Operation(summary = "按独立账套计算科目试算平衡表（借贷平衡与跨账套严格隔离）")
    @SaCheckPermission("system:book:query")
    @GetMapping("/trial-balance")
    public CommonResult<Map<String, Object>> trialBalance(
            @RequestParam(value = "bookCode", required = false) String bookCode,
            @RequestParam(value = "beginDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
            @RequestParam(value = "endDate", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return CommonResult.success(finVoucherService.getTrialBalance(bookCode, beginDate, endDate));
    }
}
