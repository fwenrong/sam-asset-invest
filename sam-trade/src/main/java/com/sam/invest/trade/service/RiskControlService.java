package com.sam.invest.trade.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;

import java.util.List;
import java.util.Map;

public interface RiskControlService {

    String DEFAULT_RULE_CODE = "GLOBAL_TRADE_RISK";

    /** 获取当前生效风控规则版本（若表为空返回内置安全兜底） */
    RiskRuleVersionDO getActiveRule(String ruleCode);

    List<RiskRuleVersionDO> listRuleVersions(String ruleCode);

    RiskRuleVersionDO createRuleVersion(RiskRuleVersionDO req, boolean publishImmediately, String operator);

    RiskRuleVersionDO publishRuleVersion(Long id, String operator);

    PageResult<RiskBlacklistDO> getBlacklistPage(String targetType, Integer status, String keyword, int pageNo, int pageSize);

    RiskBlacklistDO addBlacklist(RiskBlacklistDO req, String operator);

    RiskBlacklistDO releaseBlacklist(Long id, String remark, String operator);

    /** 多维度检查客户及其绑定银行账户是否命中有效黑名单 */
    RiskBlacklistDO findActiveBlacklistHit(CustomerDO customer, CustomerFundAccountDO fundAcc);

    /** 在独立事务中持久化风控决策证据（确保拦截回滚后仍不可篡改留存） */
    TradeRiskEvidenceDO recordEvidence(Integer bizType, CustomerDO customer, ProductDO product,
                                       Long orderId, String orderNo, RiskRuleVersionDO ruleVersion,
                                       String decision, boolean blacklistHit, String hitReason,
                                       String evidenceJson, String orgCode, String operator);

    PageResult<TradeRiskEvidenceDO> getEvidencePage(String decision, Integer blacklistHit,
                                                    Long customerId, String keyword, int pageNo, int pageSize);

    Map<String, Object> verifyEvidenceIntegrity(Long id);
}
