package com.sam.invest.system.framework;

import cn.dev33.satoken.stp.StpInterface;
import com.sam.invest.system.service.AdminMenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sa-Token 鉴权数据源：返回当前登录用户的权限标识与角色。
 *
 * <p>高并发加固：增加短 TTL（15s）有界本地缓存，避免高并发接口下每次鉴权反复穿透 DB 查询 3~4 张权限表。
 * 多实例/强实时撤销场景可升级为 Redis + 角色/菜单变更广播驱逐。
 */
@Component
@RequiredArgsConstructor
public class SaPermissionImpl implements StpInterface {

    private static final long CACHE_TTL_MS = 15_000L;
    private static final int MAX_CACHE_ENTRIES = 50_000;

    private final AdminMenuService menuService;
    private final ConcurrentHashMap<Long, CachedAuth> cache = new ConcurrentHashMap<>();

    private record CachedAuth(List<String> permissions, List<String> roles, long expireAtMs) {
        boolean isValid(long now) {
            return now < expireAtMs;
        }
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        return getOrLoad(Long.parseLong(loginId.toString())).permissions();
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        return getOrLoad(Long.parseLong(loginId.toString())).roles();
    }

    private CachedAuth getOrLoad(Long userId) {
        long now = System.currentTimeMillis();
        CachedAuth hit = cache.get(userId);
        if (hit != null && hit.isValid(now)) {
            return hit;
        }
        List<String> perms = List.copyOf(menuService.getPermissionSetByUserId(userId));
        List<String> roles = List.copyOf(menuService.getRoleCodeSetByUserId(userId));
        CachedAuth fresh = new CachedAuth(perms, roles, now + CACHE_TTL_MS);
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.clear();
        }
        cache.put(userId, fresh);
        return fresh;
    }
}
