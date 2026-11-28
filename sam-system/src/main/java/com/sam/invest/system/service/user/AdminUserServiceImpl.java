package com.sam.invest.system.service.user;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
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
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    /** 新建用户默认密码，首次登录后修改 */
    public static final String DEFAULT_PASSWORD = "sam@2026";

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Override
    public PageResult<UserRespVO> getUserPage(UserPageReqVO pageReqVO) {
        Page<SysUserDO> page = userMapper.selectPage(new Page<>(pageReqVO.getPageNo(), pageReqVO.getPageSize()),
                new LambdaQueryWrapper<SysUserDO>()
                        .and(StringUtils.hasText(pageReqVO.getKeyword()), w -> w
                                .like(SysUserDO::getUsername, pageReqVO.getKeyword())
                                .or().like(SysUserDO::getNickname, pageReqVO.getKeyword()))
                        .eq(pageReqVO.getStatus() != null, SysUserDO::getStatus, pageReqVO.getStatus())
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
        user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
        user.setStatus(0);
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
        user.setNickname(reqVO.getNickname());
        user.setMobile(reqVO.getMobile());
        user.setEmail(reqVO.getEmail());
        user.setUpdater(getUsernameOrSystem());
        userMapper.updateById(user);
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRoleDO>().eq(SysUserRoleDO::getUserId, user.getId()));
        saveUserRoles(user.getId(), reqVO.getRoleIds());
    }

    @Override
    public void updateUserStatus(Long id, Integer status) {
        SysUserDO user = requireUser(id);
        user.setStatus(status);
        user.setUpdater(getUsernameOrSystem());
        userMapper.updateById(user);
    }

    @Override
    public void resetPassword(Long id, String newPassword) {
        SysUserDO user = requireUser(id);
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setUpdater(getUsernameOrSystem());
        userMapper.updateById(user);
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
        vo.setStatus(user.getStatus());
        vo.setCreateTime(user.getCreateTime());
        vo.setRoleIds(userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRoleDO>()
                        .eq(SysUserRoleDO::getUserId, user.getId())).stream()
                .map(SysUserRoleDO::getRoleId).toList());
        return vo;
    }
}
