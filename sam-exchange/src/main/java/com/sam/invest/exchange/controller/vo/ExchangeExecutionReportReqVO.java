package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class ExchangeExecutionReportReqVO {

    private Long orderId;

    private String orderNo;

    @NotBlank(message = "券商委托编号不能为空")
    private String brokerOrderId;

    @NotBlank(message = "成交回报编号不能为空")
    private String execId;

    /** TRADE / CANCELED / REJECTED */
    @NotBlank(message = "回报类型不能为空")
    private String execType;

    private BigDecimal execPrice;

    private Long execQty;

    private LocalDateTime execTime;

    private String reason;

    private String rawPayload;
}
