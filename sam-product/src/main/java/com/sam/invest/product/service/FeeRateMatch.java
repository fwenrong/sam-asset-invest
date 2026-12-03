package com.sam.invest.product.service;

import java.math.BigDecimal;

/**
 * 费率规则匹配结果（申购阶梯 / 赎回持有期惩罚性费率）。
 */
public record FeeRateMatch(BigDecimal rate, boolean punitive, String remark) {
}
