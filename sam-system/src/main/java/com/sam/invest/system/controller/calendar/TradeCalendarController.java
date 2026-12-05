package com.sam.invest.system.controller.calendar;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarDayRespVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarSyncResultVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarUpdateReqVO;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarYearSummaryVO;
import com.sam.invest.system.controller.calendar.vo.TradeDateInfoVO;
import com.sam.invest.system.dal.dataobject.TradeCalendarSyncLogDO;
import com.sam.invest.system.service.TradeCalendarService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/**
 * 交易日历管理与交易日查询接口。
 *
 * <p>/trade-info 为登录态公共参考接口（供交易下单、净值录入、分红与顶栏展示使用）；
 * 管理视图与维护/同步操作受 system:calendar:* 权限控制。
 */
@Tag(name = "交易日历管理")
@RestController
@RequestMapping("/system/calendar")
@RequiredArgsConstructor
public class TradeCalendarController {

    private final TradeCalendarService tradeCalendarService;

    @Operation(summary = "查询基准日交易日历详情（支持可选 time 参数验证 15:00 收市截点）")
    @GetMapping("/trade-info")
    public CommonResult<TradeDateInfoVO> getTradeInfo(
            @RequestParam(value = "date", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(value = "time", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime time) {
        if (time != null) {
            return CommonResult.success(tradeCalendarService.getTradeDateInfo(date, time));
        }
        return CommonResult.success(tradeCalendarService.getTradeDateInfo(date));
    }

    @Operation(summary = "按年月查询日历明细")
    @SaCheckPermission("system:calendar:query")
    @GetMapping("/month")
    public CommonResult<List<TradeCalendarDayRespVO>> getMonthDays(
            @RequestParam("year") int year,
            @RequestParam("month") int month) {
        return CommonResult.success(tradeCalendarService.listMonthDays(year, month));
    }

    @Operation(summary = "查询年度汇总与最近同步状态")
    @SaCheckPermission("system:calendar:query")
    @GetMapping("/year-summary")
    public CommonResult<TradeCalendarYearSummaryVO> getYearSummary(@RequestParam("year") int year) {
        return CommonResult.success(tradeCalendarService.getYearSummary(year));
    }

    @Operation(summary = "查询同步日志")
    @SaCheckPermission("system:calendar:query")
    @GetMapping("/sync-logs")
    public CommonResult<List<TradeCalendarSyncLogDO>> getSyncLogs(
            @RequestParam(value = "year", required = false) Integer year,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return CommonResult.success(tradeCalendarService.listSyncLogs(year, limit));
    }

    @Operation(summary = "初始化整年为非交易日（仅补齐缺失自然日）")
    @SaCheckPermission("system:calendar:save")
    @OperLog(module = "交易日历", operation = "初始化整年")
    @PostMapping("/init-year")
    public CommonResult<Map<String, Object>> initYear(@RequestParam("year") int year) {
        int inserted = tradeCalendarService.initYearNonTrading(year);
        return CommonResult.success(Map.of("year", year, "inserted", inserted));
    }

    @Operation(summary = "手工触发同步指定年份证券交易日历")
    @SaCheckPermission("system:calendar:save")
    @OperLog(module = "交易日历", operation = "同步年份日历")
    @PostMapping("/sync")
    public CommonResult<TradeCalendarSyncResultVO> syncYear(
            @RequestParam("year") int year,
            @RequestParam(value = "force", defaultValue = "false") boolean force) {
        return CommonResult.success(tradeCalendarService.syncYear(year, "manual", force));
    }

    @Operation(summary = "人工调整单日交易日状态与备注")
    @SaCheckPermission("system:calendar:save")
    @OperLog(module = "交易日历", operation = "调整单日状态")
    @PutMapping("/update-day")
    public CommonResult<Void> updateDay(@Valid @RequestBody TradeCalendarUpdateReqVO reqVO) {
        tradeCalendarService.updateDay(reqVO);
        return CommonResult.success();
    }
}
