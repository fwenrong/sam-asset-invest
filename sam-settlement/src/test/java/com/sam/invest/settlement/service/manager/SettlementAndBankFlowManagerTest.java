package com.sam.invest.settlement.service.manager;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBounceReversalDO;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBounceReversalMapper;
import com.sam.invest.settlement.service.BankTransactionService;
import com.sam.invest.settlement.service.FinVoucherService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.settlement.service.gateway.BankGatewayService;
import com.sam.invest.settlement.service.port.ProductFeeSettledPort;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderActionEnum;
import com.sam.invest.trade.service.TradeOrderService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettlementAndBankFlowManagerTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SettlementBillDO.class);
        TableInfoHelper.initTableInfo(assistant, BankGatewayTxnDO.class);
        TableInfoHelper.initTableInfo(assistant, BankTransactionDO.class);
        TableInfoHelper.initTableInfo(assistant, SettlementBounceReversalDO.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void crossDayCompletedPayoutBounceReversesBankFlowCustomerFundOrderAndPostsVoucher() {
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        SettlementBounceReversalMapper bounceMapper = mock(SettlementBounceReversalMapper.class);
        BankTransactionMapper bankTxnMapper = mock(BankTransactionMapper.class);
        BankGatewayTxnMapper gatewayTxnMapper = mock(BankGatewayTxnMapper.class);
        TradeOrderService tradeOrderService = mock(TradeOrderService.class);
        CustomerFundAccountService fundAccountService = mock(CustomerFundAccountService.class);
        BankTransactionService bankTxnService = mock(BankTransactionService.class);
        ObjectProvider<BankGatewayService> gwProvider = mock(ObjectProvider.class);
        ObjectProvider<ProductFeeSettledPort> feePortProvider = mock(ObjectProvider.class);
        ObjectProvider<FinVoucherService> voucherProvider = mock(ObjectProvider.class);
        FinVoucherService voucherService = mock(FinVoucherService.class);
        when(voucherProvider.getIfAvailable()).thenReturn(voucherService);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        SettlementBillDO locked = new SettlementBillDO();
        locked.setId(77L);
        locked.setBillNo("FK26121700000001");
        locked.setBizType(1);
        locked.setSourceType(0);
        locked.setOrderId(300L);
        locked.setOrderNo("SH26121700000001");
        locked.setCustomerId(10L);
        locked.setCustomerName("张三");
        locked.setProductId(5L);
        locked.setBookCode("BOOK-SH");
        locked.setOrgCode("SH_CORP");
        locked.setAmount(50_000L);
        locked.setStatus("COMPLETED");
        locked.setConfirmTime(LocalDateTime.now().minusDays(1));
        locked.setChannelTxnNo("GW26121700000001");
        when(billMapper.selectOne(any())).thenReturn(locked);
        when(billMapper.update(any(), any())).thenReturn(1);

        BankTransactionDO origFlow = new BankTransactionDO();
        origFlow.setId(88L);
        origFlow.setTxnNo("YH26121700000001");
        origFlow.setAmount(50_000L);
        origFlow.setAccountNo("622588010001");
        origFlow.setStatus("MATCHED");
        when(bankTxnMapper.selectLatestUnreversedOutflow(77L, "GW26121700000001")).thenReturn(origFlow);

        TradeOrderDO order = new TradeOrderDO();
        order.setId(300L);
        order.setFundAccountId(11L);
        order.setStatus("COMPLETED");
        when(tradeOrderService.getValidOrder(300L)).thenReturn(order);

        when(fundAccountService.reversePayoutInflow(10L, 11L, "SH26121700000001", "FK26121700000001",
                "TPR26121800000001", "收款行退票"))
                .thenReturn(new CustomerFundAccountService.BounceReversalResult(
                        true, true, "FT26121800000009", "ok"));

        SettlementManager manager = new SettlementManager(
                billMapper, bounceMapper, bankTxnMapper, gatewayTxnMapper, tradeOrderService,
                fundAccountService, bankTxnService, gwProvider, feePortProvider, voucherProvider, publisher);

        SettlementBounceReversalDO reversal = manager.bounceBillFromGatewayAtomically(
                locked, "TPR26121800000001", "icbc-direct", "收款行退票", "退票重划", "settle_ops");

        assertEquals("COMPLETED", reversal.getStatus());
        assertEquals(1, reversal.getCrossDayFlag());
        assertEquals(1, reversal.getOrderRolledBack());
        assertEquals("TP-TPR26121800000001", reversal.getReversalBankTxnNo());

        ArgumentCaptor<BankTransactionDO> flowCap = ArgumentCaptor.forClass(BankTransactionDO.class);
        verify(bankTxnMapper).insert(flowCap.capture());
        assertEquals(0, flowCap.getValue().getDirection());
        assertEquals(50_000L, flowCap.getValue().getAmount());

        verify(tradeOrderService).advanceStatus(eq(300L), eq(OrderActionEnum.PAYOUT_BOUNCE), eq("settle_ops"), anyString());
        verify(voucherService).postBounceReversalVoucher(locked, "TPR26121800000001", "settle_ops");
    }

    @SuppressWarnings("unchecked")
    @Test
    void bounceMovesBillToBounceHoldWhenCustomerBalanceInsufficientForClawback() {
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        SettlementBounceReversalMapper bounceMapper = mock(SettlementBounceReversalMapper.class);
        BankTransactionMapper bankTxnMapper = mock(BankTransactionMapper.class);
        BankGatewayTxnMapper gatewayTxnMapper = mock(BankGatewayTxnMapper.class);
        TradeOrderService tradeOrderService = mock(TradeOrderService.class);
        CustomerFundAccountService fundAccountService = mock(CustomerFundAccountService.class);
        BankTransactionService bankTxnService = mock(BankTransactionService.class);
        ObjectProvider<BankGatewayService> gwProvider = mock(ObjectProvider.class);
        ObjectProvider<ProductFeeSettledPort> feePortProvider = mock(ObjectProvider.class);
        ObjectProvider<FinVoucherService> voucherProvider = mock(ObjectProvider.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);

        SettlementBillDO locked = new SettlementBillDO();
        locked.setId(78L);
        locked.setBillNo("FK26121700000002");
        locked.setBizType(1);
        locked.setSourceType(0);
        locked.setOrderId(301L);
        locked.setOrderNo("SH26121700000002");
        locked.setCustomerId(10L);
        locked.setAmount(80_000L);
        locked.setStatus("COMPLETED");
        when(billMapper.selectOne(any())).thenReturn(locked);
        when(billMapper.update(any(), any())).thenReturn(1);

        TradeOrderDO order = new TradeOrderDO();
        order.setId(301L);
        order.setStatus("COMPLETED");
        when(tradeOrderService.getValidOrder(301L)).thenReturn(order);

        when(fundAccountService.reversePayoutInflow(any(), any(), any(), any(), any(), any()))
                .thenReturn(new CustomerFundAccountService.BounceReversalResult(true, false, null, "余额不足"));

        SettlementManager manager = new SettlementManager(
                billMapper, bounceMapper, bankTxnMapper, gatewayTxnMapper, tradeOrderService,
                fundAccountService, bankTxnService, gwProvider, feePortProvider, voucherProvider, publisher);

        SettlementBounceReversalDO reversal = manager.bounceBillFromGatewayAtomically(
                locked, "TPR26121800000002", "icbc-direct", "账号已注销退汇", "退票挂起", "settle_ops");

        assertEquals("CLAWBACK_PENDING", reversal.getStatus());
        assertEquals(0, reversal.getOrderRolledBack());
        verify(tradeOrderService, never()).advanceStatus(anyLong(), any(), anyString(), anyString());
    }

    @SuppressWarnings("unchecked")
    @Test
    void autoMatchEnforcesSameBookAndAdvancesPayoutArrival() {
        BankTransactionMapper txnMapper = mock(BankTransactionMapper.class);
        BankStatementReconcileMapper reconcileMapper = mock(BankStatementReconcileMapper.class);
        BankGatewayTxnMapper gatewayTxnMapper = mock(BankGatewayTxnMapper.class);
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        ObjectProvider<SettlementService> settlementProvider = mock(ObjectProvider.class);
        SettlementService settlementService = mock(SettlementService.class);
        when(settlementProvider.getObject()).thenReturn(settlementService);
        ObjectProvider<BankGatewayService> gwProvider = mock(ObjectProvider.class);

        BankTransactionDO txn = new BankTransactionDO();
        txn.setId(901L);
        txn.setTxnNo("YH26121800000901");
        txn.setDirection(1);
        txn.setAmount(100_000L);
        txn.setAccountNo("622500001");
        txn.setBookCode("BOOK-SH");
        txn.setStatus("UNMATCHED");

        SettlementBillDO bill = new SettlementBillDO();
        bill.setId(555L);
        bill.setBillNo("FK26121800000555");
        bill.setBookCode("BOOK-SH");
        when(billMapper.selectOne(any())).thenReturn(bill);
        when(txnMapper.update(any(), any())).thenReturn(1);

        BankFlowManager flowManager = new BankFlowManager(
                txnMapper, reconcileMapper, gatewayTxnMapper, billMapper, settlementProvider, gwProvider);

        Long id = flowManager.recordManualAndAutoMatchAtomically(txn, "settle_ops");
        assertEquals(901L, id);
        verify(settlementService).confirmPayoutArrival(555L);

        // If no matching same-book bill returned -> payout arrival not confirmed
        when(billMapper.selectOne(any())).thenReturn(null);
        BankTransactionDO crossBookTxn = new BankTransactionDO();
        crossBookTxn.setId(902L);
        crossBookTxn.setTxnNo("YH26121800000902");
        crossBookTxn.setDirection(1);
        crossBookTxn.setAmount(100_000L);
        crossBookTxn.setAccountNo("622500001");
        crossBookTxn.setBookCode("BOOK-HQ");
        flowManager.recordManualAndAutoMatchAtomically(crossBookTxn, "settle_ops");
        verify(settlementService, never()).confirmPayoutArrival(902L);
        assertThrows(ServiceException.class, () -> {
            when(txnMapper.update(any(), any())).thenReturn(0);
            when(billMapper.selectOne(any())).thenReturn(bill);
            flowManager.recordManualAndAutoMatchAtomically(txn, "settle_ops");
        });
    }

    @SuppressWarnings("unchecked")
    @Test
    void cancelPendingBillsRejectsWhenRedeemBillAlreadyCompletedOrProcessing() {
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        SettlementManager manager = new SettlementManager(
                billMapper, mock(SettlementBounceReversalMapper.class), mock(BankTransactionMapper.class),
                mock(BankGatewayTxnMapper.class), mock(TradeOrderService.class), mock(CustomerFundAccountService.class),
                mock(BankTransactionService.class), mock(ObjectProvider.class), mock(ObjectProvider.class),
                mock(ObjectProvider.class), mock(ApplicationEventPublisher.class));

        SettlementBillDO paid = new SettlementBillDO();
        paid.setId(1L);
        paid.setBillNo("FK26121900000001");
        paid.setOrderId(500L);
        paid.setBizType(1);
        paid.setStatus("COMPLETED");
        when(billMapper.selectList(any())).thenReturn(java.util.List.of(paid));

        ServiceException ex = assertThrows(ServiceException.class,
                () -> manager.cancelPendingBillsByOrderIdAtomically(500L, "TA红冲", "ta01"));
        assertEquals(409, ex.getCode());
    }
}
