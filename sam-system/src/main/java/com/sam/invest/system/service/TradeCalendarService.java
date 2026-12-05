package com.sam.invest.system.service;

import com.sam.invest.system.controller.calendar.vo.TradeCalendarDayRespVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarSyncResultVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarUpdateReqVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarYearSummaryVO;
import com.sam.invest.system.controller.calendar.vo.TradeDateInfoVO;
import com.sam.invest.system.dal.dataobject.TradeCalendarSyncLogDO;

import java.time.LocalDate;
import java.util.List;

/**
 * A 股交易日历服务。
 *
 * <p>提供年度全量初始化（默认非交易日）、ashareapi 开市日同步更新、人工维护，
 * 以及供交易/TA/净值/分红模块调用的交易日历计算引擎（含内存缓存与工作日兜底）。
 */
public interface TradeCalendarService {

    /** 初始化指定年份全部自然日为非交易日（幂等：仅补齐缺失日期） */
    int initYearNonTrading(int year);

    /**
     * 同步指定年份交易日历：先确保全年自然日初始化为非交易日，再从 ashareapi 获取开市日更新为交易日。
     *
     * @param year        目标年份（如 2026、2027）
     * @param triggerType 触发方式：cron / bootstrap / manual
     * @param force       是否覆盖人工调整标记（true=全量按接口重刷，false=保留 source=manual）
     */
    TradeCalendarSyncResultVO syncYear(int year, String triggerType, boolean force);

    /** 统计指定年份在库内已标记的交易日数量 */
    long countTradingDays(int year);

    /** 人工调整单日交易日状态与备注 */
    void updateDay(TradeCalendarUpdateReqVO reqVO);

    /** 查询指定年月的完整自然日历（若该年尚未初始化则返回空列表或先由前端引导初始化） */
    List<TradeCalendarDayRespVO> listMonthDays(int year, int month);

    /** 查询指定年份日历汇总与末次同步状态 */
    TradeCalendarYearSummaryVO getYearSummary(int year);

    /** 查询最近同步日志 */
    List<TradeCalendarSyncLogDO> listSyncLogs(Integer year, int limit);

    /** 判断指定日期是否为交易日（该年未初始化时降级按周一~周五判断） */
    boolean isTradingDay(LocalDate date);

    /** 返回当日及之后最近的交易日（当天开市返回当天，休市顺延至下一开市日） */
    LocalDate nextOrSameTradingDay(LocalDate date);

    /** 从指定日期起往后推进 tradingDays 个交易日（如 T+1 确认日） */
    LocalDate addTradingDays(LocalDate baseDate, int tradingDays);

    /** 返回当日及之前最近的交易日 */
    LocalDate prevOrSameTradingDay(LocalDate date);

    /**
     * 交易受理归属日（15:00 收市截点口径）：
     * 交易日 15:00（含配置）之前受理归属当日 T；15:00 之后或非交易日受理顺延至下一交易日。
     *
     * @param baseDate 待归属的自然日（通常为今天）
     * @param now      受理时刻（由调用方传入便于测试）
     */
    LocalDate resolveApplyDate(LocalDate baseDate, java.time.LocalDateTime now);

    /** {@link #resolveApplyDate(LocalDate, LocalDateTime)} 的便捷重载：基准与时刻均取当前 */
    default LocalDate resolveApplyDate() {
        return resolveApplyDate(LocalDate.now(), java.time.LocalDateTime.now());
    }

    /** 查询某基准自然日的交易日历详情（含归属 T 日与 T+1 确认日预览） */
    TradeDateInfoVO getTradeDateInfo(LocalDate baseDate);

    /** 查询某基准自然日+时刻（含 15:00 收市截点判定）的交易日历详情 */
    TradeDateInfoVO getTradeDateInfo(LocalDate baseDate, java.time.LocalTime time);

    /** 获取配置的收市截点（默认 15:00） */
    String getCutOffTimeText();

    /** 预记录一条同步跳过/失败告警日志（供调度任务调用） */
    void recordJobLog(int year, String triggerType, int tradingDays, boolean success, String message);
}
