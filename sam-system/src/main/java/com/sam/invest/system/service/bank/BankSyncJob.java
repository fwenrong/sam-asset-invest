package com.sam.invest.system.service.bank;

import com.sam.invest.common.lock.DistributedLockService;
import com.sam.invest.system.service.BankBranchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 银行联行号定时任务：每天凌晨 2 点从配置地址（广发银行网银）增量同步；
 * 启动引导：联行号表为空（首次部署/新库）时异步初始化，不阻塞应用启动。
 */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class BankSyncJob implements ApplicationRunner {

    private final BankBranchService bankBranchService;
    private final DistributedLockService lockService;

    @Scheduled(cron = "0 0 2 * * ?")
    public void syncDaily() {
        lockService.tryRunWithLock("sam:lock:job:bank-sync", 180_000L, () -> {
            try {
                String result = bankBranchService.syncFromUrl("url");
                log.info("[syncDaily] 联行号每日同步完成: {}", result);
            } catch (Exception ex) {
                // 同步失败不影响既有数据，次日重试；可由管理员手工导入兜底
                log.error("[syncDaily] 联行号每日同步失败", ex);
            }
        });
    }

    @Override
    public void run(ApplicationArguments args) {
        // 启动引导异步执行，避免首次部署时阻塞应用启动
        Thread.ofVirtual().name("bank-sync-bootstrap").start(() -> {
            try {
                if (bankBranchService.count() == 0) {
                    log.info("[bootstrap] 银行联行号表为空，开始从配置地址初始化");
                    String result = bankBranchService.syncFromUrl("bootstrap");
                    log.info("[bootstrap] 联行号初始化完成: {}", result);
                }
            } catch (Exception ex) {
                log.warn("[bootstrap] 联行号初始化失败（可稍后手工触发或导入）: {}", ex.getMessage());
            }
        });
    }
}
