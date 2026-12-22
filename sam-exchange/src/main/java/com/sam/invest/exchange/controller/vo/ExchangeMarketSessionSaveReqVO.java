package com.sam.invest.exchange.controller.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ExchangeMarketSessionSaveReqVO {

    private Long id;

    @NotBlank(message = "交易所不能为空")
    private String exchange;

    @NotBlank(message = "时段编码不能为空")
    private String sessionCode;

    @NotBlank(message = "时段名称不能为空")
    private String sessionName;

    @NotBlank(message = "开始时间不能为空")
    private String startTime;

    @NotBlank(message = "结束时间不能为空")
    private String endTime;

    private Integer allowOrder = 1;
    private Integer allowCancel = 1;
    private Integer sortOrder = 1;
    private Integer enabled = 1;
    private String remark;
}
