package com.sam.invest.trade.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FeeCalculatorTest {

    private final FeeCalculator calculator = new FeeCalculator();

    @Test
    void purchaseAndRedeemFeeBreakdownPreservesTotals() {
        FeeCalculator.PurchaseBreakdown buy = calculator.calcPurchase(100_000L, new BigDecimal("0.0150"));
        assertEquals(100_000L, buy.fee() + buy.netAmount());
        assertEquals(1_478L, buy.fee());
        assertEquals(98_522L, buy.netAmount());

        FeeCalculator.RedeemBreakdown sell = calculator.calcRedeem(100_000L, new BigDecimal("0.0050"));
        assertEquals(500L, sell.fee());
        assertEquals(99_500L, sell.payout());
    }
}
