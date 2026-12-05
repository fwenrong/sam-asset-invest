package com.sam.invest.product.nav;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 净值数据点（货币型附万份收益/七日年化，非货币型为 null）。
 */
public record NavPoint(LocalDate navDate, BigDecimal nav, BigDecimal navAcc,
                       BigDecimal profit10k, BigDecimal annualized7d) {
}
