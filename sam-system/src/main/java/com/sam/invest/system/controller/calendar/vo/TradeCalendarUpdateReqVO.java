package com.sam.invest.system.controller.calendar.vo;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.LocalDate;

@Data
public class TradeCalendarUpdateReqVO {

    @NotNull(message = "日期不能为空")
    private LocalDate calDate;

    @NotNull(message = "交易日标志不能为空")
    @Min(value = 0, message = "isTrading 只能为 0 或 1")
    @Max(value = 1, message = "isTrading 只能为 0 或 1")
    private Integer isTrading;

    private String remark;
}
