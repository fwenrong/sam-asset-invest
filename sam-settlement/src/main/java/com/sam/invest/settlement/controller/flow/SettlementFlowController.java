package com.sam.invest.settlement.controller.flow;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileResolveReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowCreateReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowMatchReqVO;
import com.sam.invest.settlement.controller.flow.vo.FlowPageReqVO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.BankTransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 银行流水：清算页「银行流水」页签。登记/人工匹配需 settle:flow（流水登记与匹配），
 * 查询复用 settle:query。
 */
@Tag(name = "银行流水")
@RestController
@RequestMapping("/settlement")
@RequiredArgsConstructor
public class SettlementFlowController {

    private final BankTransactionService flowService;
    private final BankReconcileService reconcileService;

    @Operation(summary = "流水分页")
    @SaCheckPermission("settle:query")
    @GetMapping("/flow/page")
    public CommonResult<PageResult<BankTransactionDO>> getFlowPage(@Valid FlowPageReqVO pageReqVO) {
        return CommonResult.success(flowService.getFlowPage(pageReqVO));
    }

    @Operation(summary = "登记银行流水（出金流水自动尝试匹配返款单）")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "登记银行流水")
    @PostMapping("/flow/create")
    public CommonResult<Long> createFlow(@Valid @RequestBody FlowCreateReqVO reqVO) {
        return CommonResult.success(flowService.recordManual(reqVO));
    }

    @Operation(summary = "人工匹配：出金流水绑定返款单并确认到账")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "人工匹配流水")
    @PostMapping("/flow/match")
    public CommonResult<Void> matchFlow(@Valid @RequestBody FlowMatchReqVO reqVO) {
        flowService.manualMatch(reqVO.getTxnId(), reqVO.getBillId());
        return CommonResult.success();
    }

    @Operation(summary = "导入三方银行对账单并自动勾兑（CSV/明细）")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "导入银行对账单")
    @PostMapping("/reconcile/import")
    public CommonResult<Map<String, Object>> importReconcile(@RequestBody BankReconcileImportReqVO reqVO) {
        return CommonResult.success(reconcileService.importAndReconcile(reqVO,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "重跑日终银行对账勾兑")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "重跑银行对账")
    @PostMapping("/reconcile/run")
    public CommonResult<Map<String, Object>> runReconcile(
            @RequestParam(value = "statementDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate statementDate) {
        return CommonResult.success(reconcileService.runAutoReconcile(statementDate,
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "三方对账勾兑结果分页")
    @SaCheckPermission("settle:query")
    @GetMapping("/reconcile/page")
    public CommonResult<PageResult<BankStatementReconcileDO>> getReconcilePage(
            @RequestParam(value = "statementDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate statementDate,
            @RequestParam(value = "matchStatus", required = false) String matchStatus,
            @RequestParam(value = "resolved", required = false) Integer resolved,
            @RequestParam(value = "batchNo", required = false) String batchNo,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(reconcileService.getReconcilePage(
                statementDate, matchStatus, resolved, batchNo, pageNo, pageSize));
    }

    @Operation(summary = "人工核销/平账处理银行对账差异")
    @SaCheckPermission("settle:flow")
    @OperLog(module = "资金清算", operation = "对账差异核销")
    @PostMapping("/reconcile/resolve")
    public CommonResult<BankStatementReconcileDO> resolveReconcile(@Valid @RequestBody BankReconcileResolveReqVO reqVO) {
        return CommonResult.success(reconcileService.resolve(
                reqVO.getId(), reqVO.getBillId(), reqVO.getRemark(),
                com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem()));
    }
}
