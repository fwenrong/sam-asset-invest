package com.sam.invest.system.controller.calendar.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 业务交易日计算预览结果：供下单、净值、分红与顶栏展示使用。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TradeDateInfoVO {

    /** 查询基准自然日 */
    private LocalDate baseDate;

    /** 基准自然日是否开市交易日 */
    private Boolean tradingDay;

    /** 受理归属交易日（15:00前交易日为当天；非交易日或过15:00截点顺延至下一交易日） */
    private LocalDate applyDate;

    /** 预计确认日（applyDate 后的 T+1 交易日） */
    private LocalDate confirmDate;

    /** 当日日历来源是否已由官方日历初始化（false 表示暂按工作日降级兜底） */
    private Boolean calendarInitialized;

    /** 配置收市截点（如 15:00） */
    private String cutOffTime;

    /** 是否已过当日收市截点 */
    private Boolean afterCutOff;

    public TradeDateInfoVO(LocalDate baseDate, Boolean tradingDay, LocalDate applyDate,
                           LocalDate confirmDate, Boolean calendarInitialized) {
        this(baseDate, tradingDay, applyDate, confirmDate, calendarInitialized, "15:00", false);
    }
}
