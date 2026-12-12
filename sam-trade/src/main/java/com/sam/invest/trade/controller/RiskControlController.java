package com.sam.invest.trade.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.util.SecurityUtils;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.service.RiskControlService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "可运营风控规则版本、黑名单与交易证据留存")
@RestController
@RequestMapping("/risk-control")
@RequiredArgsConstructor
public class RiskControlController {

    private final RiskControlService riskControlService;

    @Operation(summary = "查询当前生效风控规则版本")
    @SaCheckPermission("trade:risk:query")
    @GetMapping("/rules/active")
    public CommonResult<RiskRuleVersionDO> getActiveRule(
            @RequestParam(value = "ruleCode", required = false, defaultValue = RiskControlService.DEFAULT_RULE_CODE) String ruleCode) {
        return CommonResult.success(riskControlService.getActiveRule(ruleCode));
    }

    @Operation(summary = "查询风控规则全量版本列表")
    @SaCheckPermission("trade:risk:query")
    @GetMapping("/rules/versions")
    public CommonResult<List<RiskRuleVersionDO>> listVersions(
            @RequestParam(value = "ruleCode", required = false) String ruleCode) {
        return CommonResult.success(riskControlService.listRuleVersions(ruleCode));
    }

    @Operation(summary = "新建风控规则草稿版本（支持立即发布）")
    @SaCheckPermission("trade:risk:manage")
    @OperLog(module = "风控中心", operation = "新建风控规则版本")
    @PostMapping("/rules/create")
    public CommonResult<RiskRuleVersionDO> createVersion(
            @RequestBody RiskRuleVersionDO req,
            @RequestParam(value = "publishImmediately", defaultValue = "false") boolean publishImmediately) {
        return CommonResult.success(riskControlService.createRuleVersion(
                req, publishImmediately, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "发布激活指定风控规则版本（原子替换旧生效版本）")
    @SaCheckPermission("trade:risk:manage")
    @OperLog(module = "风控中心", operation = "发布风控规则版本")
    @PostMapping("/rules/{id}/publish")
    public CommonResult<RiskRuleVersionDO> publishVersion(@PathVariable("id") Long id) {
        return CommonResult.success(riskControlService.publishRuleVersion(id, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "分页查询风控/反洗钱黑名单")
    @SaCheckPermission("trade:risk:query")
    @GetMapping("/blacklist/page")
    public CommonResult<PageResult<RiskBlacklistDO>> blacklistPage(
            @RequestParam(value = "targetType", required = false) String targetType,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(riskControlService.getBlacklistPage(targetType, status, keyword, pageNo, pageSize));
    }

    @Operation(summary = "新增交易风控黑名单")
    @SaCheckPermission("trade:risk:manage")
    @OperLog(module = "风控中心", operation = "新增黑名单")
    @PostMapping("/blacklist/add")
    public CommonResult<RiskBlacklistDO> addBlacklist(@RequestBody RiskBlacklistDO req) {
        return CommonResult.success(riskControlService.addBlacklist(req, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "解除指定黑名单")
    @SaCheckPermission("trade:risk:manage")
    @OperLog(module = "风控中心", operation = "解除黑名单")
    @PostMapping("/blacklist/{id}/release")
    public CommonResult<RiskBlacklistDO> releaseBlacklist(@PathVariable("id") Long id,
                                                            @RequestBody(required = false) ReleaseReq req) {
        return CommonResult.success(riskControlService.releaseBlacklist(
                id, req != null ? req.getRemark() : null, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "分页查询不可篡改交易风控证据台账")
    @SaCheckPermission("trade:risk:query")
    @GetMapping("/evidence/page")
    public CommonResult<PageResult<TradeRiskEvidenceDO>> evidencePage(
            @RequestParam(value = "decision", required = false) String decision,
            @RequestParam(value = "blacklistHit", required = false) Integer blacklistHit,
            @RequestParam(value = "customerId", required = false) Long customerId,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(riskControlService.getEvidencePage(
                decision, blacklistHit, customerId, keyword, pageNo, pageSize));
    }

    @Operation(summary = "校验风控证据记录 SHA-256 完整性")
    @SaCheckPermission("trade:risk:query")
    @GetMapping("/evidence/{id}/verify")
    public CommonResult<Map<String, Object>> verifyEvidence(@PathVariable("id") Long id) {
        return CommonResult.success(riskControlService.verifyEvidenceIntegrity(id));
    }

    @Data
    public static class ReleaseReq {
        private String remark;
    }
}
