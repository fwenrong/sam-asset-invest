package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeClearingReconDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionLotDO;
import com.sam.invest.exchange.dal.mysql.ExchangeClearingReconMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeCorporateActionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeEtfPcfMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeExecutionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeMarketSessionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeOrderMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionLotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangePositionMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeQuoteSnapshotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeShareholderAccountMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSpecialOrderMapper;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.service.TradeCalendarService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeClearingServiceImplTest {

    @BeforeAll
    static void initMyBatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExchangeOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangePositionDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangePositionLotDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeExecutionDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeClearingReconDO.class);
    }

    @Test
    void feeCalculatorAppliesMinFiveYuanAndSellOnlyStampDuty() {
        ExchangeFeeCalculator calc = new ExchangeFeeCalculator();

        // BUY 100 @ 10.00 = 1000 yuan -> min commission 500 fen (5.00), stamp duty 0
        ExchangeFeeCalculator.FeeBreakdown buyFee = calc.calculate("SSE", "STOCK", "BUY", new BigDecimal("10.00"), 100L);
        assertEquals(100000L, buyFee.execAmountFen());
        assertEquals(500L, buyFee.commissionFen());
        assertEquals(0L, buyFee.stampDutyFen());
        assertEquals(1L, buyFee.transferFeeFen());
        assertEquals(3L, buyFee.handlingFeeFen());
        assertEquals(2L, buyFee.secMgmtFeeFen());
        assertEquals(506L, buyFee.totalFeeFen());
        assertEquals(100506L, buyFee.netAmountFen());

        // SELL 10000 @ 10.00 = 100,000 yuan -> comm 25.00 (2500), stamp 50.00 (5000)
        ExchangeFeeCalculator.FeeBreakdown sellFee = calc.calculate("SSE", "STOCK", "SELL", new BigDecimal("10.00"), 10000L);
        assertEquals(10000000L, sellFee.execAmountFen());
        assertEquals(2500L, sellFee.commissionFen());
        assertEquals(5000L, sellFee.stampDutyFen());
        assertEquals(100L, sellFee.transferFeeFen());
        assertEquals(341L, sellFee.handlingFeeFen());
        assertEquals(200L, sellFee.secMgmtFeeFen());
        assertEquals(8141L, sellFee.totalFeeFen());
        assertEquals(9991859L, sellFee.netAmountFen());
    }

    @Test
    void fifoCostAndRealizedPnlCalculatedAccurately() {
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangePositionLotMapper lotMapper = mock(ExchangePositionLotMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeExecutionMapper execMapper = mock(ExchangeExecutionMapper.class);
        ExchangeClearingReconMapper reconMapper = mock(ExchangeClearingReconMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);
        ExchangeFeeCalculator calc = new ExchangeFeeCalculator();

        ExchangeManager manager = new ExchangeManager(
                mock(ExchangeSecurityMapper.class),
                mock(ExchangeShareholderAccountMapper.class),
                mock(ExchangeMarketSessionMapper.class),
                mock(ExchangeQuoteSnapshotMapper.class),
                posMapper, lotMapper, orderMapper, execMapper, reconMapper,
                mock(ExchangeCorporateActionMapper.class), mock(ExchangeEtfPcfMapper.class),
                mock(ExchangeSpecialOrderMapper.class), calc, fundService);

        ExchangeOrderDO sellOrder = new ExchangeOrderDO();
        sellOrder.setId(401L);
        sellOrder.setOrderNo("EO26122100000401");
        sellOrder.setBrokerOrderId("BRK100401");
        sellOrder.setCustomerId(1L);
        sellOrder.setShareholderId(10L);
        sellOrder.setFundAccountId(501L);
        sellOrder.setExchange("SSE");
        sellOrder.setSecurityCode("600036");
        sellOrder.setSide("SELL");
        sellOrder.setPrice(new BigDecimal("15.00"));
        sellOrder.setQty(150L);
        sellOrder.setFilledQty(0L);
        sellOrder.setFilledAmountFen(0L);
        sellOrder.setFrozenQty(150L);
        sellOrder.setStatus("NEW");

        ExchangePositionDO pos = new ExchangePositionDO();
        pos.setId(1L);
        pos.setCustomerId(1L);
        pos.setShareholderId(10L);
        pos.setExchange("SSE");
        pos.setSecurityCode("600036");
        pos.setTotalQty(200L);
        pos.setAvailableQty(50L);
        pos.setFrozenSellQty(150L);
        pos.setAvgCost(new BigDecimal("11.0000"));
        pos.setCostMethod("FIFO");
        pos.setRealizedPnlFen(0L);
        pos.setTotalFeeFen(0L);

        ExchangePositionLotDO lot1 = new ExchangePositionLotDO();
        lot1.setId(11L);
        lot1.setRemainQty(100L);
        lot1.setCostPrice(new BigDecimal("10.0000"));
        ExchangePositionLotDO lot2 = new ExchangePositionLotDO();
        lot2.setId(12L);
        lot2.setRemainQty(100L);
        lot2.setCostPrice(new BigDecimal("12.0000"));

        when(orderMapper.selectForUpdate(401L)).thenReturn(sellOrder);
        when(execMapper.selectOne(any())).thenReturn(null);
        when(posMapper.selectForUpdate(1L, 10L, "SSE", "600036")).thenReturn(pos);
        when(lotMapper.selectList(any())).thenReturn(List.of(lot1, lot2));

        ExchangeExecutionReportReqVO req = new ExchangeExecutionReportReqVO();
        req.setOrderId(401L);
        req.setBrokerOrderId("BRK100401");
        req.setExecId("EX-FIFO-1");
        req.setExecType("TRADE");
        req.setExecPrice(new BigDecimal("15.00"));
        req.setExecQty(150L);
        req.setExecTime(LocalDateTime.now());

        ExchangeExecutionDO exec = manager.applyExecutionAtomically(401L, req, false, "STOCK", "system");

        // Exec = 150 * 15 = 2250 yuan = 225000 fen
        // FIFO cost = 100 * 10 + 50 * 12 = 1600 yuan = 160000 fen
        // Fee = min comm 500 + stamp 113 + transfer 2 + handling 8 + secMgmt 5 = 628 fen
        // Realized PnL = 225000 - 160000 - 628 = 64372 fen
        assertEquals(225000L, exec.getExecAmountFen());
        assertEquals(628L, exec.getTotalFeeFen());
        assertEquals(64372L, exec.getRealizedPnlFen());
        verify(fundService).creditInflow(eq(1L), eq(501L), eq("EX_SELL"), eq(225000L - 628L),
                eq("EO26122100000401"), eq("EX-FIFO-1"), any());
    }

    @Test
    void eodClearingReleasesTPlusOneAndVerifiesZeroDiffRecon() {
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangePositionLotMapper lotMapper = mock(ExchangePositionLotMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeExecutionMapper execMapper = mock(ExchangeExecutionMapper.class);
        ExchangeClearingReconMapper reconMapper = mock(ExchangeClearingReconMapper.class);
        ExchangeManager manager = mock(ExchangeManager.class);
        TradeCalendarService calService = mock(TradeCalendarService.class);
        ExchangeFeeCalculator calc = new ExchangeFeeCalculator();

        LocalDate tDay = LocalDate.of(2026, 12, 21);
        when(calService.addTradingDays(tDay, 1)).thenReturn(LocalDate.of(2026, 12, 22));
        when(manager.releaseTPlusOnePositionsAtomically("SSE", "system")).thenReturn(2);

        ExchangeExecutionDO buyExec = new ExchangeExecutionDO();
        buyExec.setSide("BUY");
        buyExec.setExecAmountFen(100000L);
        buyExec.setTotalFeeFen(506L);

        ExchangeExecutionDO sellExec = new ExchangeExecutionDO();
        sellExec.setSide("SELL");
        sellExec.setExecAmountFen(150000L);
        sellExec.setTotalFeeFen(586L);

        when(execMapper.selectList(any())).thenReturn(List.of(buyExec, sellExec));
        when(orderMapper.selectCount(any())).thenReturn(2L);
        when(manager.saveClearingReconAtomically(any())).thenAnswer(inv -> inv.getArgument(0));

        ExchangeClearingServiceImpl svc = new ExchangeClearingServiceImpl(
                calc, posMapper, lotMapper, orderMapper, execMapper, reconMapper, manager, calService);

        // Net cash = 150000 - 100000 - (506 + 586) = 48908 fen = 489.08 yuan
        ExchangeClearingReconDO matched = svc.runEodClearingAndRecon(tDay, "SSE", new BigDecimal("489.08"), 2);
        assertEquals("MATCHED", matched.getReconStatus());
        assertEquals(0L, matched.getDiffFen());
        assertEquals(1, matched.getTPlusOneReleased());

        ExchangeClearingReconDO mismatch = svc.runEodClearingAndRecon(tDay, "SSE", new BigDecimal("500.00"), 2);
        assertEquals("MISMATCH", mismatch.getReconStatus());
        assertTrue(mismatch.getDiffFen() < 0);
    }
}
