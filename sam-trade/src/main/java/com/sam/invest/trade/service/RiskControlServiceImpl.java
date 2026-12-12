package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.CryptoHashUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.RiskBlacklistMapper;
import com.sam.invest.trade.dal.mysql.RiskRuleVersionMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import com.sam.invest.trade.enums.ErrorCodeConstants;
import com.sam.invest.trade.service.manager.RiskControlManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class RiskControlServiceImpl implements RiskControlService {

    private final RiskRuleVersionMapper ruleVersionMapper;
    private final RiskBlacklistMapper blacklistMapper;
    private final TradeRiskEvidenceMapper evidenceMapper;
    private final SerialService serialService;
    private final DataScopeService dataScopeService;
    private final AlertService alertService;
    private final ApplicationEventPublisher eventPublisher;
    private final RiskControlManager riskControlManager;

    @Override
    public RiskRuleVersionDO getActiveRule(String ruleCode) {
        String code = StringUtils.hasText(ruleCode) ? ruleCode.trim().toUpperCase() : DEFAULT_RULE_CODE;
        RiskRuleVersionDO active = ruleVersionMapper.selectActive(code);
        if (active != null) {
            return active;
        }
        RiskRuleVersionDO fallback = new RiskRuleVersionDO();
        fallback.setId(0L);
        fallback.setRuleCode(code);
        fallback.setRuleName("默认风控基线");
        fallback.setVersionNo(0);
        fallback.setStatus("ACTIVE");
        fallback.setDefaultCoolingHours(24);
        fallback.setForbidCrossRisk(0);
        fallback.setBlacklistBlockMode("PURCHASE_ONLY");
        fallback.setLargeRedeemAlertFen(50_000_000L);
        return fallback;
    }

    @Override
    public List<RiskRuleVersionDO> listRuleVersions(String ruleCode) {
        String code = StringUtils.hasText(ruleCode) ? ruleCode.trim().toUpperCase() : null;
        return ruleVersionMapper.selectByRuleCode(code);
    }

    @Override
    public RiskRuleVersionDO createRuleVersion(RiskRuleVersionDO req, boolean publishImmediately, String operator) {
        String code = StringUtils.hasText(req.getRuleCode()) ? req.getRuleCode().trim().toUpperCase() : DEFAULT_RULE_CODE;

        RiskRuleVersionDO row = new RiskRuleVersionDO();
        row.setRuleCode(code);
        row.setRuleName(StringUtils.hasText(req.getRuleName()) ? req.getRuleName().trim() : null);
        row.setStatus("DRAFT");
        row.setSingleOrderLimitFen(req.getSingleOrderLimitFen());
        row.setDailyCustLimitFen(req.getDailyCustLimitFen());
        row.setDefaultCoolingHours(req.getDefaultCoolingHours() != null ? Math.max(0, req.getDefaultCoolingHours()) : 24);
        row.setForbidCrossRisk(Integer.valueOf(1).equals(req.getForbidCrossRisk()) ? 1 : 0);
        row.setBlacklistBlockMode(StringUtils.hasText(req.getBlacklistBlockMode())
                ? req.getBlacklistBlockMode().trim().toUpperCase() : "PURCHASE_ONLY");
        row.setLargeRedeemAlertFen(req.getLargeRedeemAlertFen() != null ? req.getLargeRedeemAlertFen() : 50_000_000L);
        row.setRemark(req.getRemark());
        row.setOrgCode(DataScopeServiceImpl.normalizeOrg(req.getOrgCode()));
        row.setCreator(operator);
        row.setUpdater(operator);

        RiskRuleVersionDO saved = riskControlManager.createRuleVersionAtomically(row, publishImmediately, operator);
        if (publishImmediately) {
            publishRuleEvent(saved, operator);
        }
        return saved;
    }

    @Override
    public RiskRuleVersionDO publishRuleVersion(Long id, String operator) {
        RiskRuleVersionDO draft = ruleVersionMapper.selectById(id);
        if (draft == null) {
            throw ErrorCodeConstants.RISK_RULE_NOT_EXISTS.exception();
        }
        if ("ACTIVE".equals(draft.getStatus())) {
            return draft;
        }
        if (!"DRAFT".equals(draft.getStatus())) {
            throw ErrorCodeConstants.RISK_RULE_STATUS_INVALID.exception();
        }
        RiskRuleVersionDO activated = riskControlManager.publishRuleVersionAtomically(id, draft.getRuleCode(), operator);
        publishRuleEvent(activated, operator);
        return activated;
    }

    private void publishRuleEvent(RiskRuleVersionDO activated, String operator) {
        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_RISK)
                .eventType("RISK_RULE_PUBLISHED")
                .severity(RealtimeEventCmd.SEV_INFO)
                .bizNo(activated.getRuleCode() + "-v" + activated.getVersionNo())
                .orgCode(activated.getOrgCode())
                .title("风控规则新版本发布生效：" + activated.getRuleName() + " v" + activated.getVersionNo())
                .detail("发布人 " + operator + " · 禁止跨级=" + activated.getForbidCrossRisk()
                        + " · 黑名单模式=" + activated.getBlacklistBlockMode())
                .targetPath("/system/risk-control")
                .build());
    }

    @Override
    public PageResult<RiskBlacklistDO> getBlacklistPage(String targetType, Integer status, String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<RiskBlacklistDO> qw = new LambdaQueryWrapper<RiskBlacklistDO>()
                .eq(!scope.isAllOrg(), RiskBlacklistDO::getOrgCode, scope.getOrgCode())
                .eq(StringUtils.hasText(targetType), RiskBlacklistDO::getTargetType, targetType)
                .eq(status != null, RiskBlacklistDO::getStatus, status)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(RiskBlacklistDO::getBlacklistNo, keyword)
                        .or().like(RiskBlacklistDO::getTargetValue, keyword)
                        .or().like(RiskBlacklistDO::getTargetName, keyword)
                        .or().like(RiskBlacklistDO::getReason, keyword))
                .orderByDesc(RiskBlacklistDO::getId);
        Page<RiskBlacklistDO> page = blacklistMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public RiskBlacklistDO addBlacklist(RiskBlacklistDO req, String operator) {
        if (!StringUtils.hasText(req.getTargetType()) || !StringUtils.hasText(req.getTargetValue())
                || !StringUtils.hasText(req.getReason())) {
            throw new ServiceException(400, "黑名单维度、目标值与列入原因不能为空");
        }
        String key = serialService.dateKey("BL");
        RiskBlacklistDO row = new RiskBlacklistDO();
        row.setBlacklistNo(key + serialService.nextFormatted(key, 6));
        row.setTargetType(req.getTargetType().trim().toUpperCase());
        row.setTargetValue(req.getTargetValue().trim());
        row.setTargetName(req.getTargetName());
        row.setRiskLevel(StringUtils.hasText(req.getRiskLevel()) ? req.getRiskLevel().trim().toUpperCase() : "HIGH");
        row.setSource(StringUtils.hasText(req.getSource()) ? req.getSource().trim().toUpperCase() : "MANUAL");
        row.setReason(req.getReason().trim());
        row.setStatus(1);
        row.setExpireTime(req.getExpireTime());
        row.setOrgCode(DataScopeServiceImpl.normalizeOrg(req.getOrgCode()));
        row.setCreator(operator);
        row.setUpdater(operator);
        RiskBlacklistDO saved = riskControlManager.insertBlacklistAtomically(row);

        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_RISK)
                .eventType("BLACKLIST_ADDED")
                .severity(RealtimeEventCmd.SEV_WARN)
                .bizNo(saved.getBlacklistNo())
                .orgCode(saved.getOrgCode())
                .title("新增交易风控黑名单：" + saved.getTargetType() + " " + saved.getTargetValue())
                .detail("风险等级 " + saved.getRiskLevel() + " · 原因：" + saved.getReason())
                .targetPath("/system/risk-control")
                .build());
        return saved;
    }

    @Override
    public RiskBlacklistDO releaseBlacklist(Long id, String remark, String operator) {
        RiskBlacklistDO row = blacklistMapper.selectById(id);
        if (row == null) {
            throw ErrorCodeConstants.BLACKLIST_NOT_EXISTS.exception();
        }
        dataScopeService.checkOrg(row.getOrgCode());
        return riskControlManager.releaseBlacklistAtomically(id, remark, operator);
    }

    @Override
    public RiskBlacklistDO findActiveBlacklistHit(CustomerDO customer, CustomerFundAccountDO fundAcc) {
        if (customer == null) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        if (customer.getId() != null) {
            keys.add(String.valueOf(customer.getId()));
        }
        if (StringUtils.hasText(customer.getCustomerNo())) {
            keys.add(customer.getCustomerNo().trim());
        }
        if (StringUtils.hasText(customer.getCertNo())) {
            keys.add(customer.getCertNo().trim());
        }
        if (StringUtils.hasText(customer.getMobile())) {
            keys.add(customer.getMobile().trim());
        }
        if (fundAcc != null && StringUtils.hasText(fundAcc.getBankAccountNo())) {
            keys.add(fundAcc.getBankAccountNo().trim());
        }
        List<RiskBlacklistDO> candidates = blacklistMapper.selectActiveMatches(keys);
        for (RiskBlacklistDO bl : candidates) {
            String type = bl.getTargetType();
            String val = bl.getTargetValue() == null ? "" : bl.getTargetValue().trim();
            boolean hit = switch (type) {
                case "CUSTOMER_ID" -> Objects.equals(val, String.valueOf(customer.getId()))
                        || (StringUtils.hasText(customer.getCustomerNo()) && val.equalsIgnoreCase(customer.getCustomerNo().trim()));
                case "CERT_NO" -> StringUtils.hasText(customer.getCertNo()) && val.equalsIgnoreCase(customer.getCertNo().trim());
                case "MOBILE" -> StringUtils.hasText(customer.getMobile()) && val.equals(customer.getMobile().trim());
                case "BANK_ACCOUNT" -> fundAcc != null && StringUtils.hasText(fundAcc.getBankAccountNo())
                        && val.equals(fundAcc.getBankAccountNo().trim());
                default -> false;
            };
            if (hit) {
                return bl;
            }
        }
        return null;
    }

    @Override
    public TradeRiskEvidenceDO recordEvidence(Integer bizType, CustomerDO customer, ProductDO product,
                                              Long orderId, String orderNo, RiskRuleVersionDO ruleVersion,
                                              String decision, boolean blacklistHit, String hitReason,
                                              String evidenceJson, String orgCode, String operator) {
        String safeJson = StringUtils.hasText(evidenceJson) ? evidenceJson : "{}";
        String sha = CryptoHashUtil.sha256Hex(safeJson);
        String normOrg = DataScopeServiceImpl.normalizeOrg(orgCode);
        String key = serialService.dateKey("ER");
        TradeRiskEvidenceDO ev = new TradeRiskEvidenceDO();
        ev.setEvidenceNo(key + serialService.nextFormatted(key, 8));
        ev.setOrderId(orderId);
        ev.setOrderNo(orderNo);
        ev.setBizType(bizType != null ? bizType : 0);
        ev.setCustomerId(customer != null ? customer.getId() : 0L);
        ev.setCustomerName(customer != null ? customer.getName() : "");
        ev.setProductId(product != null ? product.getId() : 0L);
        ev.setProductCode(product != null ? product.getProductCode() : "");
        ev.setRuleVersionId(ruleVersion != null ? ruleVersion.getId() : null);
        ev.setRuleVersionNo(ruleVersion != null ? ruleVersion.getVersionNo() : null);
        ev.setDecision(decision);
        ev.setBlacklistHit(blacklistHit ? 1 : 0);
        ev.setHitReason(hitReason != null && hitReason.length() > 380 ? hitReason.substring(0, 380) : hitReason);
        ev.setEvidenceJson(safeJson);
        ev.setEvidenceSha256(sha);
        ev.setTraceId(MDC.get("traceId"));
        ev.setOrgCode(normOrg);
        ev.setCreator(StringUtils.hasText(operator) ? operator : "system");
        ev.setCreateTime(LocalDateTime.now());
        TradeRiskEvidenceDO saved = riskControlManager.insertEvidenceNewTx(ev);

        if ("BLOCK".equalsIgnoreCase(decision) && saved != null) {
            String title = (blacklistHit ? "命中黑名单拦截交易：" : "风控硬规则拦截交易：")
                    + (customer != null ? customer.getName() : "") + " · " + (product != null ? product.getProductCode() : "");
            eventPublisher.publishEvent(RealtimeEventCmd.builder()
                    .topic(RealtimeEventCmd.TOPIC_RISK)
                    .eventType(blacklistHit ? "BLACKLIST_BLOCK" : "RISK_BLOCK")
                    .severity(RealtimeEventCmd.SEV_CRITICAL)
                    .bizNo(saved.getEvidenceNo())
                    .orgCode(normOrg)
                    .title(title)
                    .detail(hitReason)
                    .targetPath("/system/risk-control")
                    .build());
            try {
                alertService.triggerAlert("RISK_BLACKLIST_HIT",
                        "EV:" + saved.getEvidenceNo(),
                        normOrg,
                        title,
                        hitReason + "（证据编号 " + saved.getEvidenceNo() + "）",
                        safeJson);
            } catch (Exception ex) {
                log.warn("[riskEvidence] triggerAlert failed: {}", ex.getMessage());
            }
        }
        return saved;
    }

    @Override
    public PageResult<TradeRiskEvidenceDO> getEvidencePage(String decision, Integer blacklistHit,
                                                           Long customerId, String keyword, int pageNo, int pageSize) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        LambdaQueryWrapper<TradeRiskEvidenceDO> qw = new LambdaQueryWrapper<TradeRiskEvidenceDO>()
                .eq(!scope.isAllOrg(), TradeRiskEvidenceDO::getOrgCode, scope.getOrgCode())
                .eq(StringUtils.hasText(decision), TradeRiskEvidenceDO::getDecision, decision)
                .eq(blacklistHit != null, TradeRiskEvidenceDO::getBlacklistHit, blacklistHit)
                .eq(customerId != null, TradeRiskEvidenceDO::getCustomerId, customerId)
                .and(StringUtils.hasText(keyword), w -> w
                        .like(TradeRiskEvidenceDO::getEvidenceNo, keyword)
                        .or().like(TradeRiskEvidenceDO::getOrderNo, keyword)
                        .or().like(TradeRiskEvidenceDO::getCustomerName, keyword)
                        .or().like(TradeRiskEvidenceDO::getProductCode, keyword)
                        .or().like(TradeRiskEvidenceDO::getHitReason, keyword))
                .orderByDesc(TradeRiskEvidenceDO::getId);
        Page<TradeRiskEvidenceDO> page = evidenceMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public Map<String, Object> verifyEvidenceIntegrity(Long id) {
        TradeRiskEvidenceDO ev = evidenceMapper.selectById(id);
        if (ev == null) {
            throw new ServiceException(404, "风控证据记录不存在");
        }
        dataScopeService.checkOrg(ev.getOrgCode());
        String recomputed = CryptoHashUtil.sha256Hex(ev.getEvidenceJson());
        boolean intact = recomputed.equalsIgnoreCase(ev.getEvidenceSha256());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", ev.getId());
        res.put("evidenceNo", ev.getEvidenceNo());
        res.put("intact", intact);
        res.put("storedSha256", ev.getEvidenceSha256());
        res.put("computedSha256", recomputed);
        res.put("decision", ev.getDecision());
        res.put("traceId", ev.getTraceId());
        return res;
    }
}
