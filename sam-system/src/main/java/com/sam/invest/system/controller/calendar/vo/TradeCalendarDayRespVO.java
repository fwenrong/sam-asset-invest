package com.sam.invest.system.controller.calendar.vo;

import lombok.Data;

import java.time.LocalDate;

@Data
public class TradeCalendarDayRespVO {

    private Long id;
    private LocalDate calDate;
    private Integer calYear;
    private Integer dayOfWeek;
    private Integer isTrading;
    private Integer isLastWeek;
    private Integer isLastMonth;
    private Integer isLastQuarter;
    private Integer isLastYear;
    private String source;
    private String remark;
}
