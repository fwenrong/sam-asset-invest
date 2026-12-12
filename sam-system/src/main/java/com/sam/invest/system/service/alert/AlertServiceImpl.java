package com.sam.invest.system.service.alert;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.CryptoHashUtil;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;
import com.sam.invest.system.dal.mysql.AlertRecordMapper;
import com.sam.invest.system.dal.mysql.AlertRuleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.manager.AlertManager;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertServiceImpl implements AlertService {

    private final AlertRuleMapper ruleMapper;
    private final AlertRecordMapper recordMapper;
    private final SerialService serialService;
    private final DataScopeService dataScopeService;
    private final ApplicationEventPublisher eventPublisher;
    private final AlertManager alertManager;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Value("${sam.alert.webhook-secret:}")
    private String webhookSecret;

    @Value("${sam.alert.timeout-seconds:8}")
    private int webhookTimeoutSeconds;

    @Override
    public List<AlertRuleDO> listRules() {
        return ruleMapper.selectList(new LambdaQueryWrapper<AlertRuleDO>().orderByAsc(AlertRuleDO::getId));
    }

    @Override
    public AlertRuleDO saveRule(AlertRuleDO req, String operator) {
        if (req.getId() != null) {
            AlertRuleDO existed = ruleMapper.selectById(req.getId());
            if (existed == null) {
                throw ErrorCodeConstants.ALERT_RULE_NOT_EXISTS.exception();
            }
            return alertManager.saveRuleAtomically(req, operator, true);
        }
        if (!StringUtils.hasText(req.getRuleCode()) || !StringUtils.hasText(req.getRuleName())) {
            throw new ServiceException(400, "告警规则编码与名称不能为空");
        }
        AlertRuleDO dup = ruleMapper.selectByRuleCode(req.getRuleCode().trim());
        if (dup != null) {
            throw new ServiceException(409, "告警规则编码已存在：" + req.getRuleCode());
        }
        req.setRuleCode(req.getRuleCode().trim().toUpperCase());
        req.setSeverity(StringUtils.hasText(req.getSeverity()) ? req.getSeverity().toUpperCase() : "WARN");
        req.setThresholdVal(req.getThresholdVal() != null ? req.getThresholdVal() : 1L);
        req.setCooldownMinutes(req.getCooldownMinutes() != null ? req.getCooldownMinutes() : 15);
        req.setNotifyStation(req.getNotifyStation() != null ? req.getNotifyStation() : 1);
        req.setEnabled(req.getEnabled() != null ? req.getEnabled() : 1);
        req.setCreator(operator);
        req.setUpdater(operator);
        return alertManager.saveRuleAtomically(req, operator, false);
    }

    @Override
    public PageResult<AlertRecordDO> getAlertPage(String status, String severity, String category, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<AlertRecordDO> qw = new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(StringUtils.hasText(status), AlertRecordDO::getStatus, status)
                .eq(StringUtils.hasText(severity), AlertRecordDO::getSeverity, severity)
                .eq(StringUtils.hasText(category), AlertRecordDO::getCategory, category)
                .orderByDesc(AlertRecordDO::getId);
        Page<AlertRecordDO> page = recordMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> getUnreadSummary() {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        long open = recordMapper.selectCount(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(AlertRecordDO::getStatus, "OPEN"));
        long critical = recordMapper.selectCount(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(AlertRecordDO::getStatus, "OPEN")
                .eq(AlertRecordDO::getSeverity, "CRITICAL"));
        long acked = recordMapper.selectCount(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(!scope.isAllOrg(), AlertRecordDO::getOrgCode, scope.getOrgCode())
                .eq(AlertRecordDO::getStatus, "ACKED"));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("openCount", open);
        res.put("criticalCount", critical);
        res.put("ackedCount", acked);
        return res;
    }

    @Override
    public AlertRecordDO ackAlert(Long id, String operator) {
        requireScopedAlert(id);
        return alertManager.ackAlertAtomically(id, operator);
    }

    @Override
    public AlertRecordDO resolveAlert(Long id, String remark, String operator) {
        requireScopedAlert(id);
        String finalRemark = StringUtils.hasText(remark) ? remark.trim() : "人工确认闭环";
        return alertManager.resolveAlertAtomically(id, finalRemark, operator);
    }

    @Override
    public AlertRecordDO triggerAlert(String ruleCode, String bizKey, String orgCode,
                                      String title, String content, String payloadJson) {
        AlertRuleDO rule = ruleMapper.selectByRuleCode(ruleCode);
        if (rule == null || !Integer.valueOf(1).equals(rule.getEnabled())) {
            return null;
        }
        String normOrg = DataScopeServiceImpl.normalizeOrg(orgCode);
        int cooldown = rule.getCooldownMinutes() != null && rule.getCooldownMinutes() > 0
                ? rule.getCooldownMinutes() : 15;
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(cooldown);
        AlertRecordDO existed = recordMapper.selectActiveOrCooldown(ruleCode, bizKey, cutoff);
        if (existed != null) {
            return existed;
        }

        String key = serialService.dateKey("AL");
        AlertRecordDO rec = new AlertRecordDO();
        rec.setAlertNo(key + serialService.nextFormatted(key, 8));
        rec.setRuleCode(rule.getRuleCode());
        rec.setCategory(rule.getCategory());
        rec.setSeverity(rule.getSeverity());
        rec.setBizKey(bizKey);
        rec.setOrgCode(normOrg);
        rec.setTitle(truncate(title, 200));
        rec.setContent(truncate(content, 600));
        rec.setPayloadJson(payloadJson);
        rec.setStatus("OPEN");
        rec.setNotifyStatus("STATION_ONLY");
        rec.setCreator("system");
        rec.setUpdater("system");
        AlertRecordDO saved = alertManager.insertAlertRecordNewTx(rec);
        if (saved == null) {
            return null;
        }

        if (StringUtils.hasText(rule.getWebhookUrl())) {
            DeliveryOutcome outcome = dispatchWebhook(rule.getWebhookUrl().trim(), saved);
            String notifyStatus = outcome.ok() ? "WEBHOOK_OK" : "WEBHOOK_FAIL";
            String notifyError = outcome.ok() ? null : truncate(outcome.message(), 290);
            alertManager.updateWebhookOutcomeNewTx(saved.getId(), notifyStatus, notifyError);
            saved.setNotifyStatus(notifyStatus);
            saved.setNotifyError(notifyError);
        }

        if (Integer.valueOf(1).equals(rule.getNotifyStation())) {
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_ALERT)
                    .eventType("ALERT_" + rule.getCategory())
                    .severity(rule.getSeverity())
                    .bizNo(saved.getAlertNo())
                    .orgCode(normOrg)
                    .title(saved.getTitle())
                    .detail(saved.getContent())
                    .targetPath("/monitor")
                    .payloadJson(payloadJson)
                    .build());
        }
        return saved;
    }

    @Override
    public Map<String, Object> testRuleWebhook(Long ruleId, String operator) {
        AlertRuleDO rule = ruleMapper.selectById(ruleId);
        if (rule == null) {
            throw ErrorCodeConstants.ALERT_RULE_NOT_EXISTS.exception();
        }
        if (!StringUtils.hasText(rule.getWebhookUrl())) {
            throw new ServiceException(400, "该告警规则未配置 Webhook 推送地址");
        }
        AlertRecordDO sample = new AlertRecordDO();
        sample.setAlertNo("AL_TEST_" + System.currentTimeMillis());
        sample.setRuleCode(rule.getRuleCode());
        sample.setCategory(rule.getCategory());
        sample.setSeverity(rule.getSeverity());
        sample.setBizKey("TEST");
        sample.setOrgCode("HQ");
        sample.setTitle("【联调测试】" + rule.getRuleName());
        sample.setContent("操作员 " + operator + " 发起的告警 Webhook 签名连通性测试");
        DeliveryOutcome outcome = dispatchWebhook(rule.getWebhookUrl().trim(), sample);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("ok", outcome.ok());
        res.put("message", outcome.message());
        res.put("webhookUrl", rule.getWebhookUrl());
        return res;
    }

    private AlertRecordDO requireScopedAlert(Long id) {
        AlertRecordDO row = recordMapper.selectById(id);
        if (row == null) {
            throw ErrorCodeConstants.ALERT_RECORD_NOT_EXISTS.exception();
        }
        dataScopeService.checkOrg(row.getOrgCode());
        return row;
    }

    private record DeliveryOutcome(boolean ok, String message) {
    }

    private DeliveryOutcome dispatchWebhook(String url, AlertRecordDO record) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("alertNo", record.getAlertNo());
            body.put("ruleCode", record.getRuleCode());
            body.put("category", record.getCategory());
            body.put("severity", record.getSeverity());
            body.put("bizKey", record.getBizKey());
            body.put("orgCode", record.getOrgCode());
            body.put("title", record.getTitle());
            body.put("content", record.getContent());
            body.put("status", record.getStatus());
            body.put("timestamp", LocalDateTime.now().toString());
            String rawBody = jsonMapper.writeValueAsString(body);
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);

            int timeout = Math.max(2, webhookTimeoutSeconds);
            HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(timeout))
                    .build();
            HttpRequest.Builder req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("X-Sam-Timestamp", ts)
                    .header("X-Sam-Event", "ALERT");
            if (StringUtils.hasText(webhookSecret)) {
                String sig = CryptoHashUtil.hmacSha256Hex(webhookSecret.trim(), ts + "\n" + rawBody);
                req.header("X-Sam-Signature", "sha256=" + sig);
            }
            HttpResponse<String> resp = client.send(
                    req.POST(HttpRequest.BodyPublishers.ofString(rawBody)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                return new DeliveryOutcome(true, "HTTP " + resp.statusCode());
            }
            return new DeliveryOutcome(false, "HTTP " + resp.statusCode());
        } catch (Exception ex) {
            log.warn("[alertWebhook] post to {} failed: {}", url, ex.getMessage());
            return new DeliveryOutcome(false, ex.getMessage());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
