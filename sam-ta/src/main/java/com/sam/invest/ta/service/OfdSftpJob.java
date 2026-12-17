package com.sam.invest.ta.service;

import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.system.service.TradeCalendarService;
import com.sam.invest.ta.service.ofd.OfdSftpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 中登 / 外接 TA SFTP 与前置机定时自动收发调度任务（Redis 分布式锁防多实例重复执行）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OfdSftpJob {

    private final OfdSftpProperties properties;
    private final OfdSftpService sftpService;
    private final TradeCalendarService tradeCalendarService;
    private final DistributedLockService lockService;

    @Scheduled(cron = "${sam.ta.sftp.send-cron:0 30 16 * * ?}")
    public void scheduledPushDailyBatch() {
        if (!properties.isEnabled()) {
            return;
        }
        LocalDate today = LocalDate.now();
        if (!tradeCalendarService.isTradingDay(today)) {
            return;
        }
        lockService.tryRunWithLock("sam:lock:job:ofd-sftp-push", 120_000L, () -> {
            log.info("[ofdSftpJob] starting scheduled OFD push for {}", today);
            sftpService.pushDailyBatch(today, true, true, true, properties.getAutoFormat(), "sftp-job");
        });
    }

    @Scheduled(cron = "${sam.ta.sftp.receive-cron:0 45 17 * * ?}")
    public void scheduledPullAndProcess() {
        if (!properties.isEnabled()) {
            return;
        }
        LocalDate today = LocalDate.now();
        if (!tradeCalendarService.isTradingDay(today)) {
            return;
        }
        lockService.tryRunWithLock("sam:lock:job:ofd-sftp-pull", 120_000L, () -> {
            log.info("[ofdSftpJob] starting scheduled OFD pull for {}", today);
            sftpService.pullAndProcess("sftp-job");
        });
    }
}
