package com.sam.invest.settlement.controller.gateway.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BankGatewayChannelSaveReqVO {

    @NotBlank(message = "通道编码不能为空")
    @Size(max = 32)
    private String channelCode;

    @Size(max = 24)
    private String providerType;

    @Size(max = 20)
    private String bankCode;

    @Size(max = 120)
    private String supportBiz;

    private Integer enabled;

    private Integer asyncMode;

    private Integer priority;

    @Size(max = 255)
    private String endpointUrl;

    @Size(max = 64)
    private String merchantId;

    @Size(max = 20)
    private String signType;

    @Size(max = 120)
    private String statementPath;

    @Size(max = 255)
    private String remark;
}
