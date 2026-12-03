package com.sam.invest.common.lock;

import com.sam.invest.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 基于 Redis {@code SET NX PX} + Lua 原子释放的分布式并发锁服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DistributedLockService {

    private static final long RETRY_SLEEP_MS = 35L;
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 尝试获取分布式锁，成功返回锁令牌（释放时需原样传入），失败返回 {@code null}。
     */
    public String tryLock(String lockKey, long waitMs, long leaseMs) {
        String token = UUID.randomUUID().toString();
        long deadline = System.currentTimeMillis() + Math.max(0L, waitMs);
        Duration lease = Duration.ofMillis(Math.max(1000L, leaseMs));
        while (true) {
            Boolean ok = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, lease);
            if (Boolean.TRUE.equals(ok)) {
                return token;
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(RETRY_SLEEP_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    /**
     * 原子释放锁（校验持有令牌一致才删除，避免误删超时后已被其他线程持有的锁）。
     */
    public void unlock(String lockKey, String token) {
        if (token == null) {
            return;
        }
        try {
            stringRedisTemplate.execute(UNLOCK_SCRIPT, List.of(lockKey), token);
        } catch (Exception ex) {
            log.warn("[unlock] release failed key={}: {}", lockKey, ex.getMessage());
        }
    }

    /**
     * 在分布式锁保护下执行有返回值的业务逻辑；获取超时抛出 409 并发冲突异常。
     */
    public <T> T executeWithLock(String lockKey, long waitMs, long leaseMs, String busyMsg, Supplier<T> action) {
        String token = tryLock(lockKey, waitMs, leaseMs);
        if (token == null) {
            throw new ServiceException(409, busyMsg);
        }
        try {
            return action.get();
        } finally {
            unlock(lockKey, token);
        }
    }

    /**
     * 定时任务专用：非阻塞抢锁（waitMs=0），未抢到说明已有其他集群节点在执行，直接跳过并返回 false。
     */
    public boolean tryRunWithLock(String lockKey, long leaseMs, Runnable action) {
        String token = tryLock(lockKey, 0L, leaseMs);
        if (token == null) {
            log.info("[tryRunWithLock] 未抢到锁，跳过本轮执行 key={}", lockKey);
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            unlock(lockKey, token);
        }
    }
}
