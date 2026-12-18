package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.vo.DashboardSummaryRespVO;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import com.sam.invest.dividend.dal.mysql.DividendPlanMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DashboardServiceScopeTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ProductDO.class);
        TableInfoHelper.initTableInfo(assistant, ProductNavDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, SettlementBillDO.class);
        TableInfoHelper.initTableInfo(assistant, DividendPlanDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerDO.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void dashboardSummaryChartsAndRecentEventsRespectOrgBookProductTypeAndSelfScope() {
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductNavMapper navMapper = mock(ProductNavMapper.class);
        TradeOrderMapper orderMapper = mock(TradeOrderMapper.class);
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        DividendPlanMapper divMapper = mock(DividendPlanMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);

        DataScopeInfo selfShScope = DataScopeInfo.builder()
                .userId(100L).username("rm_sh").orgCode("SH_CORP").bookCode("BOOK-SH")
                .dataScope(DataScopeInfo.SCOPE_SELF)
                .allowedProductTypes(Set.of(1))
                .allowedBookCodes(Set.of("BOOK-SH"))
                .build();
        when(dataScopeService.getCurrentUserScope()).thenReturn(selfShScope);

        ProductDO shBond = new ProductDO();
        shBond.setId(1L);
        shBond.setProductCode("900101");
        shBond.setName("SH Bond");
        shBond.setType(1);
        shBond.setOrgCode("SH_CORP");
        shBond.setBookCode("BOOK-SH");
        shBond.setScale(500_000L);
        shBond.setNav(new BigDecimal("1.0500"));
        shBond.setNavDate(LocalDate.now());

        ProductDO hqBond = new ProductDO();
        hqBond.setId(2L);
        hqBond.setProductCode("900102");
        hqBond.setName("HQ Bond");
        hqBond.setType(1);
        hqBond.setOrgCode("HQ");
        hqBond.setBookCode("BOOK-HQ");
        hqBond.setScale(9_000_000L);
        hqBond.setNav(new BigDecimal("2.0000"));
        hqBond.setNavDate(LocalDate.now());

        ProductDO shEquityBlocked = new ProductDO();
        shEquityBlocked.setId(3L);
        shEquityBlocked.setProductCode("900103");
        shEquityBlocked.setName("SH Equity");
        shEquityBlocked.setType(0);
        shEquityBlocked.setOrgCode("SH_CORP");
        shEquityBlocked.setBookCode("BOOK-SH");
        shEquityBlocked.setScale(3_000_000L);
        shEquityBlocked.setNav(new BigDecimal("1.5000"));
        shEquityBlocked.setNavDate(LocalDate.now());
        when(productMapper.selectList(null)).thenReturn(List.of(shBond, hqBond, shEquityBlocked));

        CustomerDO ownCust = new CustomerDO();
        ownCust.setId(11L);
        ownCust.setOwnerUserId(100L);
        when(customerMapper.selectList(any())).thenReturn(List.of(ownCust));

        TradeOrderDO ownOrder = new TradeOrderDO();
        ownOrder.setId(1001L);
        ownOrder.setOrgCode("SH_CORP");
        ownOrder.setCustomerId(11L);
        ownOrder.setCustomerName("Own");
        ownOrder.setProductId(1L);
        ownOrder.setProductName("SH Bond");
        ownOrder.setBizType(0);
        ownOrder.setStatus("PAID");
        ownOrder.setAmount(100_000L);
        ownOrder.setApplyDate(LocalDate.now());
        ownOrder.setCreateTime(LocalDateTime.now());

        TradeOrderDO peerOrder = new TradeOrderDO();
        peerOrder.setId(1002L);
        peerOrder.setOrgCode("SH_CORP");
        peerOrder.setCustomerId(12L);
        peerOrder.setCustomerName("Peer");
        peerOrder.setProductId(1L);
        peerOrder.setProductName("SH Bond");
        peerOrder.setBizType(0);
        peerOrder.setStatus("PAID");
        peerOrder.setAmount(800_000L);
        peerOrder.setApplyDate(LocalDate.now());
        peerOrder.setCreateTime(LocalDateTime.now());

        TradeOrderDO disallowedProdOrder = new TradeOrderDO();
        disallowedProdOrder.setId(1003L);
        disallowedProdOrder.setOrgCode("SH_CORP");
        disallowedProdOrder.setCustomerId(11L);
        disallowedProdOrder.setCustomerName("Own");
        disallowedProdOrder.setProductId(3L);
        disallowedProdOrder.setProductName("SH Equity");
        disallowedProdOrder.setBizType(1);
        disallowedProdOrder.setStatus("SUBMIT");
        disallowedProdOrder.setAmount(700_000L);
        disallowedProdOrder.setApplyDate(LocalDate.now());
        disallowedProdOrder.setCreateTime(LocalDateTime.now());

        when(orderMapper.selectList(any())).thenReturn(List.of(ownOrder, peerOrder, disallowedProdOrder));

        SettlementBillDO ownBill = new SettlementBillDO();
        ownBill.setId(201L);
        ownBill.setOrgCode("SH_CORP");
        ownBill.setBookCode("BOOK-SH");
        ownBill.setProductId(1L);
        ownBill.setCustomerId(11L);
        ownBill.setCustomerName("Own");
        ownBill.setBizType(0);
        ownBill.setStatus("PENDING");
        ownBill.setAmount(100_000L);
        ownBill.setConfirmTime(LocalDateTime.now());

        SettlementBillDO hqBill = new SettlementBillDO();
        hqBill.setId(202L);
        hqBill.setOrgCode("HQ");
        hqBill.setBookCode("BOOK-HQ");
        hqBill.setProductId(2L);
        hqBill.setCustomerId(12L);
        hqBill.setCustomerName("HQ");
        hqBill.setBizType(0);
        hqBill.setStatus("PENDING");
        hqBill.setAmount(999_000L);
        hqBill.setConfirmTime(LocalDateTime.now());
        when(billMapper.selectList(any())).thenReturn(List.of(ownBill, hqBill));

        DividendPlanDO shPlan = new DividendPlanDO();
        shPlan.setId(301L);
        shPlan.setProductId(1L);
        shPlan.setStatus("GENERATED");
        DividendPlanDO hqPlan = new DividendPlanDO();
        hqPlan.setId(302L);
        hqPlan.setProductId(2L);
        hqPlan.setStatus("GENERATED");
        when(divMapper.selectList(any())).thenReturn(List.of(shPlan, hqPlan));
        when(navMapper.selectList(any())).thenReturn(List.of());

        DashboardService svc = new DashboardService(
                productMapper, navMapper, orderMapper, billMapper, divMapper, customerMapper, dataScopeService);

        DashboardSummaryRespVO summary = svc.getSummary();
        assertEquals(500_000L, summary.getTotalScale());
        assertEquals(100_000L, summary.getTodayPurchase());
        assertEquals(0L, summary.getTodayRedeem());
        assertEquals(1, summary.getTodoPayBills());
        assertEquals(1, summary.getTodoShareConfirm());
        assertEquals(1, summary.getTodoDividend());
        verify(orderMapper, never()).aggregateByDate(any());
        verify(billMapper, never()).aggregateByBizStatus();

        // Cross-org productId passed explicitly to custom nav trend must still be filtered out
        Map<String, Object> trend = svc.getNavTrend("custom", List.of(1L, 2L, 3L), LocalDate.now().minusDays(7), LocalDate.now(), 10);
        List<Map<String, Object>> series = (List<Map<String, Object>>) trend.get("series");
        assertEquals(1, series.size());
        assertEquals("900101", series.get(0).get("productCode"));

        assertEquals(1, svc.getNavProducts().size());
        assertEquals(1, svc.getProductDistribution().size());

        List<Map<String, Object>> pr7d = svc.getPurchaseRedeem7d();
        List<Long> purchaseVals = (List<Long>) pr7d.get(0).get("values");
        assertEquals(100_000L, purchaseVals.get(purchaseVals.size() - 1));
        verify(orderMapper, never()).aggregateByDateRange(any());

        List<Map<String, Object>> events = svc.getRecentEvents();
        assertEquals(2, events.size()); // 1 own order + 1 own bill
    }
}
