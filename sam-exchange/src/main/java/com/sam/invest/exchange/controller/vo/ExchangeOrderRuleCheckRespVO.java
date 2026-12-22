package com.sam.invest.exchange.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExchangeOrderRuleCheckRespVO {

    private boolean pass;
    private String reason;
    private BigDecimal upperLimitPrice;
    private BigDecimal lowerLimitPrice;
    private BigDecimal estimatedAmountYuan;
}
