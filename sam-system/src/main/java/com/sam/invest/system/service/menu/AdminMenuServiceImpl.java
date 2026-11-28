package com.sam.invest.system.service.menu;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.system.controller.menu.vo.MenuSaveReqVO;
import com.sam.invest.system.controller.menu.vo.MenuTreeRespVO;
import com.sam.invest.system.dal.dataobject.SysMenuDO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysRoleMenuDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.mysql.SysMenuMapper;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysRoleMenuMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminMenuService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 超级管理员角色编码 {@link #SUPER_ADMIN_CODE} 拥有全部权限（permission 返回 *）。
 */
@Service
@RequiredArgsConstructor
public class AdminMenuServiceImpl implements AdminMenuService {

    public static final String SUPER_ADMIN_CODE = "super_admin";
    public static final String PERMISSION_ALL = "*";

    private final SysMenuMapper menuMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysRoleMapper roleMapper;

    @Override
    public List<MenuTreeRespVO> getMenuTree() {
        return buildTree(menuMapper.selectList(new LambdaQueryWrapper<SysMenuDO>()
                .eq(SysMenuDO::getStatus, 0)));
    }

    @Override
    public List<MenuTreeRespVO> getMenuTreeByUserId(Long userId) {
        if (isSuperAdmin(userId)) {
            return buildTree(menuMapper.selectList(new LambdaQueryWrapper<SysMenuDO>()
                    .eq(SysMenuDO::getStatus, 0)
                    .in(SysMenuDO::getType, "D", "M")));
        }
        Set<Long> menuIds = selectMenuIdsOfUser(userId);
        if (menuIds.isEmpty()) {
            return List.of();
        }
        return buildTree(menuMapper.selectList(new LambdaQueryWrapper<SysMenuDO>()
                .eq(SysMenuDO::getStatus, 0)
                .in(SysMenuDO::getType, "D", "M")
                .in(SysMenuDO::getId, menuIds)));
    }

    @Override
    public Set<String> getPermissionSetByUserId(Long userId) {
        if (isSuperAdmin(userId)) {
            return Set.of(PERMISSION_ALL);
        }
        Set<Long> menuIds = selectMenuIdsOfUser(userId);
        if (menuIds.isEmpty()) {
            return Set.of();
        }
        return menuMapper.selectList(new LambdaQueryWrapper<SysMenuDO>()
                        .eq(SysMenuDO::getStatus, 0)
                        .in(SysMenuDO::getId, menuIds)).stream()
                .map(SysMenuDO::getPermission)
                .filter(StringUtils::hasText)
                .collect(Collectors.toSet());
    }

    @Override
    public Set<String> getRoleCodeSetByUserId(Long userId) {
        List<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, userId)).stream()
                .map(SysUserRoleDO::getRoleId).toList();
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        return roleMapper.selectList(new LambdaQueryWrapper<SysRoleDO>()
                        .eq(SysRoleDO::getStatus, 0)
                        .in(SysRoleDO::getId, roleIds)).stream()
                .map(SysRoleDO::getCode)
                .collect(Collectors.toSet());
    }

    @Override
    public Long saveMenu(MenuSaveReqVO reqVO) {
        if (reqVO.getId() == null) {
            SysMenuDO menu = new SysMenuDO();
            copyFromReq(reqVO, menu);
            menuMapper.insert(menu);
            return menu.getId();
        }
        SysMenuDO exists = menuMapper.selectById(reqVO.getId());
        if (exists == null) {
            throw ErrorCodeConstants.MENU_NOT_EXISTS.exception();
        }
        if (Objects.equals(reqVO.getId(), reqVO.getParentId())) {
            throw ErrorCodeConstants.MENU_PARENT_INVALID.exception();
        }
        copyFromReq(reqVO, exists);
        exists.setUpdater(getUsernameOrSystem());
        menuMapper.updateById(exists);
        return exists.getId();
    }

    private void copyFromReq(MenuSaveReqVO reqVO, SysMenuDO menu) {
        menu.setName(reqVO.getName());
        menu.setPermission(reqVO.getPermission());
        menu.setType(reqVO.getType());
        menu.setParentId(reqVO.getParentId());
        menu.setPath(reqVO.getPath());
        menu.setComponent(reqVO.getComponent());
        menu.setIcon(reqVO.getIcon());
        menu.setSort(reqVO.getSort());
        menu.setStatus(reqVO.getStatus() == null ? 0 : reqVO.getStatus());
    }

    private boolean isSuperAdmin(Long userId) {
        return getRoleCodeSetByUserId(userId).contains(SUPER_ADMIN_CODE);
    }

    private Set<Long> selectMenuIdsOfUser(Long userId) {
        Set<Long> roleIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, userId)).stream()
                .map(SysUserRoleDO::getRoleId).collect(Collectors.toSet());
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenuDO>()
                        .in(SysRoleMenuDO::getRoleId, roleIds)).stream()
                .map(SysRoleMenuDO::getMenuId).collect(Collectors.toSet());
    }

    private List<MenuTreeRespVO> buildTree(List<SysMenuDO> menus) {
        Map<Long, List<MenuTreeRespVO>> byParent = menus.stream()
                .map(this::toTreeVO)
                .collect(Collectors.groupingBy(MenuTreeRespVO::getParentId));
        return buildChildren(byParent, 0L);
    }

    private List<MenuTreeRespVO> buildChildren(Map<Long, List<MenuTreeRespVO>> byParent, Long parentId) {
        List<MenuTreeRespVO> children = byParent.getOrDefault(parentId, List.of()).stream()
                .sorted(Comparator.comparing(MenuTreeRespVO::getSort, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        children.forEach(node -> node.setChildren(buildChildren(byParent, node.getId())));
        return children;
    }

    private MenuTreeRespVO toTreeVO(SysMenuDO menu) {
        MenuTreeRespVO vo = new MenuTreeRespVO();
        vo.setId(menu.getId());
        vo.setName(menu.getName());
        vo.setType(menu.getType());
        vo.setParentId(menu.getParentId());
        vo.setPermission(menu.getPermission());
        vo.setPath(menu.getPath());
        vo.setComponent(menu.getComponent());
        vo.setIcon(menu.getIcon());
        vo.setSort(menu.getSort());
        vo.setStatus(menu.getStatus());
        return vo;
    }
}
