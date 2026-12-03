package com.sam.invest.common.lock;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 基于 Redis 的分布式并发锁注解（Order 优先于 @Transactional，确保锁包裹整个事务边界）。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface DistributedLock {

    /** 锁键前缀 */
    String prefix() default "sam:lock:";

    /** 锁键后缀（支持 SpEL，例如 #planId、#reqVO.id 或字面量 'batch-confirm'） */
    String key();

    /** 等待获取锁的最长毫秒数，<= 0 表示快速失败不等待 */
    long waitMs() default 3000L;

    /** 锁自动过期租约（毫秒），防止节点宕机死锁 */
    long leaseMs() default 30000L;

    /** 获取锁失败时的错误提示 */
    String message() default "当前操作正在处理中，请勿重复并发提交";
}
