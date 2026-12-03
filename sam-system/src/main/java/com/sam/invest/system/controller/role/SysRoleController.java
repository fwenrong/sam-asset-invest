package com.sam.invest.system.controller.role;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.role.vo.RoleMenuAssignReqVO;
import com.sam.invest.system.controller.role.vo.RolePageReqVO;
import com.sam.invest.system.controller.role.vo.RoleRespVO;
import com.sam.invest.system.controller.role.vo.RoleSaveReqVO;
import com.sam.invest.system.controller.role.vo.RoleUpdateStatusReqVO;
import com.sam.invest.system.dal.dataobject.SysRoleDO;
import com.sam.invest.system.service.AdminRoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "角色")
@RestController
@RequestMapping("/system/role")
@RequiredArgsConstructor
public class SysRoleController {

    private final AdminRoleService roleService;

    @Operation(summary = "角色列表（启用，用户管理下拉用）")
    @SaCheckPermission("system:role:query")
    @GetMapping("/list")
    public CommonResult<List<SysRoleDO>> getRoleList() {
        return CommonResult.success(roleService.getEnabledRoles());
    }

    @Operation(summary = "角色分页")
    @SaCheckPermission("system:role:query")
    @GetMapping("/page")
    public CommonResult<PageResult<RoleRespVO>> getRolePage(@Valid RolePageReqVO pageReqVO) {
        return CommonResult.success(roleService.getRolePage(pageReqVO));
    }

    @Operation(summary = "创建角色")
    @SaCheckPermission("system:role:save")
    @OperLog(module = "系统角色", operation = "创建角色")
    @PostMapping("/create")
    public CommonResult<Long> createRole(@Valid @RequestBody RoleSaveReqVO reqVO) {
        return CommonResult.success(roleService.createRole(reqVO));
    }

    @Operation(summary = "更新角色")
    @SaCheckPermission("system:role:save")
    @OperLog(module = "系统角色", operation = "更新角色")
    @PutMapping("/update")
    public CommonResult<Void> updateRole(@Valid @RequestBody RoleSaveReqVO reqVO) {
        roleService.updateRole(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "启停角色")
    @SaCheckPermission("system:role:save")
    @OperLog(module = "系统角色", operation = "启停角色")
    @PutMapping("/status")
    public CommonResult<Void> updateRoleStatus(@Valid @RequestBody RoleUpdateStatusReqVO reqVO) {
        roleService.updateRoleStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "删除角色")
    @SaCheckPermission("system:role:save")
    @OperLog(module = "系统角色", operation = "删除角色")
    @DeleteMapping("/delete")
    public CommonResult<Void> deleteRole(@RequestParam("id") Long id) {
        roleService.deleteRole(id);
        return CommonResult.success();
    }

    @Operation(summary = "角色已授权菜单 ID")
    @SaCheckPermission("system:role:query")
    @GetMapping("/menu-ids")
    public CommonResult<List<Long>> getRoleMenuIds(@RequestParam("roleId") Long roleId) {
        return CommonResult.success(roleService.getRoleMenuIds(roleId));
    }

    @Operation(summary = "分配菜单权限（全量覆盖）")
    @SaCheckPermission("system:role:save")
    @OperLog(module = "系统角色", operation = "分配菜单权限")
    @PutMapping("/assign-menus")
    public CommonResult<Void> assignRoleMenus(@Valid @RequestBody RoleMenuAssignReqVO reqVO) {
        roleService.assignRoleMenus(reqVO);
        return CommonResult.success();
    }
}
