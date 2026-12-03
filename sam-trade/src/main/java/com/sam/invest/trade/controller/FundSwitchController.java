package com.sam.invest.trade.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.SwitchCreateReqVO;
import com.sam.invest.trade.controller.vo.SwitchPreviewRespVO;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.service.FundSwitchService;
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

/**
 * 基金转换接口（与普通交易共享 trade:query / trade:save / trade:cancel 权限）。
 */
@Tag(name = "基金转换")
@RestController
@RequestMapping("/trade/switch")
@RequiredArgsConstructor
public class FundSwitchController {

    private final FundSwitchService fundSwitchService;

    @Operation(summary = "基金转换订单分页")
    @SaCheckPermission("trade:query")
    @GetMapping("/page")
    public CommonResult<PageResult<FundSwitchOrderDO>> getSwitchPage(
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(fundSwitchService.getSwitchPage(customerId, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "基金转换详情")
    @SaCheckPermission("trade:query")
    @GetMapping("/detail")
    public CommonResult<FundSwitchOrderDO> getSwitchDetail(@RequestParam("id") Long id) {
        return CommonResult.success(fundSwitchService.getValidSwitch(id));
    }

    @Operation(summary = "基金转换预检与费率试算")
    @SaCheckPermission("trade:save")
    @PostMapping("/preview")
    public CommonResult<SwitchPreviewRespVO> previewSwitch(@Valid @RequestBody SwitchCreateReqVO reqVO) {
        return CommonResult.success(fundSwitchService.previewSwitch(reqVO));
    }

    @Operation(summary = "发起基金转换")
    @SaCheckPermission("trade:save")
    @OperLog(module = "交易管理", operation = "基金转换下单")
    @PostMapping("/create")
    public CommonResult<FundSwitchOrderDO> createSwitch(@Valid @RequestBody SwitchCreateReqVO reqVO) {
        return CommonResult.success(fundSwitchService.createSwitch(reqVO));
    }

    @Operation(summary = "基金转换撤单")
    @SaCheckPermission("trade:cancel")
    @OperLog(module = "交易管理", operation = "基金转换撤单")
    @PutMapping("/cancel")
    public CommonResult<Void> cancelSwitch(@RequestParam("id") Long id,
                                           @RequestParam(value = "reason", required = false) String reason) {
        fundSwitchService.cancelSwitch(id, reason);
        return CommonResult.success();
    }
}
