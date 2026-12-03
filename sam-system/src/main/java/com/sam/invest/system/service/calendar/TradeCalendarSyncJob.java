package com.sam.invest.system.service.calendar;

import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.system.controller.calendar.vo.TradeCalendarSyncResultVO;
import com.sam.invest.system.service.TradeCalendarService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * A 股交易日历调度与启动引导：
 * <ul>
 *   <li>年度调度：每年 12 月 5 日 ~ 10 日每天凌晨 3:00 自动拉取次年开市日；
 *       多节点部署通过 Redis 分布式锁抢占执行；若前一日已拉取成功则幂等跳过；</li>
 *   <li>启动引导：系统首次部署或当年尚无开市日数据时，异步初始化并同步当年日历（不阻塞启动）。</li>
 * </ul>
 */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class TradeCalendarSyncJob implements ApplicationRunner {

    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BACKOFF_MS = 5000L;

    private final TradeCalendarService tradeCalendarService;
    private final DistributedLockService lockService;

    @Scheduled(cron = "${sam.calendar.sync.cron:0 0 3 5-10 12 ?}")
    public void syncNextYearCalendar() {
        lockService.tryRunWithLock("sam:lock:job:calendar-sync", 120_000L, this::doSyncNextYearCalendar);
    }

    private void doSyncNextYearCalendar() {
        LocalDate today = LocalDate.now();
        int currentYear = today.getYear();
        int nextYear = currentYear + 1;

        // 兜底检查当年是否缺失开市日
        if (tradeCalendarService.countTradingDays(currentYear) == 0) {
            syncWithRetry(currentYear, "cron");
        }

        // 幂等检查：次年已成功同步出开市日则跳过重复外调
        long existingNextTradingDays = tradeCalendarService.countTradingDays(nextYear);
        if (existingNextTradingDays > 0) {
            String skipMsg = nextYear + " 年交易日历已就绪（" + existingNextTradingDays + " 个开市日），本次窗口跳过";
            log.info("[syncNextYearCalendar] {}", skipMsg);
            tradeCalendarService.recordJobLog(nextYear, "cron", (int) existingNextTradingDays, true, skipMsg);
            return;
        }

        TradeCalendarSyncResultVO result = syncWithRetry(nextYear, "cron");
        if (!Boolean.TRUE.equals(result.getSuccess()) && today.getMonthValue() == 12 && today.getDayOfMonth() >= 10) {
            log.error("[syncNextYearCalendar] 告警：年度最终窗口(12月10日)仍未能获取 {} 年交易日历（{}），请检查同步服务或登录管理台手工同步/维护",
                    nextYear, result.getMessage());
        }
    }

    private TradeCalendarSyncResultVO syncWithRetry(int year, String triggerType) {
        TradeCalendarSyncResultVO last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                last = tradeCalendarService.syncYear(year, triggerType, false);
                if (Boolean.TRUE.equals(last.getSuccess())) {
                    return last;
                }
                // 接口正常返回但次年尚未发布数据（非网络瞬时故障），不当日反复打接口，交由明日凌晨 3 点窗口续试
                if (last.getMessage() != null && !last.getMessage().startsWith("同步证券交易日历失败")) {
                    return last;
                }
            } catch (Exception ex) {
                last = new TradeCalendarSyncResultVO(year, false, 0, 0, ex.getMessage());
                log.warn("[syncWithRetry] year={}, attempt={}/{} 异常: {}", year, attempt, MAX_ATTEMPTS, ex.getMessage());
            }
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(RETRY_BACKOFF_MS * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return last == null ? new TradeCalendarSyncResultVO(year, false, 0, 0, "未知错误") : last;
    }

    @Override
    public void run(ApplicationArguments args) {
        Thread.ofVirtual().name("trade-calendar-bootstrap").start(() -> {
            LocalDate today = LocalDate.now();
            int currentYear = today.getYear();
            try {
                if (tradeCalendarService.countTradingDays(currentYear) == 0) {
                    log.info("[bootstrap] {} 年交易日历尚无开市日数据，开始异步初始化与同步", currentYear);
                    TradeCalendarSyncResultVO res = tradeCalendarService.syncYear(currentYear, "bootstrap", false);
                    log.info("[bootstrap] {} 年交易日历引导结果: {}", currentYear, res.getMessage());
                }
                // 若当前已进入 12 月 5 日及之后，顺带检查次年日历是否可预拉取
                int nextYear = currentYear + 1;
                if (today.getMonthValue() == 12 && today.getDayOfMonth() >= 5
                        && tradeCalendarService.countTradingDays(nextYear) == 0) {
                    TradeCalendarSyncResultVO nextRes = tradeCalendarService.syncYear(nextYear, "bootstrap", false);
                    log.info("[bootstrap] {} 年次年交易日历预拉取结果: {}", nextYear, nextRes.getMessage());
                }
            } catch (Exception ex) {
                log.warn("[bootstrap] 交易日历启动引导失败（可在系统管理-交易日历手工同步）: {}", ex.getMessage());
            }
        });
    }
}
