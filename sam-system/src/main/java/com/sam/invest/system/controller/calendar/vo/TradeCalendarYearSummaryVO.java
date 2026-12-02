package com.sam.invest.system.controller.calendar.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class TradeCalendarYearSummaryVO {

    private Integer year;
    private Long totalDays;
    private Long tradingDays;
    private Long nonTradingDays;
    private LocalDateTime lastSyncTime;
    private String lastSyncMessage;
    private Integer lastSyncSuccess;
}
