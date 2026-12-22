package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ExchangeEtfPcfSaveReqVO {

    private LocalDate tradeDate;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "ETF代码不能为空")
    private String etfCode;

    private String etfName;

    @NotNull(message = "每篮子份数不能为空")
    private Long creationUnitShares;

    private BigDecimal estimateCashYuan = BigDecimal.ZERO;
    private BigDecimal cashComponentYuan = BigDecimal.ZERO;
    private BigDecimal maxCashSubRatio = new BigDecimal("0.5000");
    private BigDecimal navPerUnit = new BigDecimal("1.0000");
    private String componentsJson;
}
