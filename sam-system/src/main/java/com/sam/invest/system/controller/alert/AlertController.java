package com.sam.invest.system.controller.alert;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@Tag(name = "告警规则与通知中心")
@RestController
@RequestMapping("/alert")
@RequiredArgsConstructor
public class AlertController {

    private final AlertService alertService;

    @Operation(summary = "查询告警规则列表")
    @SaCheckPermission("monitor:intraday:view")
    @GetMapping("/rules")
    public CommonResult<List<AlertRuleDO>> listRules() {
        return CommonResult.success(alertService.listRules());
    }

    @Operation(summary = "保存/更新告警规则（含阈值、冷却时间及 Webhook）")
    @SaCheckPermission("monitor:alert:manage")
    @OperLog(module = "监控告警", operation = "维护告警规则")
    @PutMapping("/rules")
    public CommonResult<AlertRuleDO> saveRule(@RequestBody AlertRuleDO req) {
        return CommonResult.success(alertService.saveRule(req, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "测试告警规则 Webhook 签名投递")
    @SaCheckPermission("monitor:alert:manage")
    @PostMapping("/rules/{id}/test-webhook")
    public CommonResult<Map<String, Object>> testWebhook(@PathVariable("id") Long id) {
        return CommonResult.success(alertService.testRuleWebhook(id, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "分页查询告警通知记录")
    @SaCheckPermission("monitor:intraday:view")
    @GetMapping("/page")
    public CommonResult<PageResult<AlertRecordDO>> page(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "pageNo", defaultValue = "1") int pageNo,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        return CommonResult.success(alertService.getAlertPage(status, severity, category, pageNo, pageSize));
    }

    @Operation(summary = "未处理告警角标汇总")
    @GetMapping("/unread-count")
    public CommonResult<Map<String, Object>> unreadCount() {
        return CommonResult.success(alertService.getUnreadSummary());
    }

    @Operation(summary = "认领/知悉告警")
    @SaCheckPermission("monitor:alert:manage")
    @OperLog(module = "监控告警", operation = "认领告警")
    @PostMapping("/{id}/ack")
    public CommonResult<AlertRecordDO> ack(@PathVariable("id") Long id) {
        return CommonResult.success(alertService.ackAlert(id, SecurityUtils.getUsernameOrSystem()));
    }

    @Operation(summary = "闭环解决告警")
    @SaCheckPermission("monitor:alert:manage")
    @OperLog(module = "监控告警", operation = "闭环告警")
    @PostMapping("/{id}/resolve")
    public CommonResult<AlertRecordDO> resolve(@PathVariable("id") Long id,
                                               @RequestBody(required = false) ResolveReq body) {
        return CommonResult.success(alertService.resolveAlert(
                id, body != null ? body.getRemark() : null, SecurityUtils.getUsernameOrSystem()));
    }

    @Data
    public static class ResolveReq {
        private String remark;
    }
}
