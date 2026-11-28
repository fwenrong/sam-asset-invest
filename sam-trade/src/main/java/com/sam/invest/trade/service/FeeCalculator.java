package com.sam.invest.trade.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 费用计算器（行业标准口径）。
 *
 * <p>申购采用<b>外扣法</b>：净申购金额 = 申购金额 / (1 + 申购费率)，费用 = 申购金额 - 净申购金额。
 * 等价于 fee = amount × r / (1 + r)。相比内扣简化（amount × r），外扣法保证
 * 「净申购金额 / 净值 = 投资者实际获得份额」与基金合同口径一致。
 *
 * <p>赎回：赎回费用 = 赎回金额 × 赎回费率，实付返款 = 赎回金额 - 费用。
 */
@Component
public class FeeCalculator {

    private static final int FEE_SCALE = 2;

    /** 申购外扣法拆分结果 */
    public record PurchaseBreakdown(BigDecimal fee, BigDecimal netAmount) {
    }

    /** 赎回拆分结果 */
    public record RedeemBreakdown(BigDecimal fee, BigDecimal payout) {
    }

    /** 申购外扣法：fee = amount × r / (1 + r)，net = amount - fee */
    public PurchaseBreakdown calcPurchase(BigDecimal amount, BigDecimal purchaseRate) {
        BigDecimal onePlusRate = BigDecimal.ONE.add(purchaseRate);
        BigDecimal fee = amount.multiply(purchaseRate)
                .divide(onePlusRate, FEE_SCALE, RoundingMode.HALF_UP);
        return new PurchaseBreakdown(fee, amount.subtract(fee));
    }

    /** 赎回：fee = amount × r，payout = amount - fee */
    public RedeemBreakdown calcRedeem(BigDecimal amount, BigDecimal redeemRate) {
        BigDecimal fee = amount.multiply(redeemRate).setScale(FEE_SCALE, RoundingMode.HALF_UP);
        return new RedeemBreakdown(fee, amount.subtract(fee));
    }
}
