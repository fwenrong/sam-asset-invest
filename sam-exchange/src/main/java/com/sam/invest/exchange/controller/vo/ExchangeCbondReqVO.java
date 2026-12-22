package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ExchangeCbondReqVO {

    @NotNull(message = "客户ID不能为空")
    private Long customerId;

    @NotNull(message = "股东账户ID不能为空")
    private Long shareholderId;

    private Long fundAccountId;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "可转债代码不能为空")
    private String cbondCode;

    /** CBOND_CONVERT / CBOND_PUTBACK / CBOND_REDEEM_ALERT / CBOND_MATURITY */
    @NotBlank(message = "可转债业务类型不能为空")
    private String bizCategory;

    @NotNull(message = "申报数量(张)不能为空")
    @Min(value = 1, message = "至少申报1张")
    private Long applyQty;

    /** 正股代码（转股与强赎提醒使用） */
    private String stockCode;

    /** 转股价 / 回售价 / 到期兑付价 */
    private BigDecimal actionPrice;

    /** 正股当前价（强赎提醒判定：stockPrice >= convertPrice * 1.30） */
    private BigDecimal underlyingPrice;
}
