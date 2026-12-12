package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.dal.mysql.RiskBlacklistMapper;
import com.sam.invest.trade.dal.mysql.RiskRuleVersionMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import com.sam.invest.trade.service.manager.RiskControlManager;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RiskControlServiceImplTest {

    @BeforeAll
    static void initLambdaCache() {
        MybatisConfiguration cfg = new MybatisConfiguration();
        MapperBuilderAssistant mba = new MapperBuilderAssistant(cfg, "");
        TableInfoHelper.initTableInfo(mba, RiskRuleVersionDO.class);
        TableInfoHelper.initTableInfo(mba, RiskBlacklistDO.class);
    }

    @Test
    void publishPromotesDraftAndBlacklistMatchesMultiDim() {
        RiskRuleVersionMapper ruleMapper = mock(RiskRuleVersionMapper.class);
        RiskBlacklistMapper blMapper = mock(RiskBlacklistMapper.class);
        TradeRiskEvidenceMapper evMapper = mock(TradeRiskEvidenceMapper.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService scopeService = mock(DataScopeService.class);
        AlertService alertService = mock(AlertService.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        RiskControlManager riskControlManager = new RiskControlManager(ruleMapper, blMapper, evMapper);

        RiskRuleVersionDO draft = new RiskRuleVersionDO();
        draft.setId(2L);
        draft.setRuleCode("GLOBAL_TRADE_RISK");
        draft.setRuleName("严格风控版");
        draft.setVersionNo(2);
        draft.setStatus("DRAFT");
        draft.setForbidCrossRisk(1);
        draft.setBlacklistBlockMode("ALL");

        RiskRuleVersionDO activeAfter = new RiskRuleVersionDO();
        activeAfter.setId(2L);
        activeAfter.setRuleCode("GLOBAL_TRADE_RISK");
        activeAfter.setRuleName("严格风控版");
        activeAfter.setVersionNo(2);
        activeAfter.setStatus("ACTIVE");
        activeAfter.setForbidCrossRisk(1);
        activeAfter.setBlacklistBlockMode("ALL");

        when(ruleMapper.selectById(2L)).thenReturn(draft, activeAfter);
        when(ruleMapper.update(any(), any())).thenReturn(1);

        RiskControlServiceImpl svc = new RiskControlServiceImpl(
                ruleMapper, blMapper, evMapper, serialService, scopeService, alertService, publisher, riskControlManager);
        RiskRuleVersionDO published = svc.publishRuleVersion(2L, "admin");
        assertEquals("ACTIVE", published.getStatus());

        RiskBlacklistDO bl = new RiskBlacklistDO();
        bl.setBlacklistNo("BL261211000001");
        bl.setTargetType("BANK_ACCOUNT");
        bl.setTargetValue("6222021001000004");
        bl.setReason("涉案银行账户");
        when(blMapper.selectActiveMatches(anyList())).thenReturn(List.of(bl));

        CustomerDO cust = new CustomerDO();
        cust.setId(9L);
        cust.setCustomerNo("C20260009");
        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setBankAccountNo("6222021001000004");

        RiskBlacklistDO hit = svc.findActiveBlacklistHit(cust, acc);
        assertNotNull(hit);
        assertEquals("BL261211000001", hit.getBlacklistNo());
    }
}
