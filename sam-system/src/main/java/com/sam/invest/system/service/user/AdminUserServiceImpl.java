package com.sam.invest.system.service.user;

import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.user.vo.MfaSetupRespVO;
import com.sam.invest.system.controller.user.vo.ProfileChangePasswordReqVO;
import com.sam.invest.system.controller.user.vo.ProfileRespVO;
import com.sam.invest.system.controller.user.vo.ProfileUpdateReqVO;
import com.sam.invest.system.controller.user.vo.UserPageReqVO;
import com.sam.invest.system.controller.user.vo.UserRespVO;
import com.sam.invest.system.controller.user.vo.UserSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminUserService;
import com.sam.invest.system.service.auth.LoginSecurityService;
import com.sam.invest.system.service.auth.PasswordPolicyService;
import com.sam.invest.system.service.auth.TotpService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    /** 新建用户默认强密码，首次登录后需修改 */
    public static final String DEFAULT_PASSWORD = "Sam@2026!";
    private static final String MFA_SETUP_PREFIX = "sam:auth:mfa:setup:";

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final PasswordPolicyService passwordPolicyService;
    private final LoginSecurityService loginSecurityService;
    private final TotpService totpService;
    private final StringRedisTemplate stringRedisTemplate;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public PageResult<UserRespVO> getUserPage(UserPageReqVO pageReqVO) {
        Page<SysUserDO> page = userMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<SysUserDO>()
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(SysUserDO::getUsername, pageReqVO.getKeyword())
                                .or().like(SysUserDO::getNickname, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getStatus() != null, SysUserDO::getStatus, pageReqVO.getStatus())
                        .eq(StringUtils.hasText(pageReqVO.getOrgCode()), SysUserDO::getOrgCode, pageReqVO.getOrgCode())
                        .orderByDesc(SysUserDO::getId));
        List<UserRespVO> list = page.getRecords().stream().map(this::toRespVO).toList();
        return PageResult.of(page.getTotal(), list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createUser(UserSaveReqVO reqVO) {
        if (userMapper.selectByUsername(reqVO.getUsername()) != null) {
            throw ErrorCodeConstants.USER_USERNAME_DUPLICATE.exception();
        }
        validateRoleIds(reqVO.getRoleIds());
        SysUserDO user = new SysUserDO();
        user.setUsername(reqVO.getUsername());
        user.setNickname(reqVO.getNickname());
        user.setMobile(reqVO.getMobile());
        user.setEmail(reqVO.getEmail());
        user.setOrgCode(StringUtils.hasText(reqVO.getOrgCode()) ? reqVO.getOrgCode().trim().toUpperCase() : "HQ");
        user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
        user.setStatus(0);
        user.setPasswordUpdateTime(LocalDateTime.now());
        user.setMustChangePassword(1);
        user.setMfaEnabled(0);
        user.setCreator(getUsernameOrSystem());
        user.setUpdater(getUsernameOrSystem());
        userMapper.insert(user);
        saveUserRoles(user.getId(), reqVO.getRoleIds());
        return user.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateUser(UserSaveReqVO reqVO) {
        SysUserDO user = requireUser(reqVO.getId());
        validateRoleIds(reqVO.getRoleIds());
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, user.getId())
                .set(SysUserDO::getNickname, reqVO.getNickname())
                .set(SysUserDO::getMobile, reqVO.getMobile())
                .set(SysUserDO::getEmail, reqVO.getEmail())
                .set(SysUserDO::getOrgCode, StringUtils.hasText(reqVO.getOrgCode())
                        ? reqVO.getOrgCode().trim().toUpperCase()
                        : (StringUtils.hasText(user.getOrgCode()) ? user.getOrgCode() : "HQ"))
                .set(SysUserDO::getUpdater, getUsernameOrSystem()));
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRoleDO>().eq(SysUserRoleDO::getUserId, user.getId()));
        saveUserRoles(user.getId(), reqVO.getRoleIds());
    }

    @Override
    public void updateUserStatus(Long id, Integer status) {
        SysUserDO user = requireUser(id);
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, user.getId())
                .set(SysUserDO::getStatus, status)
                .set(SysUserDO::getUpdater, getUsernameOrSystem()));
        if (Integer.valueOf(1).equals(status)) {
            StpUtil.kickout(id);
        }
    }

    @Override
    public void resetPassword(Long id, String newPassword) {
        SysUserDO user = requireUser(id);
        passwordPolicyService.validateComplexity(user.getUsername(), newPassword);
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, user.getId())
                .set(SysUserDO::getPassword, passwordEncoder.encode(newPassword))
                .set(SysUserDO::getPasswordUpdateTime, LocalDateTime.now())
                .set(SysUserDO::getMustChangePassword, 1)
                .set(SysUserDO::getUpdater, getUsernameOrSystem()));
        loginSecurityService.clearFailures(user.getUsername());
        StpUtil.kickout(id);
    }

    @Override
    public void unlockUser(Long id) {
        SysUserDO user = requireUser(id);
        loginSecurityService.clearFailures(user.getUsername());
    }

    @Override
    public ProfileRespVO getOwnProfile(Long userId) {
        SysUserDO user = requireUser(userId);
        List<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, userId)).stream()
                .map(SysUserRoleDO::getRoleId).toList();
        Map<Long, String> roleNameMap = roleIds.isEmpty() ? Map.of() : roleMapper.selectBatchIds(roleIds).stream()
                .collect(Collectors.toMap(SysRoleDO::getId, SysRoleDO::getName));
        PasswordPolicyService.PasswordExpiryStatus expiry = passwordPolicyService.checkExpiry(user);

        ProfileRespVO vo = new ProfileRespVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setMobile(user.getMobile());
        vo.setEmail(user.getEmail());
        vo.setRoleNames(roleIds.stream().map(id -> roleNameMap.getOrDefault(id, String.valueOf(id))).toList());
        vo.setCreateTime(user.getCreateTime());
        vo.setPasswordUpdateTime(user.getPasswordUpdateTime());
        vo.setPasswordExpired(expiry.expired());
        vo.setPasswordExpiringSoon(expiry.expiringSoon());
        vo.setPasswordExpireDaysLeft(expiry.daysLeft());
        vo.setMustChangePassword(expiry.mustChange());
        vo.setMfaEnabled(Integer.valueOf(1).equals(user.getMfaEnabled()));
        vo.setPasswordPolicyDesc(passwordPolicyService.describePolicy());
        return vo;
    }

    @Override
    public void updateOwnProfile(Long userId, ProfileUpdateReqVO reqVO) {
        SysUserDO user = requireUser(userId);
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, userId)
                .set(SysUserDO::getNickname, reqVO.getNickname().trim())
                .set(SysUserDO::getMobile, reqVO.getMobile())
                .set(SysUserDO::getEmail, reqVO.getEmail())
                .set(SysUserDO::getUpdater, user.getUsername()));
    }

    @Override
    public void changeOwnPassword(Long userId, ProfileChangePasswordReqVO reqVO) {
        SysUserDO user = requireUser(userId);
        if (!passwordEncoder.matches(reqVO.getOldPassword(), user.getPassword())) {
            throw ErrorCodeConstants.OLD_PASSWORD_ERROR.exception();
        }
        if (passwordEncoder.matches(reqVO.getNewPassword(), user.getPassword())) {
            throw ErrorCodeConstants.PASSWORD_SAME_AS_OLD.exception();
        }
        passwordPolicyService.validateComplexity(user.getUsername(), reqVO.getNewPassword());
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, userId)
                .set(SysUserDO::getPassword, passwordEncoder.encode(reqVO.getNewPassword()))
                .set(SysUserDO::getPasswordUpdateTime, LocalDateTime.now())
                .set(SysUserDO::getMustChangePassword, 0)
                .set(SysUserDO::getUpdater, user.getUsername()));
    }

    @Override
    public MfaSetupRespVO setupOwnMfa(Long userId) {
        SysUserDO user = requireUser(userId);
        String secret = totpService.generateSecret();
        stringRedisTemplate.opsForValue().set(MFA_SETUP_PREFIX + userId, secret, Duration.ofMinutes(5));
        String uri = totpService.buildOtpAuthUri(user.getUsername(), secret);
        String qr = totpService.renderQrSvgDataUri(uri);
        return new MfaSetupRespVO(secret, uri, qr);
    }

    @Override
    public void enableOwnMfa(Long userId, String code) {
        SysUserDO user = requireUser(userId);
        String secret = stringRedisTemplate.opsForValue().get(MFA_SETUP_PREFIX + userId);
        if (!StringUtils.hasText(secret)) {
            throw new ServiceException(ErrorCodeConstants.MFA_CODE_INVALID.getCode(), "MFA 绑定会话已过期，请重新生成二维码");
        }
        if (!totpService.verifyCode(userId, secret, code)) {
            throw ErrorCodeConstants.MFA_CODE_INVALID.exception();
        }
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, userId)
                .set(SysUserDO::getMfaEnabled, 1)
                .set(SysUserDO::getMfaSecret, secret)
                .set(SysUserDO::getUpdater, user.getUsername()));
        stringRedisTemplate.delete(MFA_SETUP_PREFIX + userId);
    }

    @Override
    public void disableOwnMfa(Long userId, String password, String code) {
        SysUserDO user = requireUser(userId);
        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw ErrorCodeConstants.OLD_PASSWORD_ERROR.exception();
        }
        if (Integer.valueOf(1).equals(user.getMfaEnabled())
                && !totpService.verifyCode(userId, user.getMfaSecret(), code)) {
            throw ErrorCodeConstants.MFA_CODE_INVALID.exception();
        }
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, userId)
                .set(SysUserDO::getMfaEnabled, 0)
                .set(SysUserDO::getMfaSecret, null)
                .set(SysUserDO::getUpdater, user.getUsername()));
    }

    private void saveUserRoles(Long userId, List<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        roleIds.forEach(roleId -> {
            SysUserRoleDO rel = new SysUserRoleDO();
            rel.setUserId(userId);
            rel.setRoleId(roleId);
            userRoleMapper.insert(rel);
        });
    }

    private void validateRoleIds(List<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        Set<Long> validIds = roleMapper.selectList(new LambdaQueryWrapper<SysRoleDO>()).stream()
                .map(SysRoleDO::getId).collect(Collectors.toSet());
        roleIds.stream().filter(id -> !validIds.contains(id))
                .findAny()
                .ifPresent(id -> { throw new ServiceException(400, "角色不存在: " + id); });
    }

    private SysUserDO requireUser(Long id) {
        SysUserDO user = userMapper.selectById(id);
        if (user == null) {
            throw ErrorCodeConstants.USER_NOT_EXISTS.exception();
        }
        return user;
    }

    private UserRespVO toRespVO(SysUserDO user) {
        UserRespVO vo = new UserRespVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setMobile(user.getMobile());
        vo.setEmail(user.getEmail());
        vo.setOrgCode(StringUtils.hasText(user.getOrgCode()) ? user.getOrgCode() : "HQ");
        vo.setStatus(user.getStatus());
        vo.setCreateTime(user.getCreateTime());
        vo.setPasswordUpdateTime(user.getPasswordUpdateTime());
        vo.setMustChangePassword(user.getMustChangePassword());
        vo.setMfaEnabled(user.getMfaEnabled());
        long lockRemain = loginSecurityService.getLockRemainMinutes(user.getUsername());
        vo.setLocked(lockRemain > 0);
        vo.setLockRemainMinutes(lockRemain);
        vo.setRoleIds(userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, user.getId())).stream()
                .map(SysUserRoleDO::getRoleId).toList());
        return vo;
    }
}
