package com.sam.invest.settlement.controller.gateway.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class GatewayManualCallbackReqVO {

    @NotBlank(message = "网关流水号不能为空")
    private String gatewayTxnNo;

    /** SUCCESS / BOUNCED / FAILED */
    @NotBlank(message = "目标状态不能为空")
    private String status;

    private String failReason;
}
