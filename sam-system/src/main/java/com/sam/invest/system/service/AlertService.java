package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;

import java.util.List;
import java.util.Map;

public interface AlertService {

    List<AlertRuleDO> listRules();

    AlertRuleDO saveRule(AlertRuleDO req, String operator);

    PageResult<AlertRecordDO> getAlertPage(String status, String severity, String category, int pageNo, int pageSize);

    Map<String, Object> getUnreadSummary();

    AlertRecordDO ackAlert(Long id, String operator);

    AlertRecordDO resolveAlert(Long id, String remark, String operator);

    /** 按规则与业务键触发告警（去重/冷却期内跳过重复告警，触发时写站内记录 + Webhook + SSE ALERT 事件） */
    AlertRecordDO triggerAlert(String ruleCode, String bizKey, String orgCode, String title, String content, String payloadJson);

    /** 重试或测试一条告警规则的 Webhook 投递 */
    Map<String, Object> testRuleWebhook(Long ruleId, String operator);
}
