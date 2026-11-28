package com.sam.invest.system.service.auth;

import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.system.controller.auth.vo.AuthLoginReqVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginRespVO;
import com.sam.invest.system.controller.auth.vo.AuthPermissionInfoRespVO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminAuthService;
import com.sam.invest.system.service.AdminMenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * 基于 Sa-Token 的登录实现：loginId = 用户 ID。super_admin 角色持有通配权限 *。
 */
@Service
@RequiredArgsConstructor
public class AdminAuthServiceImpl implements AdminAuthService {

    private final SysUserMapper userMapper;
    private final AdminMenuService menuService;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public AuthLoginRespVO login(AuthLoginReqVO reqVO) {
        SysUserDO user = userMapper.selectByUsername(reqVO.getUsername());
        if (user == null || !passwordEncoder.matches(reqVO.getPassword(), user.getPassword())) {
            throw ErrorCodeConstants.USER_PASSWORD_ERROR.exception();
        }
        if (user.getStatus() != 0) {
            throw ErrorCodeConstants.USER_DISABLED.exception();
        }
        StpUtil.login(user.getId());
        return AuthLoginRespVO.builder()
                .userId(user.getId())
                .tokenName(StpUtil.getTokenName())
                .tokenValue(StpUtil.getTokenValue())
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
        return AuthPermissionInfoRespVO.builder()
                .userId(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .roles(roles)
                .permissions(permissions)
                .menus(menuService.getMenuTreeByUserId(userId))
                .build();
    }
}
