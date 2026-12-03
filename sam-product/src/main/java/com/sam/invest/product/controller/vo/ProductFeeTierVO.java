package com.sam.invest.product.controller.vo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ProductFeeTierVO {

    private Long id;

    /** 0-申购金额阶梯（分） 1-赎回持有期阶梯（天） */
    @NotNull(message = "费率类型不能为空")
    @Min(0) @Max(1)
    private Integer bizType;

    /** 下限（含） */
    @NotNull(message = "区间下限不能为空")
    @Min(0)
    private Long thresholdMin;

    /** 上限（不含，NULL 表示不封顶） */
    private Long thresholdMax;

    @NotNull(message = "适用费率不能为空")
    @DecimalMin(value = "0", message = "费率不能为负")
    @DecimalMax(value = "0.2", message = "费率上限 20%")
    private BigDecimal feeRate;

    /** 是否惩罚性费率：0-否 1-是 */
    private Integer isPunitive;

    @Size(max = 120, message = "说明最长 120 字符")
    private String remark;
}
