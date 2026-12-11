package com.sam.invest.system.service.role;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.role.vo.RoleMenuAssignReqVO;
import com.sam.invest.system.controller.role.vo.RolePageReqVO;
import com.sam.invest.system.controller.role.vo.RoleRespVO;
import com.sam.invest.system.controller.role.vo.RoleSaveReqVO;
import com.sam.invest.system.dal.dataobject.SysMenuDO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysRoleMenuDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.mysql.SysMenuMapper;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysRoleMenuMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import com.sam.invest.system.service.AdminRoleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sam.invest.system.service.menu.AdminMenuServiceImpl.SUPER_ADMIN_CODE;
import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 角色管理实现。
 *
 * <p>守卫口径：内置 super_admin 的权限来自代码级 * 通配（见 AdminMenuServiceImpl），
 * 其改名/改码/启停/删除/授权一律拒绝，防止语义漂移；删除角色前必须先解绑用户，
 * 保证审计链完整（谁拥有过该角色可追溯）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminRoleServiceImpl implements AdminRoleService {

    private final SysRoleMapper roleMapper;
    private final SysMenuMapper menuMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysUserRoleMapper userRoleMapper;

    @Override
    public List<SysRoleDO> getEnabledRoles() {
        return roleMapper.selectList(new LambdaQueryWrapper<SysRoleDO>()
                .eq(SysRoleDO::getStatus, 0)
                .orderByAsc(SysRoleDO::getSort));
    }

    @Override
    public PageResult<RoleRespVO> getRolePage(RolePageReqVO pageReqVO) {
        Page<SysRoleDO> page = roleMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<SysRoleDO>()
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(SysRoleDO::getName, pageReqVO.getKeyword())
                                .or().like(SysRoleDO::getCode, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getStatus() != null, SysRoleDO::getStatus, pageReqVO.getStatus())
                        .orderByAsc(SysRoleDO::getSort)
                        .orderByAsc(SysRoleDO::getId));
        List<RoleRespVO> list = page.getRecords().stream().map(this::toRespVO).toList();
        return PageResult.of(page.getTotal(), list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createRole(RoleSaveReqVO reqVO) {
        validateCodeUnique(null, reqVO.getCode());
        SysRoleDO role = new SysRoleDO();
        copyFromReq(reqVO, role);
        role.setStatus(0);
        role.setCreator(getUsernameOrSystem());
        role.setUpdater(getUsernameOrSystem());
        try {
            roleMapper.insert(role);
        } catch (DuplicateKeyException ex) {
            // uk_code 兜底并发创建（唯一键最终防线）
            throw ErrorCodeConstants.ROLE_CODE_DUPLICATE.exception();
        }
        return role.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateRole(RoleSaveReqVO reqVO) {
        SysRoleDO role = requireRole(reqVO.getId());
        requireMutable(role);
        validateCodeUnique(role.getId(), reqVO.getCode());
        copyFromReq(reqVO, role);
        role.setUpdater(getUsernameOrSystem());
        try {
            roleMapper.updateById(role);
        } catch (DuplicateKeyException ex) {
            throw ErrorCodeConstants.ROLE_CODE_DUPLICATE.exception();
        }
    }

    @Override
    public void updateRoleStatus(Long id, Integer status) {
        SysRoleDO role = requireRole(id);
        requireMutable(role);
        role.setStatus(status);
        role.setUpdater(getUsernameOrSystem());
        roleMapper.updateById(role);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        SysRoleDO role = requireRole(id);
        requireMutable(role);
        Long boundUsers = userRoleMapper.selectCount(new LambdaQueryWrapper<SysUserRoleDO>()
                .eq(SysUserRoleDO::getRoleId, id));
        if (boundUsers != null && boundUsers > 0) {
            throw ErrorCodeConstants.ROLE_HAS_USERS.exception();
        }
        // 连带清理授权关系（关联表无逻辑删除位，物理删）
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenuDO>().eq(SysRoleMenuDO::getRoleId, id));
        roleMapper.deleteById(id);
        log.info("[deleteRole] role deleted, id={}, code={}, operator={}", id, role.getCode(), getUsernameOrSystem());
    }

    @Override
    public List<Long> getRoleMenuIds(Long roleId) {
        requireRole(roleId);
        return roleMenuMapper.selectList(new LambdaQueryWrapper<SysRoleMenuDO>()
                        .eq(SysRoleMenuDO::getRoleId, roleId)).stream()
                .map(SysRoleMenuDO::getMenuId).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignRoleMenus(RoleMenuAssignReqVO reqVO) {
        SysRoleDO role = requireRole(reqVO.getRoleId());
        requireMutable(role);
        List<Long> menuIds = reqVO.getMenuIds() == null ? List.of() : reqVO.getMenuIds();
        if (!menuIds.isEmpty()) {
            Set<Long> validIds = menuMapper.selectList(new LambdaQueryWrapper<SysMenuDO>()).stream()
                    .map(SysMenuDO::getId).collect(Collectors.toSet());
            menuIds.stream().filter(id -> !validIds.contains(id))
                    .findAny()
                    .ifPresent(id -> { throw new ServiceException(400, "菜单不存在: " + id); });
        }
        // 全量覆盖式授权：先清空再写入（与用户-角色绑定同一模式）
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenuDO>().eq(SysRoleMenuDO::getRoleId, reqVO.getRoleId()));
        menuIds.forEach(menuId -> {
            SysRoleMenuDO rel = new SysRoleMenuDO();
            rel.setRoleId(reqVO.getRoleId());
            rel.setMenuId(menuId);
            roleMenuMapper.insert(rel);
        });
        log.info("[assignRoleMenus] role={}, menuCount={}, operator={}",
                role.getCode(), menuIds.size(), getUsernameOrSystem());
    }

    private void copyFromReq(RoleSaveReqVO reqVO, SysRoleDO role) {
        role.setName(reqVO.getName());
        role.setCode(reqVO.getCode());
        role.setSort(reqVO.getSort() == null ? 0 : reqVO.getSort());
        String scope = StringUtils.hasText(reqVO.getDataScope()) ? reqVO.getDataScope().trim().toUpperCase() : "ALL";
        if (!Set.of("ALL", "ORG", "SELF").contains(scope)) {
            throw ErrorCodeConstants.ROLE_DATA_SCOPE_INVALID.exception();
        }
        role.setDataScope(scope);
        role.setScopeProductTypes(StringUtils.hasText(reqVO.getScopeProductTypes())
                ? reqVO.getScopeProductTypes().trim() : null);
        role.setRemark(reqVO.getRemark());
    }

    private SysRoleDO requireRole(Long id) {
        SysRoleDO role = roleMapper.selectById(id);
        if (role == null) {
            throw ErrorCodeConstants.ROLE_NOT_EXISTS.exception();
        }
        return role;
    }

    /** 内置超级管理员角色受保护：权限来自代码级通配，改名/启停/删除/授权都会造成语义漂移 */
    private void requireMutable(SysRoleDO role) {
        if (SUPER_ADMIN_CODE.equals(role.getCode())) {
            throw ErrorCodeConstants.ROLE_SUPER_ADMIN_PROTECTED.exception();
        }
    }

    private void validateCodeUnique(Long excludeId, String code) {
        SysRoleDO same = roleMapper.selectOne(new LambdaQueryWrapper<SysRoleDO>()
                .eq(SysRoleDO::getCode, code));
        if (same != null && !Objects.equals(same.getId(), excludeId)) {
            throw ErrorCodeConstants.ROLE_CODE_DUPLICATE.exception();
        }
    }

    private RoleRespVO toRespVO(SysRoleDO role) {
        RoleRespVO vo = new RoleRespVO();
        vo.setId(role.getId());
        vo.setName(role.getName());
        vo.setCode(role.getCode());
        vo.setSort(role.getSort());
        vo.setStatus(role.getStatus());
        vo.setDataScope(StringUtils.hasText(role.getDataScope()) ? role.getDataScope() : "ALL");
        vo.setScopeProductTypes(role.getScopeProductTypes());
        vo.setRemark(role.getRemark());
        vo.setCreateTime(role.getCreateTime());
        return vo;
    }
}
