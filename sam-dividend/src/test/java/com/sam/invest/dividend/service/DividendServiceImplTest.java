package com.sam.invest.dividend.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import com.sam.invest.dividend.dal.dataobject.DividendMethodChangeDO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendDetailMapper;
import com.sam.invest.dividend.dal.mysql.DividendMethodChangeMapper;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.dividend.service.manager.DividendManager;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DividendServiceImplTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, DividendPlanDO.class);
        TableInfoHelper.initTableInfo(assistant, DividendDetailDO.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void generateDetailsWithholdsPersonalTaxExemptsInstitutionAndVerifiesXdNav() {
        DividendPlanMapper planMapper = mock(DividendPlanMapper.class);
        DividendDetailMapper detailMapper = mock(DividendDetailMapper.class);
        DividendMethodChangeMapper methodChangeMapper = mock(DividendMethodChangeMapper.class);
        ProductService productService = mock(ProductService.class);
        CustomerService customerService = mock(CustomerService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        DividendManager dividendManager = mock(DividendManager.class);

        LocalDate xdDate = LocalDate.of(2026, 12, 18);
        DividendPlanDO plan = new DividendPlanDO();
        plan.setId(50L);
        plan.setPlanNo("FH26121800001");
        plan.setProductId(2L);
        plan.setExNavDate(xdDate);
        plan.setDividendPerUnit(new BigDecimal("0.1000"));
        plan.setMethod(2); // BY_CUSTOMER
        plan.setTaxWithholdEnabled(1);
        plan.setPersonalTaxRate(new BigDecimal("0.2000"));
        plan.setInstitutionTaxRate(BigDecimal.ZERO);
        plan.setStatus("ANNOUNCED");
        when(planMapper.selectById(50L)).thenReturn(plan);

        ProductDO prod = new ProductDO();
        prod.setId(2L);
        prod.setOrgCode("HQ");
        when(productService.getValidProduct(2L)).thenReturn(prod);
        when(productService.getNavOnOrBefore(2L, xdDate.minusDays(1))).thenReturn(new BigDecimal("1.2000"));
        ProductNavDO xdNav = new ProductNavDO();
        xdNav.setNav(new BigDecimal("1.1000"));
        when(productService.findOfficialNav(2L, xdDate)).thenReturn(xdNav);
        when(productService.getNavOnOrBefore(2L, xdDate)).thenReturn(new BigDecimal("1.1000"));

        HoldingDO hPerson = new HoldingDO();
        hPerson.setId(1L);
        hPerson.setCustomerId(101L);
        hPerson.setShares(new BigDecimal("1000.00"));
        hPerson.setDividendMethod(0); // cash

        HoldingDO hInst = new HoldingDO();
        hInst.setId(2L);
        hInst.setCustomerId(102L);
        hInst.setShares(new BigDecimal("1000.00"));
        hInst.setDividendMethod(1); // reinvest

        when(holdingService.listPositiveHoldingsByProductAfterId(eq(2L), eq(0L), anyInt()))
                .thenReturn(List.of(hPerson, hInst));
        when(holdingService.listPositiveHoldingsByProductAfterId(eq(2L), eq(2L), anyInt()))
                .thenReturn(List.of());

        CustomerDO person = new CustomerDO();
        person.setId(101L);
        person.setName("张三(个人)");
        person.setType(0);
        CustomerDO inst = new CustomerDO();
        inst.setId(102L);
        inst.setName("汇盈机构(法人)");
        inst.setType(1);
        when(customerService.getCustomerListByIds(any())).thenReturn(List.of(person, inst));

        DividendServiceImpl svc = new DividendServiceImpl(
                planMapper, detailMapper, methodChangeMapper, productService, customerService,
                holdingService, serialService, calendarService, dataScopeService, approvalChecker, dividendManager);

        svc.generateDetails(50L);

        ArgumentCaptor<List<DividendDetailDO>> listCap = ArgumentCaptor.forClass(List.class);
        verify(dividendManager).saveDetailsAndMarkGeneratedAtomically(
                eq(50L), listCap.capture(),
                eq(new BigDecimal("1.2000")), eq(new BigDecimal("1.1000")), eq("PASSED"), any(), any());

        List<DividendDetailDO> saved = listCap.getValue();
        assertEquals(2, saved.size());
        DividendDetailDO pDetail = saved.get(0);
        DividendDetailDO iDetail = saved.get(1);

        // Person: 1000 * 0.1 = 100 yuan (10,000 fen), 20% tax = 2,000 fen, net = 8,000 fen
        assertEquals(10_000L, pDetail.getGrossDividendAmount());
        assertEquals(2_000L, pDetail.getTaxAmount());
        assertEquals(8_000L, pDetail.getDividendAmount());

        // Institution: 10,000 fen gross, 0 tax, net = 10,000 fen -> reinvest at 1.1000 = 90.91 shares
        assertEquals(10_000L, iDetail.getGrossDividendAmount());
        assertEquals(0L, iDetail.getTaxAmount());
        assertEquals(10_000L, iDetail.getDividendAmount());
        assertEquals(new BigDecimal("90.91"), iDetail.getReinvestShares());
    }

    @Test
    void verifyExDividendNavThrowsInStrictModeWhenNavNotDeducted() {
        DividendPlanMapper planMapper = mock(DividendPlanMapper.class);
        DividendDetailMapper detailMapper = mock(DividendDetailMapper.class);
        DividendMethodChangeMapper methodChangeMapper = mock(DividendMethodChangeMapper.class);
        ProductService productService = mock(ProductService.class);
        CustomerService customerService = mock(CustomerService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        DividendManager dividendManager = mock(DividendManager.class);

        LocalDate xdDate = LocalDate.of(2026, 12, 18);
        DividendPlanDO plan = new DividendPlanDO();
        plan.setId(51L);
        plan.setPlanNo("FH26121800002");
        plan.setProductId(3L);
        plan.setExNavDate(xdDate);
        plan.setDividendPerUnit(new BigDecimal("0.1000"));
        when(planMapper.selectById(51L)).thenReturn(plan);

        ProductDO prod = new ProductDO();
        prod.setId(3L);
        when(productService.getValidProduct(3L)).thenReturn(prod);
        when(productService.getNavOnOrBefore(3L, xdDate.minusDays(1))).thenReturn(new BigDecimal("1.2000"));
        // Ex-nav did NOT drop (still 1.2100 >= 1.2000) -> WARN
        when(productService.getNavOnOrBefore(3L, xdDate)).thenReturn(new BigDecimal("1.2100"));

        DividendServiceImpl svc = new DividendServiceImpl(
                planMapper, detailMapper, methodChangeMapper, productService, customerService,
                holdingService, serialService, calendarService, dataScopeService, approvalChecker, dividendManager);

        Map<String, Object> warnRes = svc.verifyExDividendNav(51L, false);
        assertEquals("WARN", warnRes.get("xdCheckStatus"));
        assertThrows(ServiceException.class, () -> svc.verifyExDividendNav(51L, true));
        verify(dividendManager, org.mockito.Mockito.times(2)).updateXdCheckAtomically(
                anyLong(), any(), any(), eq("WARN"), any(), any());
    }

    @Test
    void payRevertsPlanToGeneratedWhenAnyDetailFailsToAllowRetry() {
        DividendPlanMapper planMapper = mock(DividendPlanMapper.class);
        DividendDetailMapper detailMapper = mock(DividendDetailMapper.class);
        DividendMethodChangeMapper methodChangeMapper = mock(DividendMethodChangeMapper.class);
        ProductService productService = mock(ProductService.class);
        CustomerService customerService = mock(CustomerService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        DividendManager dividendManager = mock(DividendManager.class);

        DividendPlanDO plan = new DividendPlanDO();
        plan.setId(61L);
        plan.setPlanNo("FH26121900001");
        plan.setProductId(2L);
        plan.setStatus("GENERATED");
        plan.setTotalAmount(20_000L);
        when(planMapper.selectById(61L)).thenReturn(plan);
        when(productService.getValidProduct(2L)).thenReturn(new ProductDO());
        when(dividendManager.claimPlanForPayNewTx(eq(61L), any())).thenReturn(plan);

        DividendDetailDO d1 = new DividendDetailDO();
        d1.setId(101L);
        DividendDetailDO d2 = new DividendDetailDO();
        d2.setId(102L);
        when(detailMapper.selectPendingByPlanAfterId(eq(61L), eq(0L), anyInt())).thenReturn(List.of(d1, d2));
        when(detailMapper.selectPendingByPlanAfterId(eq(61L), eq(102L), anyInt())).thenReturn(List.of());
        org.mockito.Mockito.doNothing().when(dividendManager).paySingleDetailNewTx(eq(plan), eq(d1), any());
        org.mockito.Mockito.doThrow(new ServiceException(500, "reinvest nav missing"))
                .when(dividendManager).paySingleDetailNewTx(eq(plan), eq(d2), any());

        DividendServiceImpl svc = new DividendServiceImpl(
                planMapper, detailMapper, methodChangeMapper, productService, customerService,
                holdingService, serialService, calendarService, dataScopeService, approvalChecker, dividendManager);

        assertThrows(ServiceException.class, () -> svc.pay(61L));
        verify(dividendManager).revertPlanToGeneratedNewTx(eq(61L), any());
    }

    @Test
    void planDetailsAnnounceAndMethodChangeEnforceDataScope() {
        DividendPlanMapper planMapper = mock(DividendPlanMapper.class);
        DividendDetailMapper detailMapper = mock(DividendDetailMapper.class);
        DividendMethodChangeMapper methodChangeMapper = mock(DividendMethodChangeMapper.class);
        ProductService productService = mock(ProductService.class);
        CustomerService customerService = mock(CustomerService.class);
        DividendManager dividendManager = mock(DividendManager.class);

        DividendPlanDO plan = new DividendPlanDO();
        plan.setId(77L);
        plan.setProductId(9L);
        when(planMapper.selectById(77L)).thenReturn(plan);
        doThrow(new ServiceException(1002006001, "无权访问该机构数据")).when(productService).getValidProduct(9L);

        DividendMethodChangeDO chg = new DividendMethodChangeDO();
        chg.setId(88L);
        chg.setCustomerId(1L);
        chg.setProductId(9L);
        when(methodChangeMapper.selectById(88L)).thenReturn(chg);
        doThrow(new ServiceException(1002006001, "无权访问该机构数据")).when(customerService).getValidCustomer(1L);

        DividendServiceImpl svc = new DividendServiceImpl(
                planMapper, detailMapper, methodChangeMapper, productService, customerService,
                mock(HoldingService.class), mock(SerialService.class), mock(TradeCalendarService.class),
                mock(DataScopeService.class), mock(ApprovalPolicyChecker.class), dividendManager);

        assertThrows(ServiceException.class, () -> svc.announce(77L));
        assertThrows(ServiceException.class, () -> svc.getDetails(77L));
        assertThrows(ServiceException.class, () -> svc.applyMethodChange(88L));
        assertThrows(ServiceException.class, () -> svc.cancelMethodChange(88L));
        verify(dividendManager, never()).announceAtomically(anyLong(), any());
        verify(dividendManager, never()).applyMethodChangeAtomically(any(), any());
        verify(dividendManager, never()).cancelMethodChangeAtomically(anyLong(), any());
    }
}
