package com.sam.invest.system.service;

import com.sam.invest.system.controller.menu.vo.MenuSaveReqVO;
import com.sam.invest.system.controller.menu.vo.MenuTreeRespVO;

import java.util.List;
import java.util.Set;

/**
 * 菜单服务。
 */
public interface AdminMenuService {

    /** 全量菜单树（管理页用） */
    List<MenuTreeRespVO> getMenuTree();

    /** 指定用户的可见菜单树（仅启用的目录与菜单，用于前端导航） */
    List<MenuTreeRespVO> getMenuTreeByUserId(Long userId);

    /** 指定用户的权限标识集合（按钮级权限） */
    Set<String> getPermissionSetByUserId(Long userId);

    /** 指定用户的角色编码集合 */
    Set<String> getRoleCodeSetByUserId(Long userId);

    /** 创建/更新菜单（同级名称唯一；父节点须存在且不能选自己） */
    Long saveMenu(MenuSaveReqVO reqVO);

    /** 删除菜单：有子级时拒绝；删除时连带清理角色授权关系（sys_role_menu 物理删） */
    void deleteMenu(Long id);
}
