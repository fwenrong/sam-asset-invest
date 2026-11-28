package com.sam.invest.product.controller.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ProductStatusReqVO {

    @NotNull(message = "产品 ID 不能为空")
    private Long id;

    /** 0-正常 1-暂停申购 2-清算中 */
    @NotNull(message = "状态不能为空")
    private Integer status;
}
