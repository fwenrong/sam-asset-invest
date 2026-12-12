package com.sam.invest.trade.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.RiskBlacklistMapper;
import com.sam.invest.trade.dal.mysql.RiskRuleVersionMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 可运营风控规则版本、黑名单与交易证据留存原子事务 Manager。
 */
@Component
@RequiredArgsConstructor
public class RiskControlManager {

    private final RiskRuleVersionMapper ruleVersionMapper;
    private final RiskBlacklistMapper blacklistMapper;
    private final TradeRiskEvidenceMapper evidenceMapper;

    @Transactional(rollbackFor = Exception.class)
    public RiskRuleVersionDO createRuleVersionAtomically(RiskRuleVersionDO row, boolean publishImmediately, String operator) {
        int nextVer = ruleVersionMapper.selectMaxVersionNo(row.getRuleCode()) + 1;
        row.setVersionNo(nextVer);
        if (!StringUtils.hasText(row.getRuleName())) {
            row.setRuleName("风控规则 v" + nextVer);
        }
        ruleVersionMapper.insert(row);
        if (publishImmediately) {
            return promoteDraftInternal(row.getId(), row.getRuleCode(), operator);
        }
        return ruleVersionMapper.selectById(row.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public RiskRuleVersionDO publishRuleVersionAtomically(Long id, String ruleCode, String operator) {
        return promoteDraftInternal(id, ruleCode, operator);
    }

    private RiskRuleVersionDO promoteDraftInternal(Long id, String ruleCode, String operator) {
        LocalDateTime now = LocalDateTime.now();
        ruleVersionMapper.update(null, new LambdaUpdateWrapper<RiskRuleVersionDO>()
                .eq(RiskRuleVersionDO::getRuleCode, ruleCode)
                .eq(RiskRuleVersionDO::getStatus, "ACTIVE")
                .set(RiskRuleVersionDO::getStatus, "RETIRED")
                .set(RiskRuleVersionDO::getUpdater, operator));

        int promoted = ruleVersionMapper.update(null, new LambdaUpdateWrapper<RiskRuleVersionDO>()
                .eq(RiskRuleVersionDO::getId, id)
                .eq(RiskRuleVersionDO::getStatus, "DRAFT")
                .set(RiskRuleVersionDO::getStatus, "ACTIVE")
                .set(RiskRuleVersionDO::getEffectiveFrom, now)
                .set(RiskRuleVersionDO::getPublishedBy, operator)
                .set(RiskRuleVersionDO::getPublishedTime, now)
                .set(RiskRuleVersionDO::getUpdater, operator));
        if (promoted == 0) {
            throw ErrorCodeConstants.RISK_RULE_STATUS_INVALID.exception();
        }
        return ruleVersionMapper.selectById(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public RiskBlacklistDO insertBlacklistAtomically(RiskBlacklistDO row) {
        blacklistMapper.insert(row);
        return blacklistMapper.selectById(row.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public RiskBlacklistDO releaseBlacklistAtomically(Long id, String remark, String operator) {
        int updated = blacklistMapper.update(null, new LambdaUpdateWrapper<RiskBlacklistDO>()
                .eq(RiskBlacklistDO::getId, id)
                .eq(RiskBlacklistDO::getStatus, 1)
                .set(RiskBlacklistDO::getStatus, 0)
                .set(RiskBlacklistDO::getReleasedBy, operator)
                .set(RiskBlacklistDO::getReleasedTime, LocalDateTime.now())
                .set(RiskBlacklistDO::getReleaseRemark, StringUtils.hasText(remark) ? remark.trim() : "人工解除黑名单")
                .set(RiskBlacklistDO::getUpdater, operator));
        if (updated == 0) {
            throw new ServiceException(409, "该黑名单记录已解除");
        }
        return blacklistMapper.selectById(id);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public TradeRiskEvidenceDO insertEvidenceNewTx(TradeRiskEvidenceDO ev) {
        evidenceMapper.insert(ev);
        return ev;
    }
}
