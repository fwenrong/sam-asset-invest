package com.sam.invest.system.controller.approval;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.approval.vo.ApprovalDecisionReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPageReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalPolicyUpdateReqVO;
import com.sam.invest.system.controller.approval.vo.ApprovalSubmitReqVO;
import com.sam.invest.system.dal.dataobject.ApprovalPolicyDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.service.ApprovalService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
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

@Tag(name = "双人复核工作流与数据权限")
@RestController
@RequestMapping("/system/approval")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalService approvalService;
    private final DataScopeService dataScopeService;

    @Operation(summary = "当前登录人数据权限范围")
    @SaCheckLogin
    @GetMapping("/my-scope")
    public CommonResult<DataScopeInfo> getMyScope() {
        return CommonResult.success(dataScopeService.getCurrentUserScope());
    }

    @Operation(summary = "复核工单分页")
    @SaCheckPermission("system:approval:list")
    @GetMapping("/page")
    public CommonResult<PageResult<ApprovalRequestDO>> getPage(@Valid ApprovalPageReqVO reqVO) {
        return CommonResult.success(approvalService.getPage(reqVO));
    }

    @Operation(summary = "复核工单详情")
    @SaCheckPermission("system:approval:list")
    @GetMapping("/get")
    public CommonResult<ApprovalRequestDO> getDetail(@RequestParam("id") Long id) {
        return CommonResult.success(approvalService.getDetail(id));
    }

    @Operation(summary = "待复核工单计数")
    @SaCheckPermission("system:approval:list")
    @GetMapping("/pending-count")
    public CommonResult<Long> getPendingCount() {
        return CommonResult.success(approvalService.getPendingCount());
    }

    @Operation(summary = "提交复核工单（Maker）")
    @SaCheckPermission("system:approval:submit")
    @OperLog(module = "双人复核", operation = "提交复核工单")
    @PostMapping("/submit")
    public CommonResult<ApprovalRequestDO> submit(@Valid @RequestBody ApprovalSubmitReqVO reqVO) {
        return CommonResult.success(approvalService.submit(reqVO));
    }

    @Operation(summary = "复核通过并执行（Checker != Maker）")
    @SaCheckPermission("system:approval:check")
    @OperLog(module = "双人复核", operation = "复核通过")
    @PostMapping("/approve")
    public CommonResult<ApprovalRequestDO> approve(@Valid @RequestBody ApprovalDecisionReqVO reqVO) {
        return CommonResult.success(approvalService.approve(reqVO));
    }

    @Operation(summary = "复核驳回（Checker != Maker）")
    @SaCheckPermission("system:approval:check")
    @OperLog(module = "双人复核", operation = "复核驳回")
    @PostMapping("/reject")
    public CommonResult<ApprovalRequestDO> reject(@Valid @RequestBody ApprovalDecisionReqVO reqVO) {
        return CommonResult.success(approvalService.reject(reqVO));
    }

    @Operation(summary = "经办人撤回待复核工单")
    @SaCheckPermission("system:approval:submit")
    @OperLog(module = "双人复核", operation = "撤回复核工单")
    @PostMapping("/cancel")
    public CommonResult<ApprovalRequestDO> cancel(@Valid @RequestBody ApprovalDecisionReqVO reqVO) {
        return CommonResult.success(approvalService.cancel(reqVO));
    }

    @Operation(summary = "复核策略列表")
    @SaCheckPermission("system:approval:list")
    @GetMapping("/policy/list")
    public CommonResult<List<ApprovalPolicyDO>> listPolicies() {
        return CommonResult.success(approvalService.listPolicies());
    }

    @Operation(summary = "更新复核策略")
    @SaCheckPermission("system:approval:policy")
    @OperLog(module = "双人复核", operation = "更新复核策略")
    @PutMapping("/policy/update")
    public CommonResult<Void> updatePolicy(@Valid @RequestBody ApprovalPolicyUpdateReqVO reqVO) {
        approvalService.updatePolicy(reqVO);
        return CommonResult.success();
    }
}
