package com.sam.invest.ta.service;

import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.system.service.TradeCalendarService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 日终批处理定时调度链路（Redis 分布式锁防多实例重复执行）：
 * <ul>
 *   <li>15:15 日终行情入库；</li>
 *   <li>15:30 超时未缴款申购单自动撤单解冻；</li>
 *   <li>18:00 交易日 T+1 自动 TA 批量确认与定投扣款；</li>
 *   <li>18:15 产品管理费/托管费日计提；</li>
 *   <li>18:30 日终台账持仓核对与银行对账勾兑。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EodBatchJob {

    private final EodBatchService eodBatchService;
    private final TradeCalendarService tradeCalendarService;
    private final DistributedLockService lockService;

    @Scheduled(cron = "${sam.eod.nav-sync-cron:0 15 15 * * ?}")
    public void scheduledNavSync() {
        LocalDate today = LocalDate.now();
        if (!tradeCalendarService.isTradingDay(today)) {
            return;
        }
        lockService.tryRunWithLock("sam:lock:job:eod-nav-sync", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_NAV_SYNC, today, null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.cancel-unpaid-cron:0 30 15 * * ?}")
    public void scheduledCancelTimeoutUnpaid() {
        lockService.tryRunWithLock("sam:lock:job:eod-cancel-unpaid", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_AUTO_CANCEL_UNPAID, LocalDate.now(), 24, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.raise-settle-cron:0 45 17 * * ?}")
    public void scheduledRaiseSettle() {
        lockService.tryRunWithLock("sam:lock:job:eod-raise-settle", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_RAISE_SETTLE, LocalDate.now(), null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.auto-confirm-cron:0 0 18 * * ?}")
    public void scheduledAutoConfirm() {
        LocalDate today = LocalDate.now();
        if (!tradeCalendarService.isTradingDay(today)) {
            return;
        }
        lockService.tryRunWithLock("sam:lock:job:eod-auto-confirm", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_AUTO_CONFIRM, today, null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.money-fund-cron:0 5 18 * * ?}")
    public void scheduledMoneyFundYield() {
        LocalDate today = LocalDate.now();
        lockService.tryRunWithLock("sam:lock:job:eod-money-fund", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_MONEY_FUND_YIELD, today, null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.holding-snapshot-cron:0 10 18 * * ?}")
    public void scheduledHoldingSnapshot() {
        lockService.tryRunWithLock("sam:lock:job:eod-holding-snapshot", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_HOLDING_SNAPSHOT, LocalDate.now(), null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.fee-accrual-cron:0 15 18 * * ?}")
    public void scheduledFeeAccrual() {
        lockService.tryRunWithLock("sam:lock:job:eod-fee-accrual", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_FEE_ACCRUAL, LocalDate.now(), null, "CRON", "eod-job"));
    }

    @Scheduled(cron = "${sam.eod.reconcile-cron:0 30 18 * * ?}")
    public void scheduledAutoReconcile() {
        lockService.tryRunWithLock("sam:lock:job:eod-reconcile", 120_000L, () ->
                eodBatchService.runStep(EodBatchService.STEP_AUTO_RECONCILE, LocalDate.now(), null, "CRON", "eod-job"));
    }
}
