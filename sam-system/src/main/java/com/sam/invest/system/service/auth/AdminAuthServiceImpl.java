package com.sam.invest.system.service.auth;

import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.system.controller.auth.vo.AuthCaptchaRespVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginReqVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginRespVO;
import com.sam.invest.system.controller.auth.vo.AuthMfaVerifyReqVO;
import com.sam.invest.system.controller.auth.vo.AuthPermissionInfoRespVO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminAuthService;
import com.sam.invest.system.service.AdminMenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * 基于 Sa-Token + Redis 的认证实现：集成图形验证码、失败锁定、密码有效期检测与 TOTP MFA 二次验证。
 */
@Service
@RequiredArgsConstructor
public class AdminAuthServiceImpl implements AdminAuthService {

    private static final String MFA_TICKET_PREFIX = "sam:auth:mfa:ticket:";
    private static final Duration MFA_TICKET_TTL = Duration.ofMinutes(3);

    private final SysUserMapper userMapper;
    private final AdminMenuService menuService;
    private final CaptchaService captchaService;
    private final LoginSecurityService loginSecurityService;
    private final PasswordPolicyService passwordPolicyService;
    private final TotpService totpService;
    private final StringRedisTemplate stringRedisTemplate;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public AuthCaptchaRespVO createCaptcha(String username) {
        CaptchaService.CaptchaImage img = captchaService.generate();
        boolean required = loginSecurityService.shouldVerifyCaptcha(username, true);
        return new AuthCaptchaRespVO(img.captchaId(), img.imageBase64(), required, img.defaultCode());
    }

    @Override
    public AuthLoginRespVO login(AuthLoginReqVO reqVO) {
        String username = reqVO.getUsername().trim();

        // 1. 登录失败锁定检查
        long lockRemain = loginSecurityService.getLockRemainMinutes(username);
        if (lockRemain > 0) {
            throw new ServiceException(ErrorCodeConstants.USER_LOCKED.getCode(),
                    "账号因连续登录失败已锁定，请 " + lockRemain + " 分钟后再试或联系管理员解锁");
        }

        // 2. 图形验证码校验（提交了验证码或命中强制阈值时校验）
        boolean supplied = StringUtils.hasText(reqVO.getCaptchaId()) || StringUtils.hasText(reqVO.getCaptchaCode());
        if (loginSecurityService.shouldVerifyCaptcha(username, supplied)) {
            if (!supplied) {
                throw ErrorCodeConstants.CAPTCHA_REQUIRED.exception();
            }
            if (!captchaService.verifyAndConsume(reqVO.getCaptchaId(), reqVO.getCaptchaCode())) {
                throw ErrorCodeConstants.CAPTCHA_INVALID.exception();
            }
        }

        // 3. 账号与密码校验（失败累加 Redis 计数并触发锁定）
        SysUserDO user = userMapper.selectByUsername(username);
        if (user == null || !passwordEncoder.matches(reqVO.getPassword(), user.getPassword())) {
            int remain = loginSecurityService.recordFailure(username);
            if (remain <= 0) {
                throw new ServiceException(ErrorCodeConstants.USER_LOCKED.getCode(),
                        "连续登录失败已达上限，账号锁定 " + loginSecurityService.getLockMinutes() + " 分钟");
            }
            throw new ServiceException(ErrorCodeConstants.USER_PASSWORD_ERROR.getCode(),
                    "账号或密码不正确（还剩 " + remain + " 次尝试机会）");
        }
        if (user.getStatus() != 0) {
            throw ErrorCodeConstants.USER_DISABLED.exception();
        }

        loginSecurityService.clearFailures(username);

        // 4. 若用户开启了 MFA，需先经过 TOTP 二次认证
        if (Integer.valueOf(1).equals(user.getMfaEnabled()) && StringUtils.hasText(user.getMfaSecret())) {
            if (StringUtils.hasText(reqVO.getMfaCode())) {
                if (!totpService.verifyCode(user.getId(), user.getMfaSecret(), reqVO.getMfaCode())) {
                    throw ErrorCodeConstants.MFA_CODE_INVALID.exception();
                }
            } else {
                String ticket = UUID.randomUUID().toString().replace("-", "");
                stringRedisTemplate.opsForValue().set(
                        MFA_TICKET_PREFIX + ticket,
                        String.valueOf(user.getId()),
                        MFA_TICKET_TTL);
                return AuthLoginRespVO.builder()
                        .userId(user.getId())
                        .mfaRequired(true)
                        .mfaTicket(ticket)
                        .build();
            }
        }

        return completeLogin(user);
    }

    @Override
    public AuthLoginRespVO verifyMfa(AuthMfaVerifyReqVO reqVO) {
        String userIdStr = stringRedisTemplate.opsForValue().get(MFA_TICKET_PREFIX + reqVO.getMfaTicket().trim());
        if (!StringUtils.hasText(userIdStr)) {
            throw ErrorCodeConstants.MFA_TICKET_INVALID.exception();
        }
        long userId = Long.parseLong(userIdStr);
        SysUserDO user = userMapper.selectById(userId);
        if (user == null) {
            throw ErrorCodeConstants.USER_NOT_EXISTS.exception();
        }
        if (user.getStatus() != 0) {
            throw ErrorCodeConstants.USER_DISABLED.exception();
        }
        if (!totpService.verifyCode(user.getId(), user.getMfaSecret(), reqVO.getMfaCode())) {
            throw ErrorCodeConstants.MFA_CODE_INVALID.exception();
        }
        stringRedisTemplate.delete(MFA_TICKET_PREFIX + reqVO.getMfaTicket().trim());
        return completeLogin(user);
    }

    private AuthLoginRespVO completeLogin(SysUserDO user) {
        StpUtil.login(user.getId());
        PasswordPolicyService.PasswordExpiryStatus expiry = passwordPolicyService.checkExpiry(user);
        return AuthLoginRespVO.builder()
                .userId(user.getId())
                .tokenName(StpUtil.getTokenName())
                .tokenValue(StpUtil.getTokenValue())
                .mfaRequired(false)
                .passwordExpired(expiry.expired())
                .passwordExpiringSoon(expiry.expiringSoon())
                .passwordExpireDaysLeft(expiry.daysLeft())
                .mustChangePassword(expiry.mustChange())
                .build();
    }

    @Override
    public void logout() {
        StpUtil.logout();
    }

    @Override
    public AuthPermissionInfoRespVO getPermissionInfo() {
        long userId = StpUtil.getLoginIdAsLong();
        SysUserDO user = userMapper.selectById(userId);
        if (user == null) {
            throw ErrorCodeConstants.USER_NOT_EXISTS.exception();
        }
        Set<String> roles = menuService.getRoleCodeSetByUserId(userId);
        Set<String> permissions = menuService.getPermissionSetByUserId(userId);
        PasswordPolicyService.PasswordExpiryStatus expiry = passwordPolicyService.checkExpiry(user);
        return AuthPermissionInfoRespVO.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .roles(roles)
                .permissions(permissions)
                .menus(menuService.getMenuTreeByUserId(userId))
                .mfaEnabled(Integer.valueOf(1).equals(user.getMfaEnabled()))
                .passwordExpired(expiry.expired())
                .passwordExpiringSoon(expiry.expiringSoon())
                .passwordExpireDaysLeft(expiry.daysLeft())
                .mustChangePassword(expiry.mustChange())
                .build();
    }
}
