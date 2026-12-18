package com.sam.invest.ta.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.service.FinVoucherService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.system.service.approval.ApprovalPolicyChecker;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.service.manager.TaManager;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.FundSwitchService;
import com.sam.invest.trade.service.TradeOrderService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaFeeAccrualTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, ProductFeeAccrualDO.class);
    }

    @Test
    void accrueProductFeesUsesHistoricalSnapshotComputesClassCSalesFeeAndPostsBookVoucher() {
        TaConfirmMapper confirmMapper = mock(TaConfirmMapper.class);
        ShareLedgerEntryMapper ledgerMapper = mock(ShareLedgerEntryMapper.class);
        HugeRedeemDecisionMapper hugeMapper = mock(HugeRedeemDecisionMapper.class);
        MoneyFundAccrualMapper mfMapper = mock(MoneyFundAccrualMapper.class);
        ProductFeeAccrualMapper feeMapper = mock(ProductFeeAccrualMapper.class);
        ProductNavCorrectionMapper navCorrMapper = mock(ProductNavCorrectionMapper.class);
        TradeOrderService orderService = mock(TradeOrderService.class);
        FundSwitchService switchService = mock(FundSwitchService.class);
        ProductService productService = mock(ProductService.class);
        HoldingService holdingService = mock(HoldingService.class);
        CustomerService customerService = mock(CustomerService.class);
        SettlementService settlementService = mock(SettlementService.class);
        FeeCalculator feeCalculator = new FeeCalculator();
        SerialService serialService = mock(SerialService.class);
        TradeCalendarService calendarService = mock(TradeCalendarService.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        ApprovalPolicyChecker approvalChecker = mock(ApprovalPolicyChecker.class);
        TaManager taManager = mock(TaManager.class);
        FinVoucherService finVoucherService = mock(FinVoucherService.class);

        LocalDate pastDate = LocalDate.now().minusDays(3);
        ProductDO prodC = new ProductDO();
        prodC.setId(8L);
        prodC.setProductCode("960008");
        prodC.setName("沪上货基C");
        prodC.setShareClass("C");
        prodC.setStatus(0);
        prodC.setOrgCode("SH_CORP");
        prodC.setBookCode("BOOK-SH");
        prodC.setFeeManagement(new BigDecimal("0.0146"));   // 1.46% -> 4/10000 per day
        prodC.setFeeCustodian(new BigDecimal("0.00365"));   // 0.365% -> 1/10000 per day
        prodC.setFeeSalesService(new BigDecimal("0.0073")); // 0.73% -> 2/10000 per day

        when(productService.listActiveProducts()).thenReturn(List.of(prodC));
        when(holdingService.hasProductSnapshot(8L, pastDate)).thenReturn(true);
        // Historical snapshot = 1,000,000 shares @ nav 1.00 = 100,000,000 fen AUM; current total shares intentionally 0
        when(holdingService.sumProductSnapshotShares(8L, pastDate)).thenReturn(new BigDecimal("1000000.00"));
        when(holdingService.sumProductTotalShares(8L)).thenReturn(BigDecimal.ZERO);
        when(productService.getNavForApplyDate(8L, pastDate)).thenReturn(BigDecimal.ONE);
        when(taManager.insertFeeAccrualNewTx(any())).thenReturn(true);

        TaServiceImpl taService = new TaServiceImpl(
                confirmMapper, ledgerMapper, hugeMapper, mfMapper, feeMapper, navCorrMapper,
                orderService, switchService, productService, holdingService, customerService,
                settlementService, feeCalculator, serialService, calendarService,
                dataScopeService, approvalChecker, taManager);
        ReflectionTestUtils.setField(taService, "finVoucherService", finVoucherService);

        Map<String, Object> res = taService.accrueProductFees(pastDate, null, "ta_ops");

        assertEquals(1, res.get("accruedCount"));
        assertEquals(1, res.get("snapshotUsedCount"));
        // AUM = 100,000,000 fen -> mgmt = 4000, custodian = 1000, sales = 2000 => total = 7000
        assertEquals(4000L, res.get("totalMgmtFeeFen"));
        assertEquals(1000L, res.get("totalCustodianFeeFen"));
        assertEquals(2000L, res.get("totalSalesServiceFeeFen"));
        assertEquals(7000L, res.get("totalFeeFen"));

        ArgumentCaptor<ProductFeeAccrualDO> recCap = ArgumentCaptor.forClass(ProductFeeAccrualDO.class);
        verify(taManager).insertFeeAccrualNewTx(recCap.capture());
        assertEquals("BOOK-SH", recCap.getValue().getBookCode());
        assertEquals(2000L, recCap.getValue().getSalesServiceFeeFen());

        verify(finVoucherService).postFeeAccrualVoucher(
                eq("BOOK-SH"), eq("SH_CORP"), eq(pastDate), eq(8L), eq("960008"), eq(7000L), eq("ta_ops"));
        verify(holdingService, never()).sumProductTotalShares(8L);
    }

    @Test
    void settleProductFeesGeneratesDistinctBatchNosAcrossSamePeriodReRuns() {
        ProductFeeAccrualMapper feeMapper = mock(ProductFeeAccrualMapper.class);
        ProductService productService = mock(ProductService.class);
        SettlementService settlementService = mock(SettlementService.class);
        SerialService serialService = mock(SerialService.class);
        TaManager taManager = mock(TaManager.class);

        when(serialService.dateKey("PF")).thenReturn("PF261219");
        when(serialService.nextFormatted("PF261219", 6)).thenReturn("000001", "000002");

        ProductDO prod = new ProductDO();
        prod.setId(8L);
        prod.setProductCode("960008");
        prod.setOrgCode("SH_CORP");
        prod.setManager("汇盈资管");
        prod.setCustodian("工商银行");
        when(productService.getValidProduct(8L)).thenReturn(prod);

        ProductFeeAccrualDO row = new ProductFeeAccrualDO();
        row.setId(1L);
        row.setProductId(8L);
        row.setAccrualDate(LocalDate.of(2026, 5, 10));
        row.setTotalFeeFen(5000L);
        when(feeMapper.selectList(any())).thenReturn(List.of(row));

        when(settlementService.createProductFeePayoutBill(
                any(), any(), any(), any(), any(), anyString(), any(), any(), any()))
                .thenAnswer(inv -> {
                    SettlementBillDO bill = new SettlementBillDO();
                    bill.setId(100L);
                    bill.setBillNo("FK-" + inv.getArgument(5));
                    return bill;
                });
        when(taManager.bindFeeSettlementBillAtomically(any(), anyString(), anyString())).thenReturn(1);

        TaServiceImpl taService = new TaServiceImpl(
                mock(TaConfirmMapper.class), mock(ShareLedgerEntryMapper.class), mock(HugeRedeemDecisionMapper.class),
                mock(MoneyFundAccrualMapper.class), feeMapper, mock(ProductNavCorrectionMapper.class),
                mock(TradeOrderService.class), mock(FundSwitchService.class), productService,
                mock(HoldingService.class), mock(CustomerService.class), settlementService,
                new FeeCalculator(), serialService, mock(TradeCalendarService.class),
                mock(DataScopeService.class), mock(ApprovalPolicyChecker.class), taManager);

        Map<String, Object> first = taService.settleProductFees(8L, "MONTH", "2026-05", null, null, "ta_ops");
        Map<String, Object> second = taService.settleProductFees(8L, "MONTH", "2026-05", null, null, "ta_ops");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bills1 = (List<Map<String, Object>>) first.get("bills");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bills2 = (List<Map<String, Object>>) second.get("bills");
        assertNotEquals(bills1.get(0).get("feeBatchNo"), bills2.get(0).get("feeBatchNo"));
    }
}
