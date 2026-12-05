package com.sam.invest.trade.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.trade.controller.vo.OrderCancelReqVO;
import com.sam.invest.trade.controller.vo.OrderCreateReqVO;
import com.sam.invest.trade.controller.vo.OrderPageReqVO;
import com.sam.invest.trade.controller.vo.OrderPreviewRespVO;
import com.sam.invest.trade.controller.vo.OrderRespVO;
import com.sam.invest.trade.service.TradeOrderService;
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

@Tag(name = "交易管理")
@RestController
@RequestMapping("/trade/order")
@RequiredArgsConstructor
public class TradeOrderController {

    private final TradeOrderService orderService;

    @Operation(summary = "订单分页")
    @SaCheckPermission("trade:query")
    @GetMapping("/page")
    public CommonResult<PageResult<OrderRespVO>> getOrderPage(@Valid OrderPageReqVO pageReqVO) {
        return CommonResult.success(orderService.getOrderPage(pageReqVO));
    }

    @Operation(summary = "订单详情（含状态时间线）")
    @SaCheckPermission("trade:query")
    @GetMapping("/detail")
    public CommonResult<OrderRespVO> getOrderDetail(@RequestParam("id") Long id) {
        return CommonResult.success(orderService.getOrderDetail(id));
    }

    @Operation(summary = "下单前风控预检与费用试算")
    @SaCheckPermission("trade:save")
    @PostMapping("/preview")
    public CommonResult<OrderPreviewRespVO> previewOrder(@Valid @RequestBody OrderCreateReqVO reqVO) {
        return CommonResult.success(orderService.previewOrder(reqVO));
    }

    @Operation(summary = "新建交易（申购/赎回）")
    @SaCheckPermission("trade:save")
    @OperLog(module = "交易管理", operation = "新建交易")
    @PostMapping("/create")
    public CommonResult<OrderRespVO> createOrder(@Valid @RequestBody OrderCreateReqVO reqVO) {
        return CommonResult.success(orderService.createOrder(reqVO));
    }

    @Operation(summary = "撤单")
    @SaCheckPermission("trade:cancel")
    @OperLog(module = "交易管理", operation = "交易撤单")
    @PutMapping("/cancel")
    public CommonResult<Void> cancelOrder(@Valid @RequestBody OrderCancelReqVO reqVO) {
        orderService.cancelOrder(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "适当性越级冷静期回访确认（通过=2放行确认，拒绝=false无损撤销并退还资金）")
    @SaCheckPermission("trade:save")
    @OperLog(module = "交易管理", operation = "冷静期回访确认")
    @PutMapping("/callback-confirm")
    public CommonResult<OrderRespVO> confirmCallback(
            @RequestParam("id") Long id,
            @RequestParam(value = "pass", defaultValue = "true") boolean pass,
            @RequestParam(value = "remark", required = false) String remark) {
        return CommonResult.success(orderService.confirmCallback(id, pass, remark));
    }
}
