package com.sam.invest.settlement.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.settlement.dal.dataobject.FinVoucherEntryDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.FinVoucherEntryMapper;
import com.sam.invest.settlement.service.manager.FinVoucherManager;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinVoucherAndBookIsolationTest {

    @BeforeAll
    static void initLambdaCache() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), FinVoucherEntryDO.class);
    }

    @Test
    void purchaseAndBounceVouchersAreBalancedAndBookScoped() {
        FinVoucherEntryMapper mapper = mock(FinVoucherEntryMapper.class);
        when(mapper.insert(any(FinVoucherEntryDO.class))).thenReturn(1);
        FinVoucherManager manager = new FinVoucherManager(mapper);

        SerialService serialService = mock(SerialService.class);
        when(serialService.dateKey("PZ")).thenReturn("PZ261217");
        when(serialService.nextFormatted("PZ261217", 8)).thenReturn("00000001", "00000002");

        DataScopeService dataScopeService = mock(DataScopeService.class);
        FinLedgerBookService bookService = mock(FinLedgerBookService.class);

        FinVoucherServiceImpl svc = new FinVoucherServiceImpl(
                mapper, manager, serialService, dataScopeService, bookService);

        SettlementBillDO bill = new SettlementBillDO();
        bill.setBillNo("SG26121700000001");
        bill.setOrderNo("ORD26121700000001");
        bill.setBookCode("BOOK-SH");
        bill.setOrgCode("SH_CORP");
        bill.setProductId(9L);
        bill.setCustomerId(12L);
        bill.setAmount(1_250_000L);

        svc.postPurchaseArrivalVoucher(bill, "sh_ops");
        svc.postBounceReversalVoucher(bill, "TPR26121700000001", "settle_ops");

        ArgumentCaptor<FinVoucherEntryDO> cap = ArgumentCaptor.forClass(FinVoucherEntryDO.class);
        verify(mapper, org.mockito.Mockito.times(4)).insert(cap.capture());
        List<FinVoucherEntryDO> entries = cap.getAllValues();

        long sumD = entries.stream().filter(e -> "D".equals(e.getDcFlag())).mapToLong(FinVoucherEntryDO::getAmount).sum();
        long sumC = entries.stream().filter(e -> "C".equals(e.getDcFlag())).mapToLong(FinVoucherEntryDO::getAmount).sum();
        assertEquals(sumD, sumC);
        assertEquals(2_500_000L, sumD);
        assertTrue(entries.stream().allMatch(e -> "BOOK-SH".equals(e.getBookCode())));
    }

    @Test
    void trialBalanceRejectsUnauthorizedCrossBookAccess() {
        FinVoucherEntryMapper mapper = mock(FinVoucherEntryMapper.class);
        FinVoucherManager manager = mock(FinVoucherManager.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        FinLedgerBookService bookService = mock(FinLedgerBookService.class);

        doThrow(ErrorCodeConstants.DATA_SCOPE_FORBIDDEN.exception())
                .when(dataScopeService).checkBook("BOOK-HQ");

        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.systemUnrestricted());

        FinVoucherServiceImpl svc = new FinVoucherServiceImpl(
                mapper, manager, serialService, dataScopeService, bookService);

        assertThrows(ServiceException.class,
                () -> svc.getTrialBalance("BOOK-HQ", LocalDate.now(), LocalDate.now()));
    }

    @Test
    void trialBalanceAggregatesSingleBookCleanly() {
        FinVoucherEntryMapper mapper = mock(FinVoucherEntryMapper.class);
        FinVoucherManager manager = mock(FinVoucherManager.class);
        SerialService serialService = mock(SerialService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        FinLedgerBookService bookService = mock(FinLedgerBookService.class);

        FinVoucherEntryMapper.TrialBalanceRow r1 = new FinVoucherEntryMapper.TrialBalanceRow();
        r1.setSubjectCode("100201");
        r1.setSubjectName("银行存款-募集专户");
        r1.setDebitTotal(500000L);
        r1.setCreditTotal(0L);
        r1.setEntryCount(1L);

        FinVoucherEntryMapper.TrialBalanceRow r2 = new FinVoucherEntryMapper.TrialBalanceRow();
        r2.setSubjectCode("200101");
        r2.setSubjectName("应付客户待确权申购款");
        r2.setDebitTotal(0L);
        r2.setCreditTotal(500000L);
        r2.setEntryCount(1L);

        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.systemUnrestricted());
        when(mapper.aggregateTrialBalance("BOOK-SH", null, null)).thenReturn(List.of(r1, r2));

        FinVoucherServiceImpl svc = new FinVoucherServiceImpl(
                mapper, manager, serialService, dataScopeService, bookService);

        Map<String, Object> tb = svc.getTrialBalance("BOOK-SH", null, null);
        assertEquals("BOOK-SH", tb.get("bookCode"));
        assertEquals(500000L, tb.get("totalDebitFen"));
        assertEquals(500000L, tb.get("totalCreditFen"));
        assertEquals(2L, tb.get("entryCount"));
        assertEquals(Boolean.TRUE, tb.get("balanced"));
    }
}
