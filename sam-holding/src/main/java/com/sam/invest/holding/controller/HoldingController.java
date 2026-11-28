package com.sam.invest.holding.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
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

    @Operation(summary = "持仓分页（市值/浮盈红涨绿跌）")
    @SaCheckPermission("holding:query")
    @GetMapping("/page")
    public CommonResult<PageResult<HoldingRespVO>> getHoldingPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "productId", required = false) Long productId,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(holdingService.getHoldingPage(customerId, productId, pageNo, pageSize));
    }

    @Operation(summary = "客户全部持仓（详情抽屉用）")
    @SaCheckPermission("holding:query")
    @GetMapping("/list-by-customer")
    public CommonResult<List<HoldingRespVO>> getHoldingsByCustomer(@RequestParam("customerId") Long customerId) {
        return CommonResult.success(holdingService.getHoldingsByCustomer(customerId));
    }
}
