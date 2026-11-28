package com.sam.invest.system.framework;

import cn.dev33.satoken.stp.StpInterface;
import com.sam.invest.system.service.AdminMenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Sa-Token 鉴权数据源：返回当前登录用户的权限标识与角色。
 */
@Component
@RequiredArgsConstructor
public class SaPermissionImpl implements StpInterface {

    private final AdminMenuService menuService;

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        return List.copyOf(menuService.getPermissionSetByUserId(Long.parseLong(loginId.toString())));
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        return List.copyOf(menuService.getRoleCodeSetByUserId(Long.parseLong(loginId.toString())));
    }
}
