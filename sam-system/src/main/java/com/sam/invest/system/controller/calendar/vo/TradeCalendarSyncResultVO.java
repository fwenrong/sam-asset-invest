package com.sam.invest.system.controller.calendar.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class TradeCalendarSyncResultVO {

    private Integer year;
    private Boolean success;
    private Integer initializedDays;
    private Integer tradingDays;
    private String message;
}
