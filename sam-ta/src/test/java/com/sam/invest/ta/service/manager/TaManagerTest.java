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
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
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
}
