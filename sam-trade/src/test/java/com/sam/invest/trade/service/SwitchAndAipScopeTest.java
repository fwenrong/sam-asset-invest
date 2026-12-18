package com.sam.invest.trade.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import com.sam.invest.trade.dal.mysql.AipExecLogMapper;
import com.sam.invest.trade.dal.mysql.AipPlanMapper;
import com.sam.invest.trade.dal.mysql.FundSwitchOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.service.manager.AipPlanManager;
import com.sam.invest.trade.service.manager.FundSwitchManager;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SwitchAndAipScopeTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, FundSwitchOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, AipPlanDO.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void switchAndAipEnforceOrgScopeOnQueriesAndMutations() {
        FundSwitchOrderMapper switchMapper = mock(FundSwitchOrderMapper.class);
        CustomerService customerService = mock(CustomerService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        FundSwitchManager switchManager = mock(FundSwitchManager.class);

        DataScopeInfo shScope = DataScopeInfo.builder()
                .userId(12L).username("sh_ops").orgCode("SH_CORP").bookCode("BOOK-SH")
                .dataScope("ORG").allowedProductTypes(Set.of(2)).build();
        when(dataScopeService.getCurrentUserScope()).thenReturn(shScope);
        when(switchMapper.selectPage(any(Page.class), any(Wrapper.class))).thenAnswer(i -> i.getArgument(0));

        FundSwitchServiceImpl switchSvc = new FundSwitchServiceImpl(
                switchMapper, mock(TradeOrderMapper.class), customerService, mock(ProductService.class),
                mock(TradeHoldingPort.class), mock(TradeRiskRuleHelper.class), new FeeCalculator(),
                mock(TradeCalendarService.class), mock(SerialService.class), mock(DistributedLockService.class),
                dataScopeService, switchManager);

        switchSvc.getSwitchPage(null, null, null, 1, 10);
        ArgumentCaptor<Wrapper<FundSwitchOrderDO>> swCap = ArgumentCaptor.forClass(Wrapper.class);
        verify(switchMapper).selectPage(any(Page.class), swCap.capture());
        String swSql = swCap.getValue().getSqlSegment();
        assertTrue(swSql.contains("SH_CORP") && swSql.contains("IN"));

        FundSwitchOrderDO hqSwitch = new FundSwitchOrderDO();
        hqSwitch.setId(55L);
        hqSwitch.setCustomerId(1L);
        hqSwitch.setStatus("SUBMIT");
        when(switchMapper.selectById(55L)).thenReturn(hqSwitch);
        doThrow(ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception()).when(customerService).getValidCustomer(1L);

        assertThrows(ServiceException.class, () -> switchSvc.cancelSwitch(55L, "cross-org"));
        verify(switchManager, never()).cancelSwitchAtomically(any(), any());

        AipPlanMapper aipMapper = mock(AipPlanMapper.class);
        AipPlanManager aipManager = mock(AipPlanManager.class);
        when(aipMapper.selectPage(any(Page.class), any(Wrapper.class))).thenAnswer(i -> i.getArgument(0));

        AipPlanServiceImpl aipSvc = new AipPlanServiceImpl(
                aipMapper, mock(AipExecLogMapper.class), mock(TradeOrderService.class), customerService,
                mock(ProductService.class), mock(CustomerFundAccountService.class), mock(TradeRiskRuleHelper.class),
                mock(TradeCalendarService.class), mock(SerialService.class), mock(DistributedLockService.class),
                dataScopeService, aipManager);

        aipSvc.getPlanPage(null, null, null, 1, 10);
        ArgumentCaptor<Wrapper<AipPlanDO>> aipCap = ArgumentCaptor.forClass(Wrapper.class);
        verify(aipMapper).selectPage(any(Page.class), aipCap.capture());
        assertTrue(aipCap.getValue().getSqlSegment().contains("SH_CORP"));

        AipPlanDO hqPlan = new AipPlanDO();
        hqPlan.setId(66L);
        hqPlan.setCustomerId(1L);
        when(aipMapper.selectById(66L)).thenReturn(hqPlan);
        assertThrows(ServiceException.class, () -> aipSvc.pausePlan(66L));
        verify(aipManager, never()).pausePlanAtomically(any());
    }
}
