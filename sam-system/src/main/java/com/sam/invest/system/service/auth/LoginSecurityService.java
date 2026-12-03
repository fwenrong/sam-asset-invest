package com.sam.invest.system.service.auth;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Redis 的登录安全风控：连续失败计数、自动锁定与验证码触发阈值。
 */
@Service
@RequiredArgsConstructor
public class LoginSecurityService {

    private static final String FAIL_KEY_PREFIX = "sam:auth:fail:";
    private static final String LOCK_KEY_PREFIX = "sam:auth:lock:";

    private final StringRedisTemplate stringRedisTemplate;

    @Getter
    @Value("${sam.security.login.max-fail-count:5}")
    private int maxFailCount;

    @Getter
    @Value("${sam.security.login.lock-minutes:15}")
    private int lockMinutes;

    @Value("${sam.security.login.captcha-fail-threshold:1}")
    private int captchaFailThreshold;

    /** 返回账号锁定剩余分钟数，未锁定返回 0 */
    public long getLockRemainMinutes(String username) {
        if (!StringUtils.hasText(username)) {
            return 0L;
        }
        Long ttlSec = stringRedisTemplate.getExpire(LOCK_KEY_PREFIX + username, TimeUnit.SECONDS);
        if (ttlSec == null || ttlSec <= 0) {
            return 0L;
        }
        return (ttlSec + 59) / 60;
    }

    public int getFailCount(String username) {
        if (!StringUtils.hasText(username)) {
            return 0;
        }
        String raw = stringRedisTemplate.opsForValue().get(FAIL_KEY_PREFIX + username);
        if (!StringUtils.hasText(raw)) {
            return 0;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /**
     * 判断本次登录是否必须校验图片验证码：
     * 1) 前端主动传入了验证码字段，或 2) threshold<=0（如生产全强制），或 3) 失败次数已达阈值。
     */
    public boolean shouldVerifyCaptcha(String username, boolean captchaSupplied) {
        if (captchaSupplied || captchaFailThreshold <= 0) {
            return true;
        }
        return getFailCount(username) >= captchaFailThreshold;
    }

    /** 记录一次密码/账号失败，返回剩余尝试次数（<= 0 表示已触发锁定） */
    public int recordFailure(String username) {
        if (!StringUtils.hasText(username)) {
            return maxFailCount;
        }
        String failKey = FAIL_KEY_PREFIX + username;
        Duration window = Duration.ofMinutes(Math.max(1, lockMinutes));
        Long count = stringRedisTemplate.opsForValue().increment(failKey);
        stringRedisTemplate.expire(failKey, window);
        int cur = count == null ? 1 : count.intValue();
        if (cur >= maxFailCount) {
            stringRedisTemplate.opsForValue().set(LOCK_KEY_PREFIX + username, "1", window);
            return 0;
        }
        return Math.max(0, maxFailCount - cur);
    }

    public void clearFailures(String username) {
        if (!StringUtils.hasText(username)) {
            return;
        }
        stringRedisTemplate.delete(FAIL_KEY_PREFIX + username);
        stringRedisTemplate.delete(LOCK_KEY_PREFIX + username);
    }
}
