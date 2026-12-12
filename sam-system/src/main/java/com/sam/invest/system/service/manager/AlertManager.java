package com.sam.invest.system.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;
import com.sam.invest.system.dal.mysql.AlertRecordMapper;
import com.sam.invest.system.dal.mysql.AlertRuleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 告警中心原子事务 Manager：仅执行外部组装完参数的 DB 写入（Webhook HTTP 调用、去重查询均在事务外）。
 */
@Component
@RequiredArgsConstructor
public class AlertManager {

    private final AlertRuleMapper ruleMapper;
    private final AlertRecordMapper recordMapper;

    @Transactional(rollbackFor = Exception.class)
    public AlertRuleDO saveRuleAtomically(AlertRuleDO req, String operator, boolean isUpdate) {
        if (isUpdate) {
            int rows = ruleMapper.update(null, new LambdaUpdateWrapper<AlertRuleDO>()
                    .eq(AlertRuleDO::getId, req.getId())
                    .set(StringUtils.hasText(req.getRuleName()), AlertRuleDO::getRuleName, req.getRuleName())
                    .set(StringUtils.hasText(req.getSeverity()), AlertRuleDO::getSeverity, req.getSeverity())
                    .set(req.getThresholdVal() != null, AlertRuleDO::getThresholdVal, req.getThresholdVal())
                    .set(req.getCooldownMinutes() != null, AlertRuleDO::getCooldownMinutes, req.getCooldownMinutes())
                    .set(req.getWebhookUrl() != null, AlertRuleDO::getWebhookUrl, req.getWebhookUrl().trim())
                    .set(req.getNotifyStation() != null, AlertRuleDO::getNotifyStation, req.getNotifyStation())
                    .set(req.getEnabled() != null, AlertRuleDO::getEnabled, req.getEnabled())
                    .set(req.getRemark() != null, AlertRuleDO::getRemark, req.getRemark())
                    .set(AlertRuleDO::getUpdater, operator));
            if (rows == 0) {
                throw ErrorCodeConstants.ALERT_RULE_NOT_EXISTS.exception();
            }
            return ruleMapper.selectById(req.getId());
        }
        ruleMapper.insert(req);
        return ruleMapper.selectById(req.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public AlertRecordDO ackAlertAtomically(Long id, String operator) {
        int updated = recordMapper.update(null, new LambdaUpdateWrapper<AlertRecordDO>()
                .eq(AlertRecordDO::getId, id)
                .eq(AlertRecordDO::getStatus, "OPEN")
                .set(AlertRecordDO::getStatus, "ACKED")
                .set(AlertRecordDO::getAckBy, operator)
                .set(AlertRecordDO::getAckTime, LocalDateTime.now())
                .set(AlertRecordDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ALERT_STATUS_INVALID.exception();
        }
        return recordMapper.selectById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public AlertRecordDO resolveAlertAtomically(Long id, String remark, String operator) {
        int updated = recordMapper.update(null, new LambdaUpdateWrapper<AlertRecordDO>()
                .eq(AlertRecordDO::getId, id)
                .in(AlertRecordDO::getStatus, "OPEN", "ACKED")
                .set(AlertRecordDO::getStatus, "RESOLVED")
                .set(AlertRecordDO::getResolveBy, operator)
                .set(AlertRecordDO::getResolveTime, LocalDateTime.now())
                .set(AlertRecordDO::getResolveRemark, remark)
                .set(AlertRecordDO::getUpdater, operator));
        if (updated == 0) {
            throw ErrorCodeConstants.ALERT_STATUS_INVALID.exception();
        }
        return recordMapper.selectById(id);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public AlertRecordDO insertAlertRecordNewTx(AlertRecordDO rec) {
        recordMapper.insert(rec);
        return rec;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void updateWebhookOutcomeNewTx(Long id, String notifyStatus, String notifyError) {
        recordMapper.update(null, new LambdaUpdateWrapper<AlertRecordDO>()
                .eq(AlertRecordDO::getId, id)
                .set(AlertRecordDO::getNotifyStatus, notifyStatus)
                .set(AlertRecordDO::getNotifyError, notifyError)
                .set(AlertRecordDO::getLastNotifyTime, LocalDateTime.now()));
    }
}
