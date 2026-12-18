package com.sam.invest.dashboard.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.dashboard.dal.dataobject.AmlReportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.AmlReportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import com.sam.invest.dashboard.service.manager.AmlComplianceManager;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.mysql.BankCardVerifyLogMapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.FinLedgerBookDO;
import com.sam.invest.system.dal.mysql.FinLedgerBookMapper;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FundAnomalyAndAmlReportServiceTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, FinLedgerBookDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerFundAccountDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerFundTxnDO.class);
        TableInfoHelper.initTableInfo(assistant, BankCardVerifyLogDO.class);
        TableInfoHelper.initTableInfo(assistant, FundAccountAnomalyDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeRiskEvidenceDO.class);
        TableInfoHelper.initTableInfo(assistant, AmlReportRecordDO.class);
    }

    @Test
    void scanFundAccountAnomaliesDetectsFastInOutVerifyAbuseAndOverfreeze() {
        FundAccountAnomalyMapper anomalyMapper = mock(FundAccountAnomalyMapper.class);
        CustomerFundAccountMapper accMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        BankCardVerifyLogMapper verifyLogMapper = mock(BankCardVerifyLogMapper.class);
        FinLedgerBookMapper bookMapper = mock(FinLedgerBookMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        AlertService alertService = mock(AlertService.class);
        SerialService serialService = mock(SerialService.class);
        AmlComplianceManager complianceManager = mock(AmlComplianceManager.class);
        AmlReportService amlReportService = mock(AmlReportService.class);

        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.systemUnrestricted());
        when(serialService.dateKey(anyString())).thenAnswer(i -> i.getArgument(0) + "261218");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001", "00000002", "00000003");

        FinLedgerBookDO book = new FinLedgerBookDO();
        book.setBookCode("BOOK-SH");
        book.setOrgCode("SH_CORP");
        book.setAmlLargePersonFen(2_000_000L);
        book.setAmlLargeInstFen(5_000_000L);
        book.setAmlSplitWindowHours(24);
        book.setAmlDormantDays(90);
        when(bookMapper.selectList(any())).thenReturn(List.of(book));

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(50L);
        acc.setCustomerId(9L);
        acc.setAccountNo("FA26121800000050");
        acc.setBookCode("BOOK-SH");
        acc.setBalance(100_000L);
        acc.setFrozenBalance(150_000L); // overfreeze invariant violation!
        when(accMapper.selectList(any())).thenReturn(List.of(acc));

        CustomerDO cust = new CustomerDO();
        cust.setId(9L);
        cust.setName("高频异常测试户");
        cust.setType(0);
        when(customerMapper.selectById(9L)).thenReturn(cust);

        CustomerFundTxnDO tIn = new CustomerFundTxnDO();
        tIn.setAccountId(50L);
        tIn.setBizType("RECHARGE");
        tIn.setAmount(1_000_000L);
        tIn.setCreateTime(LocalDateTime.now().minusMinutes(30));

        CustomerFundTxnDO tOut = new CustomerFundTxnDO();
        tOut.setAccountId(50L);
        tOut.setBizType("WITHDRAW");
        tOut.setAmount(900_000L); // 90% withdrawn, 0 invest -> FAST_IN_OUT
        tOut.setCreateTime(LocalDateTime.now().minusMinutes(10));
        when(txnMapper.selectList(any())).thenReturn(List.of(tIn, tOut));

        // 3 verify failures in 24h -> FREQ_VERIFY_FAIL
        BankCardVerifyLogDO v1 = new BankCardVerifyLogDO();
        v1.setFundAccountId(50L);
        v1.setVerifyNo("YZ1");
        BankCardVerifyLogDO v2 = new BankCardVerifyLogDO();
        v2.setFundAccountId(50L);
        v2.setVerifyNo("YZ2");
        BankCardVerifyLogDO v3 = new BankCardVerifyLogDO();
        v3.setFundAccountId(50L);
        v3.setVerifyNo("YZ3");
        when(verifyLogMapper.selectList(any())).thenReturn(List.of(v1, v2, v3));

        when(complianceManager.insertAnomalyIfAbsent(any())).thenAnswer(i -> i.getArgument(0));
        AlertRecordDO alert = new AlertRecordDO();
        alert.setAlertNo("AL26121800000001");
        when(alertService.triggerAlert(anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn(alert);

        FundAnomalyServiceImpl svc = new FundAnomalyServiceImpl(
                anomalyMapper, accMapper, txnMapper, customerMapper, verifyLogMapper,
                bookMapper, dataScopeService, alertService, serialService, complianceManager, amlReportService);

        Map<String, Object> out = svc.scanFundAccountAnomalies("BOOK-SH", LocalDate.of(2026, 12, 18));

        assertEquals(3, out.get("newAnomalies"));
        ArgumentCaptor<FundAccountAnomalyDO> cap = ArgumentCaptor.forClass(FundAccountAnomalyDO.class);
        verify(complianceManager, times(3)).insertAnomalyIfAbsent(cap.capture());
        Set<String> types = cap.getAllValues().stream()
                .map(FundAccountAnomalyDO::getAnomalyType)
                .collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("FAST_IN_OUT", "FREQ_VERIFY_FAIL", "OVERFREEZE_OR_SPIKE"), types);
    }

    @Test
    void screenDailyAmlCreatesLvtr0502InstAndBlacklistStrWithReceiptValidation() {
        AmlReportRecordMapper amlMapper = mock(AmlReportRecordMapper.class);
        FundAccountAnomalyMapper anomalyMapper = mock(FundAccountAnomalyMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        CustomerFundAccountMapper accMapper = mock(CustomerFundAccountMapper.class);
        CustomerFundTxnMapper txnMapper = mock(CustomerFundTxnMapper.class);
        TradeRiskEvidenceMapper riskMapper = mock(TradeRiskEvidenceMapper.class);
        FinLedgerBookMapper bookMapper = mock(FinLedgerBookMapper.class);
        FinLedgerBookService bookService = mock(FinLedgerBookService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        SerialService serialService = mock(SerialService.class);
        AmlComplianceManager complianceManager = mock(AmlComplianceManager.class);

        when(dataScopeService.getCurrentUserScope()).thenReturn(DataScopeInfo.systemUnrestricted());
        when(serialService.dateKey("AML")).thenReturn("AML261218");
        when(serialService.nextFormatted("AML261218", 8)).thenReturn("00000001", "00000002");

        FinLedgerBookDO book = new FinLedgerBookDO();
        book.setBookCode("BOOK-HQ");
        book.setOrgCode("HQ");
        book.setLegalEntityName("汇盈通总公司");
        book.setPbocOrgCode("F1000000000001");
        book.setAmlLargePersonFen(50_000_000L);
        book.setAmlLargeInstFen(200_000_000L);
        when(bookService.getByBookCode("BOOK-HQ")).thenReturn(book);

        CustomerDO inst = new CustomerDO();
        inst.setId(21L);
        inst.setCustomerNo("C21");
        inst.setName("某信托机构");
        inst.setType(1);
        inst.setCertType(1);
        inst.setCertNo("91310000MA10000021");
        when(customerMapper.selectById(21L)).thenReturn(inst);

        CustomerFundAccountDO acc = new CustomerFundAccountDO();
        acc.setId(210L);
        acc.setAccountNo("FA210");
        when(accMapper.selectById(210L)).thenReturn(acc);

        CustomerFundTxnDO largeTxn = new CustomerFundTxnDO();
        largeTxn.setTxnNo("FT210");
        largeTxn.setCustomerId(21L);
        largeTxn.setAccountId(210L);
        largeTxn.setBizType("RECHARGE");
        largeTxn.setAmount(250_000_000L); // 250w >= 200w inst limit -> 0502
        when(txnMapper.selectList(any())).thenReturn(List.of(largeTxn));

        TradeRiskEvidenceDO hit = new TradeRiskEvidenceDO();
        hit.setEvidenceNo("EV210");
        hit.setCustomerId(21L);
        when(riskMapper.selectList(any())).thenReturn(List.of(hit));
        when(anomalyMapper.selectList(any())).thenReturn(List.of());
        when(complianceManager.saveOrReturnExistingAmlReport(any())).thenAnswer(i -> i.getArgument(0));

        AmlReportServiceImpl svc = new AmlReportServiceImpl(
                amlMapper, anomalyMapper, customerMapper, accMapper, txnMapper,
                riskMapper, bookMapper, bookService, dataScopeService, serialService, complianceManager);

        Map<String, Object> res = svc.screenDailyAml(
                LocalDate.of(2026, 12, 18), "BOOK-HQ", null, null, "compliance_ops");

        assertEquals(1, res.get("largeValueCreated"));
        assertEquals(1, res.get("suspiciousCreated"));

        ArgumentCaptor<AmlReportRecordDO> cap = ArgumentCaptor.forClass(AmlReportRecordDO.class);
        verify(complianceManager, times(2)).saveOrReturnExistingAmlReport(cap.capture());
        List<AmlReportRecordDO> created = cap.getAllValues();
        assertEquals("0502", created.get(0).getFeatureCode());
        assertNotNull(created.get(0).getXmlContent());
        assertEquals("ST_AML_HIT", created.get(1).getFeatureCode());

        when(amlMapper.selectById(99L)).thenReturn(created.get(0));
        assertThrows(ServiceException.class, () -> svc.markSubmitted(99L, "  ", "compliance_ops"));
    }
}
