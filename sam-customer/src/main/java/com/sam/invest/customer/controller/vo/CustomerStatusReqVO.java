package com.sam.invest.customer.controller.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class CustomerStatusReqVO {

    @NotNull(message = "客户 ID 不能为空")
    private Long id;

    /** 0-正常 1-冻结 */
    @NotNull(message = "状态不能为空")
    private Integer status;
}
