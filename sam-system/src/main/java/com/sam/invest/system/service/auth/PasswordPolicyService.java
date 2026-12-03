package com.sam.invest.system.service.auth;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.enums.ErrorCodeConstants;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 密码安全策略服务：复杂度校验与有效期（过期 / 临期提醒）计算。
 */
@Service
public class PasswordPolicyService {

    @Getter
    @Value("${sam.security.password.min-length:8}")
    private int minLength;

    @Value("${sam.security.password.require-upper:true}")
    private boolean requireUpper;

    @Value("${sam.security.password.require-lower:true}")
    private boolean requireLower;

    @Value("${sam.security.password.require-digit:true}")
    private boolean requireDigit;

    @Value("${sam.security.password.require-special:true}")
    private boolean requireSpecial;

    @Getter
    @Value("${sam.security.password.max-age-days:90}")
    private int maxAgeDays;

    @Value("${sam.security.password.warn-before-days:15}")
    private int warnBeforeDays;

    /**
     * 校验密码复杂度：长度、大小写、数字、特殊字符以及不得包含用户名。
     */
    public void validateComplexity(String username, String password) {
        if (!StringUtils.hasText(password) || password.length() < minLength || password.length() > 32) {
            throw new ServiceException(ErrorCodeConstants.PASSWORD_COMPLEXITY_INVALID.getCode(),
                    "密码长度需在 " + minLength + "~32 位之间");
        }
        List<String> missing = new ArrayList<>();
        boolean hasUpper = false, hasLower = false, hasDigit = false, hasSpecial = false;
        for (char c : password.toCharArray()) {
            if (Character.isUpperCase(c)) hasUpper = true;
            else if (Character.isLowerCase(c)) hasLower = true;
            else if (Character.isDigit(c)) hasDigit = true;
            else if (!Character.isWhitespace(c)) hasSpecial = true;
        }
        if (requireUpper && !hasUpper) missing.add("大写字母");
        if (requireLower && !hasLower) missing.add("小写字母");
        if (requireDigit && !hasDigit) missing.add("数字");
        if (requireSpecial && !hasSpecial) missing.add("特殊字符");
        if (!missing.isEmpty()) {
            throw new ServiceException(ErrorCodeConstants.PASSWORD_COMPLEXITY_INVALID.getCode(),
                    "密码至少需包含：" + String.join("、", missing));
        }
        if (StringUtils.hasText(username)
                && password.toLowerCase(Locale.ROOT).contains(username.toLowerCase(Locale.ROOT))) {
            throw new ServiceException(ErrorCodeConstants.PASSWORD_COMPLEXITY_INVALID.getCode(),
                    "密码不能包含登录账号名");
        }
    }

    /** 计算当前密码有效期状态 */
    public PasswordExpiryStatus checkExpiry(SysUserDO user) {
        boolean mustChange = Integer.valueOf(1).equals(user.getMustChangePassword());
        if (maxAgeDays <= 0) {
            return new PasswordExpiryStatus(mustChange, false, 9999L, mustChange);
        }
        LocalDateTime updatedAt = user.getPasswordUpdateTime() != null
                ? user.getPasswordUpdateTime()
                : user.getCreateTime();
        if (updatedAt == null) {
            return new PasswordExpiryStatus(mustChange, false, (long) maxAgeDays, mustChange);
        }
        long elapsedDays = Math.max(0L, Duration.between(updatedAt, LocalDateTime.now()).toDays());
        long daysLeft = maxAgeDays - elapsedDays;
        boolean ageExpired = daysLeft <= 0;
        boolean expired = mustChange || ageExpired;
        boolean expiringSoon = !expired && daysLeft <= warnBeforeDays;
        return new PasswordExpiryStatus(expired, expiringSoon, Math.max(0L, daysLeft), mustChange);
    }

    public String describePolicy() {
        return "长度 " + minLength + "~32 位，需同时包含大小写字母、数字与特殊字符，有效期 " + maxAgeDays + " 天";
    }

    public record PasswordExpiryStatus(
            boolean expired,
            boolean expiringSoon,
            long daysLeft,
            boolean mustChange
    ) {
    }
}
