package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ExchangeOrderRuleCheckReqVO {

    @NotNull(message = "证券不能为空")
    private Long securityId;

    /** BUY / SELL */
    @NotBlank(message = "买卖方向不能为空")
    private String side;

    @NotNull(message = "申报价格不能为空")
    @DecimalMin(value = "0.0001", message = "申报价格必须大于 0")
    private BigDecimal price;

    @NotNull(message = "申报数量不能为空")
    @Min(value = 1, message = "申报数量必须大于 0")
    private Integer quantity;
}
