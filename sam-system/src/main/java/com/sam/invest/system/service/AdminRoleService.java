package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.role.vo.RoleMenuAssignReqVO;
import com.sam.invest.system.controller.role.vo.RolePageReqVO;
import com.sam.invest.system.controller.role.vo.RoleRespVO;
import com.sam.invest.system.controller.role.vo.RoleSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;

import java.util.List;

/**
 * 角色服务：角色 CRUD、启停、菜单权限分配。
 */
public interface AdminRoleService {

    /** 启用角色列表（用户管理下拉用，按 sort 升序） */
    List<SysRoleDO> getEnabledRoles();

    /** 角色分页 */
    PageResult<RoleRespVO> getRolePage(RolePageReqVO pageReqVO);

    /** 创建角色（角色编码唯一） */
    Long createRole(RoleSaveReqVO reqVO);

    /** 更新角色（内置 super_admin 受保护） */
    void updateRole(RoleSaveReqVO reqVO);

    /** 启停角色（内置 super_admin 受保护） */
    void updateRoleStatus(Long id, Integer status);

    /** 删除角色（内置 super_admin 受保护；已分配用户的角色须先解绑） */
    void deleteRole(Long id);

    /** 角色已授权菜单 ID 集合（分配弹窗回显用） */
    List<Long> getRoleMenuIds(Long roleId);

    /** 全量覆盖角色-菜单授权 */
    void assignRoleMenus(RoleMenuAssignReqVO reqVO);
}
