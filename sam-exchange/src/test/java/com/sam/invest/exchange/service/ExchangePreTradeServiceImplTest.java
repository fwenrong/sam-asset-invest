package com.sam.invest.exchange.service;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.exchange.broker.MockBrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePreTradeCheckRespVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeShareholderAccountDO;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeQuoteSnapshotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.quote.MockMarketQuoteAdapter;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import com.sam.invest.trade.service.RiskControlService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangePreTradeServiceImplTest {

    @Test
    void quoteRefreshGeneratesValidFiveLevelOrderBook() {
        ExchangeQuoteSnapshotMapper quoteMapper = mock(ExchangeQuoteSnapshotMapper.class);
        ExchangeSecurityMapper securityMapper = mock(ExchangeSecurityMapper.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        MockMarketQuoteAdapter adapter = new MockMarketQuoteAdapter();

        ExchangeSecurityDO sec = buildSecurity(1L, "SSE", "600519", new BigDecimal("1520.00"), new BigDecimal("0.0200"));
        when(securityMapper.selectById(1L)).thenReturn(sec);
        when(quoteMapper.selectOne(any())).thenReturn(null);
        when(manager.saveQuoteSnapshotAtomically(any())).thenAnswer(inv -> inv.getArgument(0));

        ExchangeQuoteServiceImpl quoteService = new ExchangeQuoteServiceImpl(
                quoteMapper, securityMapper, adapter, manager);
        ExchangeQuoteSnapshotDO snap = quoteService.refreshQuote(1L);

        assertNotNull(snap.getLastPrice());
        assertTrue(snap.getLastPrice().compareTo(snap.getLowerLimit()) >= 0);
        assertTrue(snap.getLastPrice().compareTo(snap.getUpperLimit()) <= 0);
        assertTrue(snap.getBid1Price().compareTo(snap.getBid2Price()) >= 0);
        assertTrue(snap.getBid2Price().compareTo(snap.getBid5Price()) >= 0);
        assertTrue(snap.getAsk1Price().compareTo(snap.getAsk2Price()) <= 0);
        assertTrue(snap.getAsk2Price().compareTo(snap.getAsk5Price()) <= 0);
        assertTrue(snap.getAsk1Price().compareTo(snap.getBid1Price()) > 0);
    }

    @Test
    void preCheckRejectsPriceCageAndWashTradeAndBlacklist() {
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeRuleService ruleService = mock(ExchangeRuleService.class);
        ExchangeQuoteService quoteService = mock(ExchangeQuoteService.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        CustomerService customerService = mock(CustomerService.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);
        RiskControlService riskService = mock(RiskControlService.class);
        SerialService serialService = mock(SerialService.class);

        setupCommonMocks(secMapper, shMapper, ruleService, quoteService, customerService, fundService, riskService);

        // 1. Price cage violation: ask1 = 15.20, cage = 2% -> max 15.50; order price = 16.00
        ExchangeOrderReqVO req = buildOrderReq("BUY", new BigDecimal("16.00"), 100L);
        when(orderMapper.selectList(any())).thenReturn(List.of());

        ExchangePreTradeServiceImpl svc = new ExchangePreTradeServiceImpl(
                posMapper, orderMapper, secMapper, shMapper, ruleService, quoteService,
                manager, customerService, fundService, riskService, serialService, new MockBrokerOrderGateway());

        ExchangePreTradeCheckRespVO cageResp = svc.preCheckOrder(req);
        assertFalse(cageResp.isPassed());
        assertTrue(cageResp.getReasons().stream().anyMatch(r -> r.contains("价格笼子")));

        // 2. Wash trade violation: active SELL at 15.10 while submitting BUY at 15.25
        ExchangeOrderDO oppositeSell = new ExchangeOrderDO();
        oppositeSell.setSide("SELL");
        oppositeSell.setOrderType("LIMIT");
        oppositeSell.setPrice(new BigDecimal("15.10"));
        when(orderMapper.selectList(any())).thenReturn(List.of(oppositeSell));

        ExchangeOrderReqVO washReq = buildOrderReq("BUY", new BigDecimal("15.25"), 100L);
        ExchangePreTradeCheckRespVO washResp = svc.preCheckOrder(washReq);
        assertFalse(washResp.isPassed());
        assertTrue(washResp.isWashTradeHit());

        ServiceException washEx = assertThrows(ServiceException.class, () -> svc.submitOrder(washReq));
        assertEquals(ErrorCodeConstants.WASH_TRADE_BLOCKED.getCode(), washEx.getCode());

        // 3. Compliance blacklist interception
        when(orderMapper.selectList(any())).thenReturn(List.of());
        RiskBlacklistDO bl = new RiskBlacklistDO();
        bl.setReason("反洗钱高风险拦截");
        when(riskService.findActiveBlacklistHit(any(), any())).thenReturn(bl);

        ExchangePreTradeCheckRespVO blResp = svc.preCheckOrder(washReq);
        assertFalse(blResp.isPassed());
        assertTrue(blResp.isBlacklistHit());

        ServiceException blEx = assertThrows(ServiceException.class, () -> svc.submitOrder(washReq));
        assertEquals(ErrorCodeConstants.BLACKLIST_BLOCKED.getCode(), blEx.getCode());
    }

    @Test
    void submitBuyFreezesCashAndSellRespectsTPlus1AndCancelUnfreezes() {
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeRuleService ruleService = mock(ExchangeRuleService.class);
        ExchangeQuoteService quoteService = mock(ExchangeQuoteService.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        CustomerService customerService = mock(CustomerService.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);
        RiskControlService riskService = mock(RiskControlService.class);
        SerialService serialService = mock(SerialService.class);

        setupCommonMocks(secMapper, shMapper, ruleService, quoteService, customerService, fundService, riskService);
        when(orderMapper.selectList(any())).thenReturn(List.of());
        when(serialService.dateKey("EO")).thenReturn("EO261221");
        when(serialService.nextFormatted("EO261221", 8)).thenReturn("00000001");
        when(manager.submitBuyOrderAtomically(any(), any())).thenAnswer(inv -> {
            ExchangeOrderDO o = inv.getArgument(0);
            o.setId(101L);
            o.setFundAccountId(501L);
            return o;
        });
        when(manager.submitSellOrderAtomically(any(), anyString())).thenAnswer(inv -> {
            ExchangeOrderDO o = inv.getArgument(0);
            o.setId(102L);
            return o;
        });

        ExchangePreTradeServiceImpl svc = new ExchangePreTradeServiceImpl(
                posMapper, orderMapper, secMapper, shMapper, ruleService, quoteService,
                manager, customerService, fundService, riskService, serialService, new MockBrokerOrderGateway());

        // 1. Valid BUY order -> freezes 15.20 * 100 = 1520.00 yuan = 152000 fen
        ExchangeOrderReqVO buyReq = buildOrderReq("BUY", new BigDecimal("15.20"), 100L);
        ExchangeOrderDO buyOrder = svc.submitOrder(buyReq);
        assertEquals("EO26122100000001", buyOrder.getOrderNo());
        assertEquals(152000L, buyOrder.getFrozenAmountFen());
        verify(manager).submitBuyOrderAtomically(any(ExchangeOrderDO.class), any());
        verify(riskService).recordEvidence(eq(10), any(), eq(null), eq(101L), eq("EO26122100000001"),
                any(), eq("PASS"), eq(false), eq(null), anyString(), anyString(), anyString());

        // 2. SELL blocked by T+1: total 500, available 100, todayBought 400 -> trying to sell 200 fails
        ExchangePositionDO pos = new ExchangePositionDO();
        pos.setId(1L);
        pos.setTotalQty(500L);
        pos.setAvailableQty(100L);
        pos.setTodayBoughtQty(400L);
        when(posMapper.selectOne(any())).thenReturn(pos);

        ExchangeOrderReqVO sellTooMuch = buildOrderReq("SELL", new BigDecimal("15.20"), 200L);
        ExchangePreTradeCheckRespVO sellCheck = svc.preCheckOrder(sellTooMuch);
        assertFalse(sellCheck.isPassed());
        assertTrue(sellCheck.getReasons().stream().anyMatch(r -> r.contains("T+1")));

        // 3. Valid SELL of 100 shares -> atomic position freeze
        ExchangeOrderReqVO sellOk = buildOrderReq("SELL", new BigDecimal("15.20"), 100L);
        ExchangeOrderDO sellOrder = svc.submitOrder(sellOk);
        assertEquals(100L, sellOrder.getFrozenQty());
        verify(manager).submitSellOrderAtomically(any(ExchangeOrderDO.class), anyString());

        // 4. Cancel order -> atomic unfreeze
        when(orderMapper.selectById(101L)).thenReturn(buyOrder);
        svc.cancelOrder(101L);
        verify(manager).cancelOrderAtomically(eq(buyOrder), anyString());
    }

    private void setupCommonMocks(
            ExchangeSecurityMapper secMapper,
            ExchangeShareholderAccountMapper shMapper,
            ExchangeRuleService ruleService,
            ExchangeQuoteService quoteService,
            CustomerService customerService,
            CustomerFundAccountService fundService,
            RiskControlService riskService) {
        ExchangeSecurityDO sec = buildSecurity(2L, "SSE", "600036", new BigDecimal("15.00"), new BigDecimal("0.0200"));
        when(secMapper.selectOne(any())).thenReturn(sec);

        ExchangeShareholderAccountDO sh = new ExchangeShareholderAccountDO();
        sh.setId(10L);
        sh.setCustomerId(1L);
        sh.setExchange("SSE");
        sh.setStatus(0);
        sh.setDesignatedStatus(1);
        sh.setBookCode("DEFAULT");
        when(shMapper.selectById(10L)).thenReturn(sh);

        CustomerDO cust = new CustomerDO();
        cust.setId(1L);
        cust.setName("演示机构客户");
        cust.setOrgCode("HQ");
        when(customerService.getValidCustomer(1L)).thenReturn(cust);

        CustomerFundAccountDO fund = new CustomerFundAccountDO();
        fund.setId(501L);
        fund.setBalance(10_000_000L);
        fund.setFrozenBalance(0L);
        when(fundService.getPrimaryActiveAccount(eq(1L), any())).thenReturn(fund);

        ExchangeMarketStatusRespVO statusResp = new ExchangeMarketStatusRespVO(
                "SSE", "2026-12-21", "10:00:00", true, "CONTINUOUS_AM", "上午连续竞价", true, true);
        when(ruleService.getMarketStatus(eq("SSE"), any())).thenReturn(statusResp);

        when(ruleService.validateOrderRule(any())).thenAnswer(inv -> {
            var req = (com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO) inv.getArgument(0);
            BigDecimal est = req.getPrice().multiply(BigDecimal.valueOf(req.getQuantity()));
            return new ExchangeOrderRuleCheckRespVO(true, null, new BigDecimal("16.50"), new BigDecimal("13.50"), est);
        });

        ExchangeQuoteSnapshotDO quote = new ExchangeQuoteSnapshotDO();
        quote.setExchange("SSE");
        quote.setSecurityCode("600036");
        quote.setLastPrice(new BigDecimal("15.20"));
        quote.setBid1Price(new BigDecimal("15.19"));
        quote.setAsk1Price(new BigDecimal("15.20"));
        when(quoteService.getQuote("SSE", "600036")).thenReturn(quote);

        RiskRuleVersionDO rv = new RiskRuleVersionDO();
        rv.setId(1L);
        when(riskService.getActiveRule(anyString())).thenReturn(rv);
        when(riskService.findActiveBlacklistHit(any(), any())).thenReturn(null);
    }

    private ExchangeSecurityDO buildSecurity(Long id, String exchange, String code, BigDecimal prevClose, BigDecimal cagePct) {
        ExchangeSecurityDO sec = new ExchangeSecurityDO();
        sec.setId(id);
        sec.setExchange(exchange);
        sec.setSecurityCode(code);
        sec.setSecurityName("演示证券");
        sec.setSecurityType("STOCK");
        sec.setPriceLimitPct(new BigDecimal("0.1000"));
        sec.setPriceCagePct(cagePct);
        sec.setTickSize(new BigDecimal("0.01"));
        sec.setBuyLotSize(100);
        sec.setSellLotSize(1);
        sec.setMaxSingleQty(1000000);
        sec.setPrevClose(prevClose);
        sec.setStatus(0);
        return sec;
    }

    private ExchangeOrderReqVO buildOrderReq(String side, BigDecimal price, Long qty) {
        ExchangeOrderReqVO req = new ExchangeOrderReqVO();
        req.setCustomerId(1L);
        req.setShareholderId(10L);
        req.setExchange("SSE");
        req.setSecurityCode("600036");
        req.setSide(side);
        req.setOrderType("LIMIT");
        req.setPrice(price);
        req.setQty(qty);
        return req;
    }
}
