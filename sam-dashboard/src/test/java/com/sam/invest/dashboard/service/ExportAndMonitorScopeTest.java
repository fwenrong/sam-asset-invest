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
import com.sam.invest.dashboard.dal.dataobject.ExportRecordDO;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import com.sam.invest.dashboard.dal.mysql.AmlReportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.ExportRecordMapper;
import com.sam.invest.dashboard.dal.mysql.FundAccountAnomalyMapper;
import com.sam.invest.dashboard.service.manager.AmlComplianceManager;
import com.sam.invest.dashboard.service.manager.ExportCenterManager;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.holding.dal.mysql.HoldingSnapshotMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.dal.mysql.ProductNavMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.BankStatementReconcileDO;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.dal.mysql.BankStatementReconcileMapper;
import com.sam.invest.settlement.dal.mysql.BankTransactionMapper;
import com.sam.invest.settlement.dal.mysql.FinVoucherEntryMapper;
import com.sam.invest.settlement.dal.mysql.SettlementBillMapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import com.sam.invest.system.dal.dataobject.ApprovalRequestDO;
import com.sam.invest.system.dal.mysql.AlertRecordMapper;
import com.sam.invest.system.dal.mysql.AlertRuleMapper;
import com.sam.invest.system.dal.mysql.ApprovalRequestMapper;
import com.sam.invest.system.service.AlertService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.FinLedgerBookService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.dal.dataobject.TradeRiskEvidenceDO;
import com.sam.invest.trade.dal.mysql.TradeOrderMapper;
import com.sam.invest.trade.dal.mysql.TradeRiskEvidenceMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExportAndMonitorScopeTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, BankStatementReconcileDO.class);
        TableInfoHelper.initTableInfo(assistant, BankGatewayTxnDO.class);
        TableInfoHelper.initTableInfo(assistant, BankTransactionDO.class);
        TableInfoHelper.initTableInfo(assistant, SettlementBillDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerDO.class);
        TableInfoHelper.initTableInfo(assistant, CustomerFundAccountDO.class);
        TableInfoHelper.initTableInfo(assistant, HoldingDO.class);
        TableInfoHelper.initTableInfo(assistant, HoldingSnapshotDO.class);
        TableInfoHelper.initTableInfo(assistant, ProductDO.class);
        TableInfoHelper.initTableInfo(assistant, ProductNavDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeOrderDO.class);
        TableInfoHelper.initTableInfo(assistant, TradeRiskEvidenceDO.class);
        TableInfoHelper.initTableInfo(assistant, ApprovalRequestDO.class);
        TableInfoHelper.initTableInfo(assistant, AlertRecordDO.class);
        TableInfoHelper.initTableInfo(assistant, FundAccountAnomalyDO.class);
        TableInfoHelper.initTableInfo(assistant, ExportRecordDO.class);
    }

    @Test
    void exportReconcileStatementFiltersByOrgAndBookScope() {
        BankStatementReconcileMapper reconcileMapper = mock(BankStatementReconcileMapper.class);
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        BankTransactionMapper txnMapper = mock(BankTransactionMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        SerialService serialService = mock(SerialService.class);
        ExportCenterManager exportCenterManager = mock(ExportCenterManager.class);

        DataScopeInfo shScope = DataScopeInfo.builder()
                .userId(10L).username("sh_ops").orgCode("SH_CORP").bookCode("BOOK-SH")
                .dataScope(DataScopeInfo.SCOPE_ORG).allowedBookCodes(Set.of("BOOK-SH")).build();
        when(dataScopeService.getCurrentUserScope()).thenReturn(shScope);
        when(serialService.dateKey("EX")).thenReturn("EX261219");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001");

        BankStatementReconcileDO rBillSh = new BankStatementReconcileDO();
        rBillSh.setId(1L);
        rBillSh.setBillId(101L);
        rBillSh.setBankTxnNo("BK-SH-BILL");
        rBillSh.setDirection(0);
        rBillSh.setBankAmount(100_000L);
        rBillSh.setMatchStatus("MATCHED");
        rBillSh.setResolved(1);

        BankStatementReconcileDO rBillHq = new BankStatementReconcileDO();
        rBillHq.setId(2L);
        rBillHq.setBillId(102L);
        rBillHq.setBankTxnNo("BK-HQ-BILL");
        rBillHq.setDirection(0);
        rBillHq.setBankAmount(200_000L);
        rBillHq.setMatchStatus("MATCHED");
        rBillHq.setResolved(1);

        BankStatementReconcileDO rAccSh = new BankStatementReconcileDO();
        rAccSh.setId(3L);
        rAccSh.setOurAccountNo("ACC-SH-01");
        rAccSh.setBankTxnNo("BK-SH-ACC");
        rAccSh.setDirection(1);
        rAccSh.setBankAmount(50_000L);
        rAccSh.setMatchStatus("BANK_ONLY");
        rAccSh.setResolved(0);

        BankStatementReconcileDO rUnknown = new BankStatementReconcileDO();
        rUnknown.setId(4L);
        rUnknown.setOurAccountNo("ACC-UNKNOWN");
        rUnknown.setBankTxnNo("BK-UNKNOWN");
        rUnknown.setDirection(1);
        rUnknown.setBankAmount(10_000L);
        rUnknown.setMatchStatus("BANK_ONLY");
        rUnknown.setResolved(0);

        when(reconcileMapper.selectList(any())).thenReturn(List.of(rBillSh, rBillHq, rAccSh, rUnknown));

        SettlementBillDO billSh = new SettlementBillDO();
        billSh.setId(101L);
        billSh.setOrgCode("SH_CORP");
        billSh.setBookCode("BOOK-SH");
        SettlementBillDO billHq = new SettlementBillDO();
        billHq.setId(102L);
        billHq.setOrgCode("HQ");
        billHq.setBookCode("BOOK-HQ");
        when(billMapper.selectList(any())).thenReturn(List.of(billSh, billHq));
        when(txnMapper.selectList(any())).thenReturn(List.of());

        ProductDO shProd = new ProductDO();
        shProd.setId(201L);
        shProd.setOrgCode("SH_CORP");
        shProd.setBookCode("BOOK-SH");
        shProd.setRaiseBankAccountNo("ACC-SH-01");
        when(productMapper.selectList(null)).thenReturn(List.of(shProd));

        ExportCenterService svc = new ExportCenterService(
                mock(ExportRecordMapper.class), reconcileMapper, billMapper, txnMapper,
                mock(TradeOrderMapper.class), mock(TradeRiskEvidenceMapper.class),
                mock(HoldingMapper.class), mock(HoldingSnapshotMapper.class), productMapper,
                mock(CustomerMapper.class), mock(AmlReportRecordMapper.class),
                mock(CustomerFundTxnMapper.class), mock(FinVoucherEntryMapper.class),
                mock(FinLedgerBookService.class), mock(AmlComplianceManager.class),
                dataScopeService, serialService, exportCenterManager);

        ExportCenterService.ExportFileResult res = svc.exportReconcileStatement(LocalDate.now(), null, null, "sh_ops");
        assertEquals(2, res.rowCount());
        String csv = new String(res.bytes(), StandardCharsets.UTF_8);
        assertTrue(csv.contains("BK-SH-BILL"));
        assertTrue(csv.contains("BK-SH-ACC"));
        assertFalse(csv.contains("BK-HQ-BILL"));
        assertFalse(csv.contains("BK-UNKNOWN"));
    }

    @Test
    void exportHoldingStatementEnforcesSelfOwnerProductTypeAndBookScope() {
        HoldingMapper holdingMapper = mock(HoldingMapper.class);
        HoldingSnapshotMapper snapshotMapper = mock(HoldingSnapshotMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        SerialService serialService = mock(SerialService.class);

        DataScopeInfo selfScope = DataScopeInfo.builder()
                .userId(100L).username("rm_a").orgCode("SH_CORP").bookCode("BOOK-SH")
                .dataScope(DataScopeInfo.SCOPE_SELF)
                .allowedProductTypes(Set.of(1))
                .allowedBookCodes(Set.of("BOOK-SH"))
                .build();
        when(dataScopeService.getCurrentUserScope()).thenReturn(selfScope);
        when(serialService.dateKey("EX")).thenReturn("EX261219");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000002", "00000003");

        ProductDO bondSh = new ProductDO();
        bondSh.setId(1L);
        bondSh.setProductCode("900001");
        bondSh.setName("SH Bond");
        bondSh.setType(1);
        bondSh.setOrgCode("SH_CORP");
        bondSh.setBookCode("BOOK-SH");
        bondSh.setNav(BigDecimal.ONE);

        ProductDO equitySh = new ProductDO();
        equitySh.setId(2L);
        equitySh.setProductCode("900002");
        equitySh.setName("SH Equity BlockedType");
        equitySh.setType(0);
        equitySh.setOrgCode("SH_CORP");
        equitySh.setBookCode("BOOK-SH");
        equitySh.setNav(BigDecimal.ONE);
        when(productMapper.selectList(null)).thenReturn(List.of(bondSh, equitySh));

        CustomerDO ownCust = new CustomerDO();
        ownCust.setId(11L);
        ownCust.setOrgCode("SH_CORP");
        ownCust.setOwnerUserId(100L);

        CustomerDO peerCust = new CustomerDO();
        peerCust.setId(12L);
        peerCust.setOrgCode("SH_CORP");
        peerCust.setOwnerUserId(200L);
        when(customerMapper.selectList(null)).thenReturn(List.of(ownCust, peerCust));
        when(customerMapper.selectById(12L)).thenReturn(peerCust);
        doThrow(new ServiceException(403, "forbidden")).when(dataScopeService).checkOrgAndOwner("SH_CORP", 200L);

        HoldingDO hValid = new HoldingDO();
        hValid.setCustomerId(11L);
        hValid.setProductId(1L);
        hValid.setShares(new BigDecimal("100"));
        hValid.setCostAmount(10000L);

        HoldingDO hWrongType = new HoldingDO();
        hWrongType.setCustomerId(11L);
        hWrongType.setProductId(2L);
        hWrongType.setShares(new BigDecimal("100"));
        hWrongType.setCostAmount(10000L);

        HoldingDO hOtherOwner = new HoldingDO();
        hOtherOwner.setCustomerId(12L);
        hOtherOwner.setProductId(1L);
        hOtherOwner.setShares(new BigDecimal("100"));
        hOtherOwner.setCostAmount(10000L);

        HoldingDO hMissingProd = new HoldingDO();
        hMissingProd.setCustomerId(11L);
        hMissingProd.setProductId(999L);
        hMissingProd.setShares(new BigDecimal("100"));
        hMissingProd.setCostAmount(10000L);

        when(holdingMapper.selectList(any())).thenReturn(List.of(hValid, hWrongType, hOtherOwner, hMissingProd));

        ExportCenterService svc = new ExportCenterService(
                mock(ExportRecordMapper.class), mock(BankStatementReconcileMapper.class),
                mock(SettlementBillMapper.class), mock(BankTransactionMapper.class),
                mock(TradeOrderMapper.class), mock(TradeRiskEvidenceMapper.class),
                holdingMapper, snapshotMapper, productMapper, customerMapper,
                mock(AmlReportRecordMapper.class), mock(CustomerFundTxnMapper.class),
                mock(FinVoucherEntryMapper.class), mock(FinLedgerBookService.class),
                mock(AmlComplianceManager.class), dataScopeService, serialService, mock(ExportCenterManager.class));

        ExportCenterService.ExportFileResult liveRes = svc.exportHoldingStatement(null, null, "rm_a");
        assertEquals(1, liveRes.rowCount());
        String liveCsv = new String(liveRes.bytes(), StandardCharsets.UTF_8);
        assertTrue(liveCsv.contains("900001"));
        assertFalse(liveCsv.contains("900002"));

        HoldingSnapshotDO sValid = new HoldingSnapshotDO();
        sValid.setSnapshotDate(LocalDate.now());
        sValid.setCustomerId(11L);
        sValid.setCustomerName("Own");
        sValid.setProductId(1L);
        sValid.setProductCode("900001");
        sValid.setProductName("SH Bond");
        sValid.setOrgCode("SH_CORP");
        sValid.setShares(BigDecimal.TEN);
        sValid.setAvailableShares(BigDecimal.TEN);
        sValid.setFrozenShares(BigDecimal.ZERO);
        sValid.setNav(BigDecimal.ONE);
        sValid.setCostAmount(1000L);
        sValid.setMarketValue(1000L);
        sValid.setUnrealizedProfit(0L);

        HoldingSnapshotDO sPeer = new HoldingSnapshotDO();
        sPeer.setSnapshotDate(LocalDate.now());
        sPeer.setCustomerId(12L);
        sPeer.setCustomerName("Peer");
        sPeer.setProductId(1L);
        sPeer.setProductCode("900001");
        sPeer.setProductName("SH Bond");
        sPeer.setOrgCode("SH_CORP");
        sPeer.setShares(BigDecimal.TEN);
        sPeer.setAvailableShares(BigDecimal.TEN);
        sPeer.setFrozenShares(BigDecimal.ZERO);
        sPeer.setNav(BigDecimal.ONE);
        sPeer.setCostAmount(1000L);
        sPeer.setMarketValue(1000L);
        sPeer.setUnrealizedProfit(0L);

        when(snapshotMapper.selectList(any())).thenReturn(List.of(sValid, sPeer));
        ExportCenterService.ExportFileResult snapRes = svc.exportHoldingStatement(null, LocalDate.now(), "rm_a");
        assertEquals(1, snapRes.rowCount());

        assertThrows(ServiceException.class, () -> svc.exportHoldingStatement(12L, null, "rm_a"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void intradayOverviewFiltersGatewayTxnsAndOpenReconcileDiffsByScope() {
        BankGatewayTxnMapper gwMapper = mock(BankGatewayTxnMapper.class);
        BankStatementReconcileMapper reconcileMapper = mock(BankStatementReconcileMapper.class);
        SettlementBillMapper billMapper = mock(SettlementBillMapper.class);
        BankTransactionMapper bankTxnMapper = mock(BankTransactionMapper.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        CustomerFundAccountMapper faMapper = mock(CustomerFundAccountMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);

        DataScopeInfo shScope = DataScopeInfo.builder()
                .userId(10L).username("sh_ops").orgCode("SH_CORP").bookCode("BOOK-SH")
                .dataScope(DataScopeInfo.SCOPE_ORG).allowedBookCodes(Set.of("BOOK-SH")).build();
        when(dataScopeService.getCurrentUserScope()).thenReturn(shScope);
        when(calendarService.isTradingDay(any())).thenReturn(false);

        BankGatewayTxnDO gwShBill = new BankGatewayTxnDO();
        gwShBill.setId(1L);
        gwShBill.setBizType("BILL_PAYOUT");
        gwShBill.setRefId(101L);
        gwShBill.setGatewayTxnNo("GW-SH");
        gwShBill.setStatus("PROCESSING");
        gwShBill.setCreateTime(LocalDateTime.now().minusMinutes(20));

        BankGatewayTxnDO gwHqBill = new BankGatewayTxnDO();
        gwHqBill.setId(2L);
        gwHqBill.setBizType("BILL_PAYOUT");
        gwHqBill.setRefId(102L);
        gwHqBill.setGatewayTxnNo("GW-HQ");
        gwHqBill.setStatus("PROCESSING");
        gwHqBill.setCreateTime(LocalDateTime.now().minusMinutes(20));

        BankGatewayTxnDO gwShCustFail = new BankGatewayTxnDO();
        gwShCustFail.setId(3L);
        gwShCustFail.setBizType("CUSTOMER_WITHDRAW");
        gwShCustFail.setCustomerId(11L);
        gwShCustFail.setFundAccountId(501L);
        gwShCustFail.setGatewayTxnNo("GW-CUST-SH");
        gwShCustFail.setStatus("FAILED");
        gwShCustFail.setUpdateTime(LocalDateTime.now());

        BankGatewayTxnDO gwHqCustFail = new BankGatewayTxnDO();
        gwHqCustFail.setId(4L);
        gwHqCustFail.setBizType("CUSTOMER_WITHDRAW");
        gwHqCustFail.setCustomerId(12L);
        gwHqCustFail.setFundAccountId(502L);
        gwHqCustFail.setGatewayTxnNo("GW-CUST-HQ");
        gwHqCustFail.setStatus("FAILED");
        gwHqCustFail.setUpdateTime(LocalDateTime.now());

        when(gwMapper.selectList(any()))
                .thenReturn(List.of(gwShBill, gwHqBill))
                .thenReturn(List.of(gwShCustFail, gwHqCustFail));

        BankStatementReconcileDO diffSh = new BankStatementReconcileDO();
        diffSh.setId(11L);
        diffSh.setBillId(101L);
        diffSh.setBankTxnNo("DIFF-SH");
        diffSh.setMatchStatus("BANK_ONLY");
        diffSh.setResolved(0);

        BankStatementReconcileDO diffHq = new BankStatementReconcileDO();
        diffHq.setId(12L);
        diffHq.setBillId(102L);
        diffHq.setBankTxnNo("DIFF-HQ");
        diffHq.setMatchStatus("BANK_ONLY");
        diffHq.setResolved(0);
        when(reconcileMapper.selectList(any())).thenReturn(List.of(diffSh, diffHq));

        SettlementBillDO billSh = new SettlementBillDO();
        billSh.setId(101L);
        billSh.setOrgCode("SH_CORP");
        billSh.setBookCode("BOOK-SH");
        SettlementBillDO billHq = new SettlementBillDO();
        billHq.setId(102L);
        billHq.setOrgCode("HQ");
        billHq.setBookCode("BOOK-HQ");
        when(billMapper.selectList(any())).thenReturn(List.of(billSh, billHq));
        when(bankTxnMapper.selectList(any())).thenReturn(List.of());

        CustomerDO cSh = new CustomerDO();
        cSh.setId(11L);
        cSh.setOrgCode("SH_CORP");
        CustomerDO cHq = new CustomerDO();
        cHq.setId(12L);
        cHq.setOrgCode("HQ");
        when(customerMapper.selectList(any())).thenReturn(List.of(cSh, cHq));

        CustomerFundAccountDO faSh = new CustomerFundAccountDO();
        faSh.setId(501L);
        faSh.setBookCode("BOOK-SH");
        CustomerFundAccountDO faHq = new CustomerFundAccountDO();
        faHq.setId(502L);
        faHq.setBookCode("BOOK-HQ");
        when(faMapper.selectList(any())).thenReturn(List.of(faSh, faHq));
        when(productMapper.selectList(null)).thenReturn(List.of());

        TradeOrderMapper tradeOrderMapper = mock(TradeOrderMapper.class);
        TradeRiskEvidenceMapper riskMapper = mock(TradeRiskEvidenceMapper.class);
        ApprovalRequestMapper approvalMapper = mock(ApprovalRequestMapper.class);
        AlertRecordMapper alertRecordMapper = mock(AlertRecordMapper.class);
        FundAccountAnomalyMapper anomalyMapper = mock(FundAccountAnomalyMapper.class);
        when(tradeOrderMapper.selectList(any())).thenReturn(List.of());
        when(riskMapper.selectList(any())).thenReturn(List.of());
        when(approvalMapper.selectList(any())).thenReturn(List.of());
        when(anomalyMapper.selectList(any())).thenReturn(List.of());
        when(alertRecordMapper.selectCount(any())).thenReturn(0L);

        IntradayMonitorService svc = new IntradayMonitorService(
                gwMapper, reconcileMapper, billMapper, bankTxnMapper, customerMapper, faMapper,
                tradeOrderMapper, riskMapper, productMapper, mock(ProductNavMapper.class),
                approvalMapper, mock(AlertRuleMapper.class), alertRecordMapper, anomalyMapper,
                mock(FundAnomalyService.class), mock(AlertService.class), dataScopeService, calendarService);

        Map<String, Object> overview = svc.getIntradayOverview();
        List<BankGatewayTxnDO> stuck = (List<BankGatewayTxnDO>) overview.get("stuckGatewayTxns");
        List<BankGatewayTxnDO> failed = (List<BankGatewayTxnDO>) overview.get("failedGatewayTxns");
        List<BankStatementReconcileDO> diffs = (List<BankStatementReconcileDO>) overview.get("openReconcileDiffs");
        assertEquals(1, stuck.size());
        assertEquals("GW-SH", stuck.get(0).getGatewayTxnNo());
        assertEquals(1, failed.size());
        assertEquals("GW-CUST-SH", failed.get(0).getGatewayTxnNo());
        assertEquals(1, diffs.size());
        assertEquals("DIFF-SH", diffs.get(0).getBankTxnNo());
    }
}
