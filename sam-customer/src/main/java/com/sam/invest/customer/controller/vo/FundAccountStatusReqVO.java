package com.sam.invest.customer.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class FundAccountStatusReqVO {

    @NotNull(message = "资金账户 ID 不能为空")
    private Long accountId;

    /** 0-正常 1-冻结 */
    @NotNull(message = "状态不能为空")
    @Min(value = 0, message = "状态只能为 0 或 1")
    @Max(value = 1, message = "状态只能为 0 或 1")
    private Integer status;
}
