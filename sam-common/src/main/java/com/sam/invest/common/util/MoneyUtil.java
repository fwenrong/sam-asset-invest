package com.sam.invest.common.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 金额工具：统一"分"（Long）与"元"（BigDecimal，scale 2）的换算。
 *
 * <p>设计规约（AGENTS.md 代码约定 1）：金额一律 BIGINT 存"分"、Java 一律 Long，
 * 禁止 double/float；份额/净值/每份额分红等"单位值"仍为 DECIMAL(26,8) + BigDecimal。
 * 金额与单位值混算时以 BigDecimal 元（scale 2、HALF_UP）为中间量，
 * 计算结果经 {@link #toFen} 取分为止。
 */
public final class MoneyUtil {

    private MoneyUtil() {
    }

    /** 元 → 分（HALF_UP 取整到分）；null 透传 */
    public static Long toFen(BigDecimal yuan) {
        if (yuan == null) {
            return null;
        }
        return yuan.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** 分 → 元（scale 2）；null 透传 */
    public static BigDecimal toYuan(Long fen) {
        return fen == null ? null : BigDecimal.valueOf(fen, 2);
    }

    /** 分 → 元（scale 2） */
    public static BigDecimal toYuan(long fen) {
        return BigDecimal.valueOf(fen, 2);
    }

    /** 分 → 元展示串（两位小数，不带千分位），如 123456 → 1234.56 */
    public static String toYuanPlain(long fen) {
        return toYuan(fen).toPlainString();
    }
}
