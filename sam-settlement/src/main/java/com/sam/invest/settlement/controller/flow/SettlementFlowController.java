package com.sam.invest.settlement.controller.flow;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.flow.vo.FlowCreateReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowMatchReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowPageReqVO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.service.BankTransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 银行流水：清算页「银行流水」页签。登记/人工匹配需 settle:flow（流水登记与匹配），
 * 查询复用 settle:query。
 */
@Tag(name = "银行流水")
@RestController
@RequestMapping("/settlement/flow")
@RequiredArgsConstructor
public class SettlementFlowController {

    private final BankTransactionService flowService;

    @Operation(summary = "流水分页")
    @SaCheckPermission("settle:query")
    @GetMapping("/page")
    public CommonResult<PageResult<BankTransactionDO>> getFlowPage(@Valid FlowPageReqVO pageReqVO) {
        return CommonResult.success(flowService.getFlowPage(pageReqVO));
    }

    @Operation(summary = "登记银行流水（出金流水自动尝试匹配返款单）")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "登记银行流水")
    @PostMapping("/create")
    public CommonResult<Long> createFlow(@Valid @RequestBody FlowCreateReqVO reqVO) {
        return CommonResult.success(flowService.recordManual(reqVO));
    }

    @Operation(summary = "人工匹配：出金流水绑定返款单并确认到账")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "人工匹配流水")
    @PostMapping("/match")
    public CommonResult<Void> matchFlow(@Valid @RequestBody FlowMatchReqVO reqVO) {
        flowService.manualMatch(reqVO.getTxnId(), reqVO.getBillId());
        return CommonResult.success();
    }
}
