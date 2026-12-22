package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class ExchangeShareholderSaveReqVO {

    private Long id;

    @NotNull(message = "客户不能为空")
    private Long customerId;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "股东代码不能为空")
    private String shareholderNo;

    @NotBlank(message = "交易单元/席位号不能为空")
    private String pbuCode;

    private Integer designatedStatus = 1;
    private Integer status = 0;
    private String orgCode;
    private String bookCode;
    private String remark;
}
