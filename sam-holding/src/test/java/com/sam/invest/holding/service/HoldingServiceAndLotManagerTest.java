package com.sam.invest.holding.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import com.sam.invest.holding.dal.dataobject.HoldingLotDO;
import com.sam.invest.holding.dal.mysql.HoldingLotMapper;
import com.sam.invest.holding.dal.mysql.HoldingMapper;
import com.sam.invest.holding.dal.mysql.HoldingSnapshotMapper;
import com.sam.invest.holding.service.manager.HoldingManager;
import com.sam.invest.product.dal.dataobject.ProductDO;
import com.sam.invest.product.dal.mysql.ProductMapper;
import com.sam.invest.product.service.FeeRateMatch;
import com.sam.invest.product.service.ProductService;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.trade.service.FeeCalculator;
import com.sam.invest.trade.service.port.TradeHoldingPort;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HoldingServiceAndLotManagerTest {

    @BeforeAll
    static void initMybatisPlusCache() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, HoldingDO.class);
        TableInfoHelper.initTableInfo(assistant, HoldingLotDO.class);
    }

    @Test
    void applyDeltaAndUnfreezeEnforcesShareAndCostInvariants() {
        HoldingMapper holdingMapper = mock(HoldingMapper.class);
        HoldingLotMapper lotMapper = mock(HoldingLotMapper.class);
        HoldingSnapshotMapper snapshotMapper = mock(HoldingSnapshotMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductService productService = mock(ProductService.class);
        CustomerMapper customerMapper = mock(CustomerMapper.class);
        DataScopeService dataScopeService = mock(DataScopeService.class);
        HoldingManager holdingManager = mock(HoldingManager.class);
        FeeCalculator feeCalculator = new FeeCalculator();

        HoldingServiceImpl svc = new HoldingServiceImpl(
                holdingMapper, lotMapper, snapshotMapper, productMapper,
                productService, feeCalculator, customerMapper, dataScopeService, holdingManager);

        HoldingDO locked = new HoldingDO();
        locked.setId(1L);
        locked.setCustomerId(2L);
        locked.setProductId(3L);
        locked.setShares(new BigDecimal("100.00"));
        locked.setFrozenShares(new BigDecimal("40.00"));
        locked.setCostAmount(10_000L);

        svc.applyDeltaAndUnfreeze(locked, new BigDecimal("-40.00"), -15_000L, new BigDecimal("60.00"));
        assertEquals(new BigDecimal("60.00"), locked.getShares());
        assertEquals(BigDecimal.ZERO.setScale(2), locked.getFrozenShares());
        assertEquals(0L, locked.getCostAmount()); // cost floored at 0

        // Guard against negative share over-redemption
        assertThrows(IllegalStateException.class,
                () -> svc.applyDelta(locked, new BigDecimal("-61.00"), 0L));
    }

    @Test
    void fifoRedeemLotsCombineOldExemptLotAndRecentPunitiveLot() {
        HoldingMapper holdingMapper = mock(HoldingMapper.class);
        HoldingLotMapper lotMapper = mock(HoldingLotMapper.class);
        HoldingSnapshotMapper snapshotMapper = mock(HoldingSnapshotMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        ProductService productService = mock(ProductService.class);
        FeeCalculator feeCalculator = new FeeCalculator();

        ProductDO product = new ProductDO();
        product.setId(5L);

        LocalDate today = LocalDate.of(2026, 12, 18);
        HoldingLotDO oldLot = new HoldingLotDO();
        oldLot.setId(11L);
        oldLot.setBizDate(today.minusDays(400));
        oldLot.setRemainingShares(new BigDecimal("60.00"));

        HoldingLotDO newLot = new HoldingLotDO();
        newLot.setId(12L);
        newLot.setBizDate(today.minusDays(3));
        newLot.setRemainingShares(new BigDecimal("40.00"));

        when(productService.resolveRedeemFeeRate(product, 400L))
                .thenReturn(new FeeRateMatch(BigDecimal.ZERO, false, "持有>=365天免赎回费"));
        when(productService.resolveRedeemFeeRate(product, 3L))
                .thenReturn(new FeeRateMatch(new BigDecimal("0.0150"), true, "持有<7天惩罚性赎回费1.5%"));

        HoldingManager manager = new HoldingManager(
                holdingMapper, lotMapper, snapshotMapper, productMapper, productService, feeCalculator);

        // Redeem 80 shares (80,000 fen gross): 60 shares from oldLot (0% fee on 60,000 fen) + 20 shares from newLot (1.5% fee on 20,000 fen = 300 fen)
        TradeHoldingPort.RedeemFeeEstimate est = manager.evaluateOrConsumeRedeemLots(
                product, List.of(oldLot, newLot), 80_000L, new BigDecimal("80.00"),
                today, 0L, true, "tester");

        assertEquals(300L, est.feeFen());
        assertEquals(79_700L, est.payoutFen());
        assertTrue(est.punitiveTriggered());
        verify(lotMapper, times(2)).update(any(), any());
    }
}
