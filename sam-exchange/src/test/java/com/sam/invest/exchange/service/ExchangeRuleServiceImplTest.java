package com.sam.invest.exchange.service;

import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.mysql.ExchangeMarketSessionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.service.TradeCalendarService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExchangeRuleServiceImplTest {

    @Test
    void validateOrderRuleChecksTickSizeLimitsAndLotSize() {
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeMarketSessionMapper sessMapper = mock(ExchangeMarketSessionMapper.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        CustomerService customerService = mock(CustomerService.class);
        TradeCalendarService calService = mock(TradeCalendarService.class);

        ExchangeSecurityDO etf = new ExchangeSecurityDO();
        etf.setId(3L);
        etf.setExchange("SSE");
        etf.setSecurityCode("951300");
        etf.setSecurityType("ETF");
        etf.setPriceLimitPct(new BigDecimal("0.1000"));
        etf.setTickSize(new BigDecimal("0.0010"));
        etf.setBuyLotSize(100);
        etf.setSellLotSize(1);
        etf.setMaxSingleQty(2000000);
        etf.setPrevClose(new BigDecimal("3.8420"));
        etf.setStatus(0);
        when(secMapper.selectById(3L)).thenReturn(etf);

        ExchangeRuleServiceImpl svc = new ExchangeRuleServiceImpl(
                secMapper, shMapper, sessMapper, manager, customerService, calService);

        // Valid BUY order
        ExchangeOrderRuleCheckReqVO okReq = new ExchangeOrderRuleCheckReqVO();
        okReq.setSecurityId(3L);
        okReq.setSide("BUY");
        okReq.setPrice(new BigDecimal("3.900"));
        okReq.setQuantity(200);
        ExchangeOrderRuleCheckRespVO okResp = svc.validateOrderRule(okReq);
        assertTrue(okResp.isPass());
        assertEquals(new BigDecimal("4.226"), okResp.getUpperLimitPrice());
        assertEquals(new BigDecimal("3.458"), okResp.getLowerLimitPrice());

        // Invalid lot size for BUY (150 not multiple of 100)
        okReq.setQuantity(150);
        assertFalse(svc.validateOrderRule(okReq).isPass());

        // Invalid tick size (0.0015 not multiple of 0.001)
        okReq.setQuantity(100);
        okReq.setPrice(new BigDecimal("3.9005"));
        assertFalse(svc.validateOrderRule(okReq).isPass());

        // Exceeds upper limit
        okReq.setPrice(new BigDecimal("4.227"));
        assertFalse(svc.validateOrderRule(okReq).isPass());
    }

    @Test
    void getMarketStatusHandlesCallAuctionLockAndHoliday() {
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeMarketSessionMapper sessMapper = mock(ExchangeMarketSessionMapper.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        CustomerService customerService = mock(CustomerService.class);
        TradeCalendarService calService = mock(TradeCalendarService.class);

        when(calService.isTradingDay(LocalDate.of(2026, 12, 21))).thenReturn(true);
        when(calService.isTradingDay(LocalDate.of(2026, 12, 20))).thenReturn(false);

        ExchangeMarketSessionDO lockSess = new ExchangeMarketSessionDO();
        lockSess.setExchange("SSE");
        lockSess.setSessionCode("OPEN_CALL_LOCK");
        lockSess.setSessionName("开盘集合竞价(禁撤)");
        lockSess.setStartTime("09:20:00");
        lockSess.setEndTime("09:25:00");
        lockSess.setAllowOrder(1);
        lockSess.setAllowCancel(0);
        lockSess.setEnabled(1);
        when(sessMapper.selectList(any())).thenReturn(List.of(lockSess));

        ExchangeRuleServiceImpl svc = new ExchangeRuleServiceImpl(
                secMapper, shMapper, sessMapper, manager, customerService, calService);

        ExchangeMarketStatusRespVO lockStatus = svc.getMarketStatus("SSE", LocalDateTime.of(2026, 12, 21, 9, 22, 0));
        assertTrue(lockStatus.isTradingDay());
        assertTrue(lockStatus.isAllowOrder());
        assertFalse(lockStatus.isAllowCancel());
        assertEquals("OPEN_CALL_LOCK", lockStatus.getSessionCode());

        ExchangeMarketStatusRespVO holidayStatus = svc.getMarketStatus("SSE", LocalDateTime.of(2026, 12, 20, 10, 0, 0));
        assertFalse(holidayStatus.isTradingDay());
        assertFalse(holidayStatus.isAllowOrder());
    }
}
