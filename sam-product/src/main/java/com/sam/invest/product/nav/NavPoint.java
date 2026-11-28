package com.sam.invest.product.nav;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 净值数据点。
 */
public record NavPoint(LocalDate navDate, BigDecimal nav, BigDecimal navAcc) {
}
