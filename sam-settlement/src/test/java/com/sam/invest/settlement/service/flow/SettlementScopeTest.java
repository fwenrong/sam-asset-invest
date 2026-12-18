package com.sam.invest.settlement.service.flow;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.settlement.service.manager.BankFlowManager;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.trade.service.TradeOrderService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SettlementScopeTest {

    @Test
    void manualMatchAndResolveRejectCrossBookOrOppositeDirectionBills() {
        BankTransactionMapper txnMapper = mock(BankTransactionMapper.class);
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        BankFlowManager flowManager = mock(BankFlowManager.class);

        BankTransactionDO shTxn = new BankTransactionDO();
        shTxn.setId(1L);
        shTxn.setStatus("UNMATCHED");
        shTxn.setAmount(100_000L);
        shTxn.setBookCode("BOOK-SH");
        when(txnMapper.selectById(1L)).thenReturn(shTxn);

        SettlementBillDO hqBill = new SettlementBillDO();
        hqBill.setId(2L);
        hqBill.setBizType(1);
        hqBill.setStatus("TRANSFERRED");
        hqBill.setAmount(100_000L);
        hqBill.setOrgCode("HQ");
        hqBill.setBookCode("BOOK-HQ");
        when(billMapper.selectById(2L)).thenReturn(hqBill);
        doThrow(new ServiceException(1002006001, "禁止跨账套操作")).when(dataScopeService).checkOrg("HQ");

        BankTransactionServiceImpl txnSvc = new BankTransactionServiceImpl(
                txnMapper, billMapper, mock(TradeOrderService.class), flowManager, dataScopeService);
        assertThrows(ServiceException.class, () -> txnSvc.manualMatch(1L, 2L));
        verify(flowManager, never()).manualMatchAtomically(any(), any(), any());

        BankStatementReconcileMapper recMapper = mock(BankStatementReconcileMapper.class);
        BankStatementReconcileDO rec = new BankStatementReconcileDO();
        rec.setId(10L);
        rec.setResolved(0);
        rec.setDirection(0); // inflow
        rec.setBankAmount(100_000L);
        when(recMapper.selectById(10L)).thenReturn(rec);

        BankReconcileServiceImpl recSvc = new BankReconcileServiceImpl(
                recMapper, billMapper, mock(SerialService.class),
                mock(ApprovalPolicyChecker.class), dataScopeService, flowManager);
        assertThrows(ServiceException.class, () -> recSvc.resolve(10L, 2L, "try cross-org", "sh_ops"));
        verify(flowManager, never()).resolveAtomically(any(), any(), any(), any());

        // Direction mismatch in resolveAtomically must fail before flipping status
        BankFlowManager realFlowManager = new BankFlowManager(
                txnMapper, recMapper, mock(com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper.class),
                billMapper, mock(org.springframework.beans.factory.ObjectProvider.class),
                mock(org.springframework.beans.factory.ObjectProvider.class));
        ServiceException dirEx = assertThrows(ServiceException.class,
                () -> realFlowManager.resolveAtomically(rec, 2L, "mismatch", "admin"));
        assertEquals(400, dirEx.getCode());
    }
}
