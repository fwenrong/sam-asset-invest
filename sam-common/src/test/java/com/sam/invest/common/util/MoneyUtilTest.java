package com.sam.invest.common.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MoneyUtilTest {

    @Test
    void fenYuanRoundTrip() {
        assertEquals(12345L, MoneyUtil.toFen(new BigDecimal("123.45")));
        assertEquals(12346L, MoneyUtil.toFen(new BigDecimal("123.455"))); // HALF_UP
        assertEquals("123.45", MoneyUtil.toYuanPlain(12345L));
        assertEquals("0.01", MoneyUtil.toYuanPlain(1L));
    }
}
