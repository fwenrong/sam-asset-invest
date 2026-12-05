package com.sam.invest.product.controller.vo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
public class NavSaveReqVO {

    @NotNull(message = "产品 ID 不能为空")
    private Long productId;

    @NotNull(message = "净值日期不能为空")
    private LocalDate navDate;

    @NotNull(message = "单位净值不能为空")
    @DecimalMin(value = "0.0001", message = "单位净值必须大于 0")
    private BigDecimal nav;

    /** 累计净值，默认等于单位净值 */
    @DecimalMin(value = "0.0001", message = "累计净值必须大于 0")
    private BigDecimal navAcc;

    /** 万份收益（元/万份，货币型） */
    private BigDecimal profit10k;

    /** 七日年化收益率（%，货币型） */
    private BigDecimal annualized7d;
}
