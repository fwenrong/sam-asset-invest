package com.sam.invest.ta.service.manager;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.customer.service.CustomerService;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.service.HoldingService;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.settlement.service.SettlementService;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import com.sam.invest.ta.dal.mysql.HugeRedeemDecisionMapper;
import com.sam.invest.ta.dal.mysql.MoneyFundAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductFeeAccrualMapper;
import com.sam.invest.ta.dal.mysql.ProductNavCorrectionMapper;
import com.sam.invest.ta.dal.mysql.ShareLedgerEntryMapper;
import com.sam.invest.ta.dal.mysql.TaConfirmMapper;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TaManagerTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, MoneyFundAccrualDO.class);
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
}
