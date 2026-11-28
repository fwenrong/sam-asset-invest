package com.sam.invest.trade.controller.vo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class OrderCancelReqVO {

    @NotNull(message = "订单 ID 不能为空")
    private Long id;

    @Size(max = 200, message = "撤单原因最长 200 字符")
    private String reason;
}
