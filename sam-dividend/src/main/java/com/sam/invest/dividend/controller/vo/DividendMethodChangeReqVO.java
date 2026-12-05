package com.sam.invest.dividend.controller.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class DividendMethodChangeReqVO {

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotNull(message = "产品不能为空")
    private Long productId;

    @NotNull(message = "目标分红方式不能为空")
    @Min(0) @Max(1)
    private Integer toMethod;

    @Size(max = 200)
    private String remark;

    @Size(max = 64)
    private String clientReqId;
}
