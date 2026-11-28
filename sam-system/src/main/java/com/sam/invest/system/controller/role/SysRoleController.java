package com.sam.invest.system.controller.role;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.dal.mysql.SysRoleMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * M0 只读角色列表；角色管理与菜单分配在后续里程碑开放。
 */
@Tag(name = "角色")
@RestController
@RequestMapping("/system/role")
@RequiredArgsConstructor
public class SysRoleController {

    private final SysRoleMapper roleMapper;

    @Operation(summary = "角色列表（启用）")
    @SaCheckPermission("system:role:query")
    @GetMapping("/list")
    public CommonResult<List<SysRoleDO>> getRoleList() {
        return CommonResult.success(roleMapper.selectList(new LambdaQueryWrapper<SysRoleDO>()
                .eq(SysRoleDO::getStatus, 0)
                .orderByAsc(SysRoleDO::getSort)));
    }
}
