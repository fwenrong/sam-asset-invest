package com.sam.invest.system.controller.user;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.user.vo.UserPageReqVO;
import com.sam.invest.system.controller.user.vo.UserResetPasswordReqVO;
import com.sam.invest.system.controller.user.vo.UserRespVO;
import com.sam.invest.system.controller.user.vo.UserSaveReqVO;
import com.sam.invest.system.controller.user.vo.UserUpdateStatusReqVO;
import com.sam.invest.system.service.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "系统用户")
@RestController
@RequestMapping("/system/user")
@RequiredArgsConstructor
public class SysUserController {

    private final AdminUserService userService;

    @Operation(summary = "用户分页")
    @SaCheckPermission("system:user:query")
    @GetMapping("/page")
    public CommonResult<PageResult<UserRespVO>> getUserPage(@Valid UserPageReqVO pageReqVO) {
        return CommonResult.success(userService.getUserPage(pageReqVO));
    }

    @Operation(summary = "创建用户")
    @SaCheckPermission("system:user:save")
    @PostMapping("/create")
    public CommonResult<Long> createUser(@Valid @RequestBody UserSaveReqVO reqVO) {
        return CommonResult.success(userService.createUser(reqVO));
    }

    @Operation(summary = "更新用户")
    @SaCheckPermission("system:user:save")
    @PutMapping("/update")
    public CommonResult<Void> updateUser(@Valid @RequestBody UserSaveReqVO reqVO) {
        userService.updateUser(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "启停用户")
    @SaCheckPermission("system:user:save")
    @PutMapping("/status")
    public CommonResult<Void> updateUserStatus(@Valid @RequestBody UserUpdateStatusReqVO reqVO) {
        userService.updateUserStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "重置密码")
    @SaCheckPermission("system:user:reset-pwd")
    @PutMapping("/reset-password")
    public CommonResult<Void> resetPassword(@Valid @RequestBody UserResetPasswordReqVO reqVO) {
        userService.resetPassword(reqVO.getId(), reqVO.getPassword());
        return CommonResult.success();
    }
}
