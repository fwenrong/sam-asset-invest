package com.sam.invest.ta.service.manager;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.dataobject.ProductNavCorrectionDO;
import com.sam.invest.ta.dal.dataobject.ShareLedgerEntryDO;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.ta.enums.ErrorCodeConstants;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import com.sam.invest.trade.enums.OrderStatusEnum;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.FundSwitchService;
import com.sam.invest.trade.service.TradeOrderService;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaManagerTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, MoneyFundAccrualDO.class);
        TableInfoHelper.initTableInfo(assistant, TaConfirmDO.class);
        TableInfoHelper.initTableInfo(assistant, ProductNavCorrectionDO.class);
        TableInfoHelper.initTableInfo(assistant, ShareLedgerEntryDO.class);
    }

    private TaManager createManager(TaConfirmMapper confirmMapper,
                                    ShareLedgerEntryMapper ledgerMapper,
                                    MoneyFundAccrualMapper mfMapper,
                                    TradeOrderService tradeOrderService,
                                    ProductService productService,
                                    HoldingService holdingService,
                                    SettlementService settlementService,
                                    CustomerFundAccountService fundAccountService,
                                    SerialService serialService) {
        return new TaManager(
                confirmMapper,
                ledgerMapper,
                mock(HugeRedeemDecisionMapper.class),
                mfMapper,
                mock(ProductFeeAccrualMapper.class),
                mock(ProductNavCorrectionMapper.class),
                tradeOrderService,
                mock(FundSwitchService.class),
                productService,
                holdingService,
                settlementService,
                mock(CustomerService.class),
                fundAccountService,
                new FeeCalculator(),
                serialService);
    }

    @Test
    void fastFullRedeemOfMoneyFundWithUnpaidYieldZerosOutBothSharesAndCostAmount() {
        TaConfirmMapper confirmMapper = mock(TaConfirmMapper.class);
        ShareLedgerEntryMapper ledgerMapper = mock(ShareLedgerEntryMapper.class);
        MoneyFundAccrualMapper mfMapper = mock(MoneyFundAccrualMapper.class);
        TradeOrderService tradeOrderService = mock(TradeOrderService.class);
        ProductService productService = mock(ProductService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SettlementService settlementService = mock(SettlementService.class);
        CustomerFundAccountService fundAccountService = mock(CustomerFundAccountService.class);
        SerialService serialService = mock(SerialService.class);

        when(serialService.dateKey(anyString())).thenAnswer(i -> i.getArgument(0) + "261219");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000001");

        HoldingDO holding = new HoldingDO();
        holding.setCustomerId(1L);
        holding.setProductId(30L);
        holding.setShares(new BigDecimal("1000.00"));
        holding.setFrozenShares(BigDecimal.ZERO);
        holding.setCostAmount(100_000L);
        holding.setUnpaidYield(new BigDecimal("3.50"));
        when(holdingService.lockOrCreateHolding(1L, 30L)).thenReturn(holding);

        // Simulate real applyDelta side effects on locked HoldingDO
        doAnswer(inv -> {
            HoldingDO h = inv.getArgument(0);
            BigDecimal ds = inv.getArgument(1);
            Long dc = inv.getArgument(2);
            h.setShares(h.getShares().add(ds));
            h.setCostAmount(h.getCostAmount() + dc);
            return null;
        }).when(holdingService).applyDelta(any(HoldingDO.class), any(BigDecimal.class), anyLong());

        ProductDO mfProd = new ProductDO();
        mfProd.setId(30L);
        mfProd.setProductCode("940001");
        mfProd.setName("货币基金A");
        mfProd.setType(ProductDO.TYPE_MONEY);
        mfProd.setProfit10k(new BigDecimal("1.5000"));

        TradeOrderDO order = new TradeOrderDO();
        order.setId(201L);
        order.setOrderNo("SH26121900000201");
        order.setCustomerId(1L);
        order.setCustomerName("张伟明");

        TaManager manager = createManager(confirmMapper, ledgerMapper, mfMapper,
                tradeOrderService, productService, holdingService, settlementService, fundAccountService, serialService);

        manager.executeFastRedeemAtomically(order, mfProd, 10L, new BigDecimal("1000.00"),
                BigDecimal.ONE, 100_000L, LocalDate.of(2026, 12, 19), "TA26121900000001");

        assertEquals(0, holding.getShares().compareTo(BigDecimal.ZERO));
        assertEquals(0L, holding.getCostAmount(), "全额赎回结转未付收益后 costAmount 必须归零");
        TradeHoldingPort.RedeemFeeEstimate unused = null;
    }

    @Test
    void confirmRedeemByAmountRejectsWhenLowerOfficialNavEncroachesOnOtherOrdersFrozenShares() {
        TaConfirmMapper confirmMapper = mock(TaConfirmMapper.class);
        ShareLedgerEntryMapper ledgerMapper = mock(ShareLedgerEntryMapper.class);
        MoneyFundAccrualMapper mfMapper = mock(MoneyFundAccrualMapper.class);
        TradeOrderService tradeOrderService = mock(TradeOrderService.class);
        ProductService productService = mock(ProductService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SettlementService settlementService = mock(SettlementService.class);
        CustomerFundAccountService fundAccountService = mock(CustomerFundAccountService.class);
        SerialService serialService = mock(SerialService.class);

        LocalDate applyDate = LocalDate.of(2026, 12, 19);
        TradeOrderDO orderA = new TradeOrderDO();
        orderA.setId(301L);
        orderA.setOrderNo("SH26121900000301");
        orderA.setBizType(1);
        orderA.setRedeemMode(0);
        orderA.setStatus(OrderStatusEnum.SUBMIT.name());
        orderA.setCustomerId(1L);
        orderA.setCustomerName("张伟明");
        orderA.setProductId(2L);
        orderA.setProductCode("910002");
        orderA.setProductName("稳健债");
        orderA.setApplyDate(applyDate);
        orderA.setAmount(100_000L); // 1000 yuan -> frozen 1000 shares at nav 1.0, needs 1250 shares at nav 0.8
        orderA.setFrozenShares(new BigDecimal("1000.00"));
        when(tradeOrderService.getValidOrder(301L)).thenReturn(orderA);

        ProductDO prod = new ProductDO();
        prod.setId(2L);
        prod.setProductCode("910002");
        prod.setName("稳健债");
        prod.setStatus(0);
        when(productService.getValidProduct(2L)).thenReturn(prod);

        ProductNavDO officialNav = new ProductNavDO();
        officialNav.setId(88L);
        officialNav.setProductId(2L);
        officialNav.setNavDate(applyDate);
        officialNav.setNav(new BigDecimal("0.8000"));
        when(productService.findOfficialNav(2L, applyDate)).thenReturn(officialNav);

        HoldingDO locked = new HoldingDO();
        locked.setCustomerId(1L);
        locked.setProductId(2L);
        locked.setShares(new BigDecimal("1500.00"));
        locked.setFrozenShares(new BigDecimal("1500.00")); // 500 shares belong to Order B
        when(holdingService.lockOrCreateHolding(1L, 2L)).thenReturn(locked);

        TaManager manager = createManager(confirmMapper, ledgerMapper, mfMapper,
                tradeOrderService, productService, holdingService, settlementService, fundAccountService, serialService);

        ServiceException ex = assertThrows(ServiceException.class,
                () -> manager.confirmOrderNewTx(301L, "ta01", applyDate));
        assertEquals(ErrorCodeConstants.HOLDING_INSUFFICIENT.getCode(), ex.getCode());
    }

    @Test
    void reverseFastRedeemConfirmClawsBackCashInflowAndRequiresRefundCash() {
        TaConfirmMapper confirmMapper = mock(TaConfirmMapper.class);
        ShareLedgerEntryMapper ledgerMapper = mock(ShareLedgerEntryMapper.class);
        MoneyFundAccrualMapper mfMapper = mock(MoneyFundAccrualMapper.class);
        TradeOrderService tradeOrderService = mock(TradeOrderService.class);
        ProductService productService = mock(ProductService.class);
        HoldingService holdingService = mock(HoldingService.class);
        SettlementService settlementService = mock(SettlementService.class);
        CustomerFundAccountService fundAccountService = mock(CustomerFundAccountService.class);
        SerialService serialService = mock(SerialService.class);

        when(serialService.dateKey(anyString())).thenAnswer(i -> i.getArgument(0) + "261219");
        when(serialService.nextFormatted(anyString(), anyInt())).thenReturn("00000099");

        TaConfirmDO orig = new TaConfirmDO();
        orig.setId(900L);
        orig.setConfirmNo("TA26121900000900");
        orig.setOrderId(401L);
        orig.setOrderNo("SH26121900000401");
        orig.setBizType(7); // BIZ_TYPE_FAST_REDEEM
        orig.setCustomerId(1L);
        orig.setCustomerName("张伟明");
        orig.setProductId(30L);
        orig.setConfirmShares(new BigDecimal("500.00"));
        orig.setConfirmAmount(50_000L);
        orig.setStatus(0);
        when(confirmMapper.selectById(900L)).thenReturn(orig);
        when(confirmMapper.update(any(), any())).thenReturn(1);

        ProductDO mfProd = new ProductDO();
        mfProd.setId(30L);
        mfProd.setProductCode("940001");
        mfProd.setName("货币基金A");
        when(productService.getValidProduct(30L)).thenReturn(mfProd);

        HoldingDO holding = new HoldingDO();
        holding.setCustomerId(1L);
        holding.setProductId(30L);
        holding.setShares(BigDecimal.ZERO);
        holding.setFrozenShares(BigDecimal.ZERO);
        when(holdingService.lockOrCreateHolding(1L, 30L)).thenReturn(holding);

        TradeOrderDO order = new TradeOrderDO();
        order.setId(401L);
        order.setOrderNo("SH26121900000401");
        order.setCustomerId(1L);
        order.setFundAccountId(10L);
        order.setStatus(OrderStatusEnum.COMPLETED.name());
        when(tradeOrderService.getValidOrder(401L)).thenReturn(order);

        TaManager manager = createManager(confirmMapper, ledgerMapper, mfMapper,
                tradeOrderService, productService, holdingService, settlementService, fundAccountService, serialService);

        // 1. refundCash=false rejected
        assertThrows(ServiceException.class,
                () -> manager.reverseConfirmNewTx(900L, "误操作红冲", false, "ta01", LocalDate.of(2026, 12, 19)));

        // 2. refundCash=true restores shares AND claws back FAST_REDEEM_INFLOW cash
        manager.reverseConfirmNewTx(900L, "误操作红冲", true, "ta01", LocalDate.of(2026, 12, 19));
        verify(fundAccountService).clawbackForNavCorrection(
                eq(1L), eq(10L), eq(50_000L), eq("SH26121900000401"), eq("CZ26121900000099"), anyString());
    }

    @Test
    void navCorrectionRecalculatesSwitchInAndSwitchOutConfirms() {
        TaConfirmMapper confirmMapper = mock(TaConfirmMapper.class);
        ShareLedgerEntryMapper ledgerMapper = mock(ShareLedgerEntryMapper.class);
        ProductNavCorrectionMapper navCorrMapper = mock(ProductNavCorrectionMapper.class);
        ProductService productService = mock(ProductService.class);
        HoldingService holdingService = mock(HoldingService.class);
        FundSwitchService fundSwitchService = mock(FundSwitchService.class);
        SerialService serialService = mock(SerialService.class);

        LocalDate navDate = LocalDate.of(2026, 12, 19);

        ProductDO fromProd = new ProductDO();
        fromProd.setId(10L);
        fromProd.setProductCode("910001");
        fromProd.setName("转出混合");

        ProductDO toProd = new ProductDO();
        toProd.setId(20L);
        toProd.setProductCode("920001");
        toProd.setName("转入债券");

        when(productService.getValidProduct(10L)).thenReturn(fromProd);
        when(productService.getValidProduct(20L)).thenReturn(toProd);
        when(productService.resolvePurchaseFeeRate(eq(fromProd), anyLong()))
                .thenReturn(new FeeRateMatch(new BigDecimal("0.0100"), true, "1%"));
        when(productService.resolvePurchaseFeeRate(eq(toProd), anyLong()))
                .thenReturn(new FeeRateMatch(new BigDecimal("0.0100"), true, "1%"));

        // 1. Correcting toProduct (BIZ_TYPE_SWITCH_IN): NAV 1.0000 -> 2.0000 halves confirmShares 1000 -> 500 (-500 delta)
        ProductNavDO toBeforeNav = new ProductNavDO();
        toBeforeNav.setId(201L);
        toBeforeNav.setNav(new BigDecimal("1.0000"));
        toBeforeNav.setVersion(1);
        ProductNavDO toUpdatedNav = new ProductNavDO();
        toUpdatedNav.setId(201L);
        toUpdatedNav.setNav(new BigDecimal("2.0000"));
        toUpdatedNav.setVersion(2);
        when(productService.applyApprovedNavCorrection(eq(20L), eq(navDate), eq(new BigDecimal("2.0000")),
                any(), anyString(), eq("checker"))).thenReturn(toUpdatedNav);

        TaConfirmDO inConfirm = new TaConfirmDO();
        inConfirm.setId(801L);
        inConfirm.setConfirmNo("TA26121900000801");
        inConfirm.setOrderId(501L);
        inConfirm.setOrderNo("SW26121900000501");
        inConfirm.setBizType(5);
        inConfirm.setCustomerId(1L);
        inConfirm.setProductId(20L);
        inConfirm.setProductCode("920001");
        inConfirm.setNav(new BigDecimal("1.0000"));
        inConfirm.setConfirmShares(new BigDecimal("1000.00"));
        inConfirm.setConfirmAmount(100_000L);
        inConfirm.setFee(0L);
        inConfirm.setAppliedFeeRate(BigDecimal.ZERO);
        inConfirm.setStatus(0);

        when(confirmMapper.selectList(any())).thenReturn(List.of(inConfirm));

        HoldingDO toHolding = new HoldingDO();
        toHolding.setCustomerId(1L);
        toHolding.setProductId(20L);
        toHolding.setShares(new BigDecimal("1000.00"));
        toHolding.setFrozenShares(BigDecimal.ZERO);
        toHolding.setCostAmount(100_000L);
        when(holdingService.lockOrCreateHolding(1L, 20L)).thenReturn(toHolding);

        TaManager manager = new TaManager(
                confirmMapper, ledgerMapper, mock(HugeRedeemDecisionMapper.class),
                mock(MoneyFundAccrualMapper.class), mock(ProductFeeAccrualMapper.class), navCorrMapper,
                mock(TradeOrderService.class), fundSwitchService, productService, holdingService,
                mock(SettlementService.class), mock(CustomerService.class), mock(CustomerFundAccountService.class),
                new FeeCalculator(), serialService);

        ProductNavCorrectionDO corrIn = manager.executeNavCorrectionAtomically(
                toProd, toBeforeNav, navDate, new BigDecimal("2.0000"), new BigDecimal("2.0000"),
                "修正转入净值", "NC261219000001", 1L, "maker", "checker");
        assertEquals(1, corrIn.getAffectedOrderCount());
        assertEquals(0, new BigDecimal("-500.00").compareTo(corrIn.getTotalShareDelta()));
        verify(holdingService).deductLotForReversal(1L, 20L, "TA26121900000801", new BigDecimal("500.00"));
        verify(fundSwitchService).updateConfirmForNavCorrection(
                eq(501L), eq(null), eq(new BigDecimal("2.0000")), eq(null), eq(null),
                eq(null), eq(null), eq(new BigDecimal("500.00")), anyString(), eq("checker"));

        // 2. Correcting fromProduct (BIZ_TYPE_SWITCH_OUT): NAV 1.0000 -> 1.5000 raises outAmount 1000->1500 yuan and adds +250 shares on toHolding
        ProductNavDO fromBeforeNav = new ProductNavDO();
        fromBeforeNav.setId(101L);
        fromBeforeNav.setNav(new BigDecimal("1.0000"));
        fromBeforeNav.setVersion(1);
        ProductNavDO fromUpdatedNav = new ProductNavDO();
        fromUpdatedNav.setId(101L);
        fromUpdatedNav.setNav(new BigDecimal("1.5000"));
        fromUpdatedNav.setVersion(2);
        when(productService.applyApprovedNavCorrection(eq(10L), eq(navDate), eq(new BigDecimal("1.5000")),
                any(), anyString(), eq("checker"))).thenReturn(fromUpdatedNav);

        TaConfirmDO outConfirm = new TaConfirmDO();
        outConfirm.setId(800L);
        outConfirm.setConfirmNo("TA26121900000800");
        outConfirm.setOrderId(501L);
        outConfirm.setOrderNo("SW26121900000501");
        outConfirm.setBizType(4);
        outConfirm.setCustomerId(1L);
        outConfirm.setProductId(10L);
        outConfirm.setProductCode("910001");
        outConfirm.setNav(new BigDecimal("1.0000"));
        outConfirm.setConfirmShares(new BigDecimal("1000.00"));
        outConfirm.setConfirmAmount(100_000L);
        outConfirm.setFee(0L);
        outConfirm.setAppliedFeeRate(BigDecimal.ZERO);
        outConfirm.setStatus(0);

        inConfirm.setNav(new BigDecimal("2.0000"));
        inConfirm.setConfirmShares(new BigDecimal("500.00"));
        inConfirm.setConfirmAmount(100_000L);

        when(confirmMapper.selectList(any())).thenReturn(List.of(outConfirm));
        when(confirmMapper.selectOne(any())).thenReturn(inConfirm);

        ProductNavCorrectionDO corrOut = manager.executeNavCorrectionAtomically(
                fromProd, fromBeforeNav, navDate, new BigDecimal("1.5000"), new BigDecimal("1.5000"),
                "修正转出净值", "NC261219000002", 2L, "maker", "checker");
        assertEquals(1, corrOut.getAffectedOrderCount());
        assertEquals(0, new BigDecimal("250.00").compareTo(corrOut.getTotalShareDelta()));
        verify(holdingService).applyDelta(toHolding, new BigDecimal("250.00"), 50_000L);
        verify(holdingService).addLot(1L, 20L, "NC261219000002", navDate, new BigDecimal("250.00"));
        verify(fundSwitchService).updateConfirmForNavCorrection(
                eq(501L), eq(new BigDecimal("1.5000")), eq(null),
                eq(150_000L), eq(0L), eq(0L), eq(150_000L), eq(new BigDecimal("750.00")),
                anyString(), eq("checker"));
    }
}
