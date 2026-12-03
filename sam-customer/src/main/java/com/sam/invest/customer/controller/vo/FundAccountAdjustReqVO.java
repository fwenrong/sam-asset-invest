package com.sam.invest.customer.controller.vo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class FundAccountAdjustReqVO {

    @NotNull(message = "资金账户 ID 不能为空")
    private Long accountId;

    @NotNull(message = "金额不能为空")
    @Positive(message = "金额必须大于 0")
    private Long amount;

    @Size(max = 200, message = "摘要最长 200 字符")
    private String remark;
}
