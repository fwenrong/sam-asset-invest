package com.sam.invest.trade.service;

import com.sam.invest.common.util.MoneyUtil;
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
 *
 * <p>金额口径：入参/出参均为"分"（Long）；费率为 BigDecimal。计算以元（scale 2、HALF_UP）
 * 为中间量，结果经 {@link MoneyUtil#toFen} 取分为止。
 */
@Component
public class FeeCalculator {

    private static final int FEE_SCALE = 2;

    /** 申购外扣法拆分结果（金额单位：分） */
    public record PurchaseBreakdown(Long fee, Long netAmount) {
    }

    /** 赎回拆分结果（金额单位：分） */
    public record RedeemBreakdown(Long fee, Long payout) {
    }

    /** 申购外扣法：fee = amount × r / (1 + r)，net = amount - fee（amount 单位：分） */
    public PurchaseBreakdown calcPurchase(Long amountFen, BigDecimal purchaseRate) {
        BigDecimal amount = MoneyUtil.toYuan(amountFen);
        BigDecimal onePlusRate = BigDecimal.ONE.add(purchaseRate);
        BigDecimal fee = amount.multiply(purchaseRate)
                .divide(onePlusRate, FEE_SCALE, RoundingMode.HALF_UP);
        return new PurchaseBreakdown(MoneyUtil.toFen(fee), MoneyUtil.toFen(amount.subtract(fee)));
    }

    /** 赎回：fee = amount × r，payout = amount - fee（amount 单位：分） */
    public RedeemBreakdown calcRedeem(Long amountFen, BigDecimal redeemRate) {
        BigDecimal amount = MoneyUtil.toYuan(amountFen);
        BigDecimal fee = amount.multiply(redeemRate).setScale(FEE_SCALE, RoundingMode.HALF_UP);
        return new RedeemBreakdown(MoneyUtil.toFen(fee), MoneyUtil.toFen(amount.subtract(fee)));
    }
}
