package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class ExchangeOrderReqVO {

    @NotNull(message = "客户ID不能为空")
    private Long customerId;

    @NotNull(message = "股东账户ID不能为空")
    private Long shareholderId;

    private Long fundAccountId;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "证券代码不能为空")
    private String securityCode;

    @NotBlank(message = "买卖方向不能为空")
    private String side;

    private String orderType = "LIMIT";

    @NotNull(message = "委托价格不能为空")
    @DecimalMin(value = "0.0001", message = "委托价格必须大于0")
    private BigDecimal price;

    @NotNull(message = "委托数量不能为空")
    @Min(value = 1, message = "委托数量必须大于0")
    private Long qty;

    private String clientReqId;

    private String bookCode;
}
