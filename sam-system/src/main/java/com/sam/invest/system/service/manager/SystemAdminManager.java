package com.sam.invest.system.service.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.toolkit.Db;
import com.sam.invest.system.dal.dataobject.BankBranchDO;
import com.sam.invest.system.dal.dataobject.BankSyncLogDO;
import com.sam.invest.system.dal.dataobject.SysDictTypeDO;
import com.sam.invest.system.dal.dataobject.SysMenuDO;
import com.sam.invest.system.dal.dataobject.SysOperLogDO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.dataobject.SysRoleMenuDO;
import com.sam.invest.system.dal.dataobject.SysUserDO;
import com.sam.invest.system.dal.dataobject.SysUserRoleDO;
import com.sam.invest.system.dal.dataobject.TradeCalendarDO;
import com.sam.invest.system.dal.mysql.BankSyncLogMapper;
import com.sam.invest.system.dal.mysql.SysDictTypeMapper;
import com.sam.invest.system.dal.mysql.SysMenuMapper;
import com.sam.invest.system.dal.mysql.SysOperLogMapper;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import com.sam.invest.system.dal.mysql.SysRoleMenuMapper;
import com.sam.invest.system.dal.mysql.SysUserMapper;
import com.sam.invest.system.dal.mysql.SysUserRoleMapper;
import com.sam.invest.system.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 系统基础管理（用户/角色/菜单/字典/联行号快照）原子事务 Manager。
 */
@Component
@RequiredArgsConstructor
public class SystemAdminManager {

    private final SysUserMapper userMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysRoleMapper roleMapper;
    private final SysRoleMenuMapper roleMenuMapper;
    private final SysMenuMapper menuMapper;
    private final SysDictTypeMapper dictTypeMapper;
    private final BankSyncLogMapper bankSyncLogMapper;
    private final SysOperLogMapper operLogMapper;

    @Transactional(rollbackFor = Exception.class)
    public Long createUserAtomically(SysUserDO user, List<Long> roleIds) {
        userMapper.insert(user);
        insertUserRoles(user.getId(), roleIds);
        return user.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateUserAtomically(Long userId, String nickname, String mobile, String email,
                                     String orgCode, String updater, List<Long> roleIds) {
        userMapper.update(null, new LambdaUpdateWrapper<SysUserDO>()
                .eq(SysUserDO::getId, userId)
                .set(SysUserDO::getNickname, nickname)
                .set(SysUserDO::getMobile, mobile)
                .set(SysUserDO::getEmail, email)
                .set(SysUserDO::getOrgCode, orgCode)
                .set(SysUserDO::getUpdater, updater));
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRoleDO>().eq(SysUserRoleDO::getUserId, userId));
        insertUserRoles(userId, roleIds);
    }

    private void insertUserRoles(Long userId, List<Long> roleIds) {
        if (roleIds == null) {
            return;
        }
        for (Long roleId : roleIds) {
            SysUserRoleDO rel = new SysUserRoleDO();
            rel.setUserId(userId);
            rel.setRoleId(roleId);
            userRoleMapper.insert(rel);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createRoleAtomically(SysRoleDO role) {
        try {
            roleMapper.insert(role);
            return role.getId();
        } catch (DuplicateKeyException ex) {
            throw ErrorCodeConstants.ROLE_CODE_DUPLICATE.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateRoleAtomically(SysRoleDO role) {
        try {
            roleMapper.updateById(role);
        } catch (DuplicateKeyException ex) {
            throw ErrorCodeConstants.ROLE_CODE_DUPLICATE.exception();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRoleAtomically(Long roleId) {
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenuDO>().eq(SysRoleMenuDO::getRoleId, roleId));
        roleMapper.deleteById(roleId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void assignRoleMenusAtomically(Long roleId, List<Long> menuIds) {
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenuDO>().eq(SysRoleMenuDO::getRoleId, roleId));
        if (menuIds != null) {
            for (Long menuId : menuIds) {
                SysRoleMenuDO rel = new SysRoleMenuDO();
                rel.setRoleId(roleId);
                rel.setMenuId(menuId);
                roleMenuMapper.insert(rel);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteMenuAtomically(Long menuId) {
        roleMenuMapper.delete(new LambdaQueryWrapper<SysRoleMenuDO>().eq(SysRoleMenuDO::getMenuId, menuId));
        menuMapper.deleteById(menuId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteDictTypeAtomically(Long typeId) {
        dictTypeMapper.deleteById(typeId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyBankBranchDiffAtomically(List<BankBranchDO> inserts, List<BankBranchDO> updates,
                                              List<BankBranchDO> disables, BankSyncLogDO logRow) {
        if (inserts != null && !inserts.isEmpty()) {
            Db.saveBatch(inserts, 2000);
        }
        if (updates != null && !updates.isEmpty()) {
            Db.updateBatchById(updates, 2000);
        }
        if (disables != null && !disables.isEmpty()) {
            Db.updateBatchById(disables, 2000);
        }
        if (logRow != null) {
            bankSyncLogMapper.insert(logRow);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void insertOperLogNewTx(SysOperLogDO entity) {
        operLogMapper.insert(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void saveCalendarInsertsAtomically(List<TradeCalendarDO> inserts) {
        if (inserts != null && !inserts.isEmpty()) {
            Db.saveBatch(inserts, 500);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateCalendarBatchAtomically(List<TradeCalendarDO> updates) {
        if (updates != null && !updates.isEmpty()) {
            Db.updateBatchById(updates, 500);
        }
    }
}
