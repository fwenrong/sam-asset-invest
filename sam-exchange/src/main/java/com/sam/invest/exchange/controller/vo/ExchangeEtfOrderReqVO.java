package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class ExchangeEtfOrderReqVO {

    @NotNull(message = "客户ID不能为空")
    private Long customerId;

    @NotNull(message = "股东账户ID不能为空")
    private Long shareholderId;

    private Long fundAccountId;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "ETF代码不能为空")
    private String etfCode;

    /** ETF_CREATE / ETF_REDEEM */
    @NotBlank(message = "申赎类型不能为空")
    private String bizCategory;

    @NotNull(message = "申赎篮子数不能为空")
    @Min(value = 1, message = "至少申报1个篮子")
    private Long basketCount;

    /** 现金替代预估差额（元），用于计算多退少补 */
    private BigDecimal cashSubAmountYuan = BigDecimal.ZERO;

    private LocalDate tradeDate;
}
