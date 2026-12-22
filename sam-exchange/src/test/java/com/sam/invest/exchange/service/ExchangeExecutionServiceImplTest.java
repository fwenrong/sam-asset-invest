package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.exchange.broker.BrokerOrderGateway;
import com.sam.invest.exchange.broker.MockBrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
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
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeExecutionServiceImplTest {

    @BeforeAll
    static void initMyBatisLambdaCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ExchangeOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangePositionDO.class);
        TableInfoHelper.initTableInfo(assistant, ExchangeExecutionDO.class);
    }

    @Test
    void gatewayDisconnectAndReconnectSyncsPendingNewOrder() {
        MockBrokerOrderGateway gateway = new MockBrokerOrderGateway();
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeExecutionMapper execMapper = mock(ExchangeExecutionMapper.class);
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeManager manager = mock(ExchangeManager.class);

        ExchangeOrderDO pending = new ExchangeOrderDO();
        pending.setId(1L);
        pending.setOrderNo("EO26122100000001");
        pending.setStatus("PENDING_NEW");

        gateway.disconnect();
        assertFalse(gateway.getStatus().connected());
        BrokerOrderGateway.SubmitResult downRes = gateway.submitOrder(pending);
        assertFalse(downRes.accepted());
        assertEquals("GATEWAY_DISCONNECTED", downRes.rejectReason());

        when(orderMapper.selectList(any())).thenReturn(List.of(pending));
        when(orderMapper.selectOne(any())).thenReturn(pending);

        ExchangeExecutionServiceImpl svc = new ExchangeExecutionServiceImpl(
                gateway, orderMapper, execMapper, secMapper, manager);
        BrokerOrderGateway.GatewayStatus status = svc.reconnectAndSync();

        assertTrue(status.connected());
        assertEquals(1L, status.reconnectCount());
        verify(manager).markOrderBrokerAckAtomically(eq(1L), eq("MOCK_STEP"), any(), any(), any());
    }

    @Test
    void executionReportIdempotentAndPartialToFilledReleasesExcessFrozenCash() {
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeMarketSessionMapper sessMapper = mock(ExchangeMarketSessionMapper.class);
        ExchangeQuoteSnapshotMapper quoteMapper = mock(ExchangeQuoteSnapshotMapper.class);
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeExecutionMapper execMapper = mock(ExchangeExecutionMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);

        ExchangeManager manager = new ExchangeManager(
                secMapper, shMapper, sessMapper, quoteMapper, posMapper,
                mock(ExchangePositionLotMapper.class), orderMapper, execMapper,
                mock(ExchangeClearingReconMapper.class), mock(ExchangeCorporateActionMapper.class),
                mock(ExchangeEtfPcfMapper.class), mock(ExchangeSpecialOrderMapper.class),
                new ExchangeFeeCalculator(), fundService);

        ExchangeOrderDO order = new ExchangeOrderDO();
        order.setId(201L);
        order.setOrderNo("EO26122100000201");
        order.setBrokerOrderId("BRK100201");
        order.setCustomerId(1L);
        order.setShareholderId(10L);
        order.setFundAccountId(501L);
        order.setExchange("SSE");
        order.setSecurityId(2L);
        order.setSecurityCode("600036");
        order.setSide("BUY");
        order.setPrice(new BigDecimal("15.20"));
        order.setQty(200L);
        order.setFilledQty(0L);
        order.setFilledAmountFen(0L);
        order.setFrozenAmountFen(304000L); // 200 * 15.20 = 3040.00 yuan
        order.setFrozenQty(0L);
        order.setStatus("NEW");

        ExchangeSecurityDO sec = new ExchangeSecurityDO();
        sec.setId(2L);
        sec.setSettlementCycle(1);
        when(secMapper.selectById(2L)).thenReturn(sec);
        when(orderMapper.selectById(201L)).thenReturn(order);
        when(orderMapper.selectForUpdate(201L)).thenReturn(order);

        AtomicReference<ExchangeExecutionDO> firstExecRef = new AtomicReference<>();
        when(execMapper.selectOne(any())).thenAnswer(inv -> firstExecRef.get());

        ExchangeExecutionServiceImpl svc = new ExchangeExecutionServiceImpl(
                new MockBrokerOrderGateway(), orderMapper, execMapper, secMapper, manager);

        // 1. First partial fill: 100 @ 15.00 = 150000 fen
        ExchangeExecutionReportReqVO fill1 = new ExchangeExecutionReportReqVO();
        fill1.setOrderId(201L);
        fill1.setBrokerOrderId("BRK100201");
        fill1.setExecId("EX-001");
        fill1.setExecType("TRADE");
        fill1.setExecPrice(new BigDecimal("15.00"));
        fill1.setExecQty(100L);
        fill1.setExecTime(LocalDateTime.now());

        ExchangeExecutionDO res1 = svc.onExecutionReport(fill1);
        assertEquals(150000L, res1.getExecAmountFen());
        verify(fundService).deductFrozenForPurchase(501L, 150000L, "EO26122100000201", "EX-001");
        verify(fundService, never()).unfreezeForPurchase(any(), any(), any(), any());

        // 2. Duplicate replay of EX-001 -> idempotent return, no extra deduction
        firstExecRef.set(res1);
        ExchangeExecutionDO dup = svc.onExecutionReport(fill1);
        assertNotNull(dup);
        verify(fundService, times(1)).deductFrozenForPurchase(501L, 150000L, "EO26122100000201", "EX-001");

        // 3. Second fill completes order: 100 @ 15.10 = 151000 fen -> excess 3000 fen unfrozen
        firstExecRef.set(null);
        order.setFilledQty(100L);
        order.setFilledAmountFen(150000L);
        order.setFrozenAmountFen(154000L);
        order.setStatus("PART_FILLED");

        ExchangeExecutionReportReqVO fill2 = new ExchangeExecutionReportReqVO();
        fill2.setOrderId(201L);
        fill2.setBrokerOrderId("BRK100201");
        fill2.setExecId("EX-002");
        fill2.setExecType("TRADE");
        fill2.setExecPrice(new BigDecimal("15.10"));
        fill2.setExecQty(100L);
        fill2.setExecTime(LocalDateTime.now());

        svc.onExecutionReport(fill2);
        verify(fundService).deductFrozenForPurchase(501L, 151000L, "EO26122100000201", "EX-002");
        verify(fundService).unfreezeForPurchase(501L, 3000L, "EO26122100000201", "场内全成释放多余冻结资金");
    }

    @Test
    void outOfOrderTradeAfterCancelTransitionsToPartCanceled() {
        ExchangeSecurityMapper secMapper = mock(ExchangeSecurityMapper.class);
        ExchangeShareholderAccountMapper shMapper = mock(ExchangeShareholderAccountMapper.class);
        ExchangeMarketSessionMapper sessMapper = mock(ExchangeMarketSessionMapper.class);
        ExchangeQuoteSnapshotMapper quoteMapper = mock(ExchangeQuoteSnapshotMapper.class);
        ExchangePositionMapper posMapper = mock(ExchangePositionMapper.class);
        ExchangeOrderMapper orderMapper = mock(ExchangeOrderMapper.class);
        ExchangeExecutionMapper execMapper = mock(ExchangeExecutionMapper.class);
        CustomerFundAccountService fundService = mock(CustomerFundAccountService.class);

        ExchangeManager manager = new ExchangeManager(
                secMapper, shMapper, sessMapper, quoteMapper, posMapper,
                mock(ExchangePositionLotMapper.class), orderMapper, execMapper,
                mock(ExchangeClearingReconMapper.class), mock(ExchangeCorporateActionMapper.class),
                mock(ExchangeEtfPcfMapper.class), mock(ExchangeSpecialOrderMapper.class),
                new ExchangeFeeCalculator(), fundService);

        ExchangeOrderDO canceledOrder = new ExchangeOrderDO();
        canceledOrder.setId(301L);
        canceledOrder.setOrderNo("EO26122100000301");
        canceledOrder.setBrokerOrderId("BRK100301");
        canceledOrder.setCustomerId(1L);
        canceledOrder.setShareholderId(10L);
        canceledOrder.setFundAccountId(501L);
        canceledOrder.setExchange("SSE");
        canceledOrder.setSecurityCode("600036");
        canceledOrder.setSide("BUY");
        canceledOrder.setPrice(new BigDecimal("15.20"));
        canceledOrder.setQty(200L);
        canceledOrder.setFilledQty(0L);
        canceledOrder.setFilledAmountFen(0L);
        canceledOrder.setFrozenAmountFen(0L);
        canceledOrder.setStatus("CANCELED");

        when(orderMapper.selectById(301L)).thenReturn(canceledOrder);
        when(orderMapper.selectForUpdate(301L)).thenReturn(canceledOrder);
        when(execMapper.selectOne(any())).thenReturn(null);

        ExchangeExecutionServiceImpl svc = new ExchangeExecutionServiceImpl(
                new MockBrokerOrderGateway(), orderMapper, execMapper, secMapper, manager);

        ExchangeExecutionReportReqVO lateTrade = new ExchangeExecutionReportReqVO();
        lateTrade.setOrderId(301L);
        lateTrade.setBrokerOrderId("BRK100301");
        lateTrade.setExecId("EX-LATE-1");
        lateTrade.setExecType("TRADE");
        lateTrade.setExecPrice(new BigDecimal("15.00"));
        lateTrade.setExecQty(100L);
        lateTrade.setExecTime(LocalDateTime.now());

        ExchangeExecutionDO exec = svc.onExecutionReport(lateTrade);
        assertEquals(100L, exec.getExecQty());
        verify(orderMapper).update(eq(null), any());
    }
}
