package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 交易日历同步日志。
 */
@Data
@TableName("trade_calendar_sync_log")
public class TradeCalendarSyncLogDO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;

    /** 同步年份 */
    private Integer syncYear;

    /** 触发方式：cron-定时 / bootstrap-启动引导 / manual-手工同步 */
    private String triggerType;

    /** 本次更新交易日数 */
    private Integer tradingDays;

    /** 0-失败或无数据 1-成功 */
    private Integer success;

    /** 结果说明/失败原因 */
    private String message;

    /** 耗时（毫秒） */
    private Integer costMs;

    private String creator;

    private LocalDateTime createTime;
}
