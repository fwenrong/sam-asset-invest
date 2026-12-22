package com.sam.invest.exchange.fee;

import com.sam.invest.common.util.MoneyUtil;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 场内证券交易税费计算引擎（双向佣金含最低5元门槛、卖出单边印花税、过户费、经手费与证管费）。
 */
@Component
public class ExchangeFeeCalculator {

    private static final BigDecimal COMMISSION_RATE = new BigDecimal("0.00025");
    private static final long MIN_COMMISSION_STOCK_FEN = 500L;
    private static final long MIN_COMMISSION_BOND_FEN = 100L;
    private static final BigDecimal STAMP_DUTY_RATE = new BigDecimal("0.0005");
    private static final BigDecimal TRANSFER_FEE_RATE = new BigDecimal("0.00001");
    private static final BigDecimal HANDLING_FEE_STOCK_RATE = new BigDecimal("0.0000341");
    private static final BigDecimal HANDLING_FEE_FUND_RATE = new BigDecimal("0.00004");
    private static final BigDecimal HANDLING_FEE_BOND_RATE = new BigDecimal("0.00001");
    private static final BigDecimal SEC_MGMT_FEE_RATE = new BigDecimal("0.00002");

    public record FeeBreakdown(
            long execAmountFen,
            long commissionFen,
            long stampDutyFen,
            long transferFeeFen,
            long handlingFeeFen,
            long secMgmtFeeFen,
            long totalFeeFen,
            long netAmountFen
    ) {
    }

    public FeeBreakdown calculate(
            String exchange, String securityType, String side, BigDecimal execPrice, long execQty) {
        if (execPrice == null || execPrice.compareTo(BigDecimal.ZERO) <= 0 || execQty <= 0) {
            return new FeeBreakdown(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        long execAmountFen = MoneyUtil.toFen(execPrice.multiply(BigDecimal.valueOf(execQty)));
        BigDecimal amountYuan = MoneyUtil.toYuan(execAmountFen);
        String normType = securityType != null ? securityType.trim().toUpperCase() : "STOCK";
        boolean isStock = "STOCK".equals(normType);
        boolean isFund = "ETF".equals(normType) || "LOF".equals(normType);
        boolean isSell = "SELL".equalsIgnoreCase(side);

        long rawComm = MoneyUtil.toFen(amountYuan.multiply(COMMISSION_RATE));
        long minComm = (isStock || isFund) ? MIN_COMMISSION_STOCK_FEN : MIN_COMMISSION_BOND_FEN;
        long commissionFen = Math.max(rawComm, minComm);

        long stampDutyFen = (isSell && isStock) ? MoneyUtil.toFen(amountYuan.multiply(STAMP_DUTY_RATE)) : 0L;
        long transferFeeFen = isStock ? MoneyUtil.toFen(amountYuan.multiply(TRANSFER_FEE_RATE)) : 0L;

        BigDecimal handlingRate = isStock ? HANDLING_FEE_STOCK_RATE : (isFund ? HANDLING_FEE_FUND_RATE : HANDLING_FEE_BOND_RATE);
        long handlingFeeFen = MoneyUtil.toFen(amountYuan.multiply(handlingRate));
        long secMgmtFeeFen = isStock ? MoneyUtil.toFen(amountYuan.multiply(SEC_MGMT_FEE_RATE)) : 0L;

        long totalFeeFen = commissionFen + stampDutyFen + transferFeeFen + handlingFeeFen + secMgmtFeeFen;
        long netAmountFen = isSell ? (execAmountFen - totalFeeFen) : (execAmountFen + totalFeeFen);
        return new FeeBreakdown(
                execAmountFen, commissionFen, stampDutyFen, transferFeeFen,
                handlingFeeFen, secMgmtFeeFen, totalFeeFen, netAmountFen
        );
    }
}
