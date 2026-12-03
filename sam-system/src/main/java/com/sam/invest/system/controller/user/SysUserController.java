package com.sam.invest.system.controller.user;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.user.vo.MfaConfirmReqVO;
import com.sam.invest.system.controller.user.vo.MfaDisableReqVO;
import com.sam.invest.system.controller.user.vo.MfaSetupRespVO;
import com.sam.invest.system.controller.user.vo.ProfileChangePasswordReqVO;
import com.sam.invest.system.controller.user.vo.ProfileRespVO;
import com.sam.invest.system.controller.user.vo.ProfileUpdateReqVO;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "系统用户与个人中心")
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
    @OperLog(module = "系统用户", operation = "创建用户")
    @PostMapping("/create")
    public CommonResult<Long> createUser(@Valid @RequestBody UserSaveReqVO reqVO) {
        return CommonResult.success(userService.createUser(reqVO));
    }

    @Operation(summary = "更新用户")
    @SaCheckPermission("system:user:save")
    @OperLog(module = "系统用户", operation = "更新用户")
    @PutMapping("/update")
    public CommonResult<Void> updateUser(@Valid @RequestBody UserSaveReqVO reqVO) {
        userService.updateUser(reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "启停用户")
    @SaCheckPermission("system:user:save")
    @OperLog(module = "系统用户", operation = "启停用户")
    @PutMapping("/status")
    public CommonResult<Void> updateUserStatus(@Valid @RequestBody UserUpdateStatusReqVO reqVO) {
        userService.updateUserStatus(reqVO.getId(), reqVO.getStatus());
        return CommonResult.success();
    }

    @Operation(summary = "重置密码")
    @SaCheckPermission("system:user:reset-pwd")
    @OperLog(module = "系统用户", operation = "管理员重置密码")
    @PutMapping("/reset-password")
    public CommonResult<Void> resetPassword(@Valid @RequestBody UserResetPasswordReqVO reqVO) {
        userService.resetPassword(reqVO.getId(), reqVO.getPassword());
        return CommonResult.success();
    }

    @Operation(summary = "解锁登录失败锁定账号")
    @SaCheckPermission("system:user:save")
    @OperLog(module = "系统用户", operation = "解锁账号")
    @PutMapping("/unlock")
    public CommonResult<Void> unlockUser(@RequestParam("id") Long id) {
        userService.unlockUser(id);
        return CommonResult.success();
    }

    /* ---------- 个人中心（已登录操作员本人操作，无需管理权限） ---------- */

    @Operation(summary = "获取个人中心档案与安全概览")
    @GetMapping("/profile")
    public CommonResult<ProfileRespVO> getProfile() {
        return CommonResult.success(userService.getOwnProfile(StpUtil.getLoginIdAsLong()));
    }

    @Operation(summary = "自助修改个人资料")
    @OperLog(module = "个人中心", operation = "修改个人资料")
    @PutMapping("/profile")
    public CommonResult<Void> updateProfile(@Valid @RequestBody ProfileUpdateReqVO reqVO) {
        userService.updateOwnProfile(StpUtil.getLoginIdAsLong(), reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "自助修改密码")
    @OperLog(module = "个人中心", operation = "自助修改密码")
    @PutMapping("/profile/password")
    public CommonResult<Void> changePassword(@Valid @RequestBody ProfileChangePasswordReqVO reqVO) {
        userService.changeOwnPassword(StpUtil.getLoginIdAsLong(), reqVO);
        return CommonResult.success();
    }

    @Operation(summary = "生成 MFA 绑定密钥与二维码")
    @PostMapping("/profile/mfa/setup")
    public CommonResult<MfaSetupRespVO> setupMfa() {
        return CommonResult.success(userService.setupOwnMfa(StpUtil.getLoginIdAsLong()));
    }

    @Operation(summary = "校验动态口令并正式开启 MFA")
    @OperLog(module = "个人中心", operation = "开启MFA双因素认证")
    @PostMapping("/profile/mfa/enable")
    public CommonResult<Void> enableMfa(@Valid @RequestBody MfaConfirmReqVO reqVO) {
        userService.enableOwnMfa(StpUtil.getLoginIdAsLong(), reqVO.getCode());
        return CommonResult.success();
    }

    @Operation(summary = "停用 MFA 双因素认证")
    @OperLog(module = "个人中心", operation = "停用MFA双因素认证")
    @PostMapping("/profile/mfa/disable")
    public CommonResult<Void> disableMfa(@Valid @RequestBody MfaDisableReqVO reqVO) {
        userService.disableOwnMfa(StpUtil.getLoginIdAsLong(), reqVO.getPassword(), reqVO.getCode());
        return CommonResult.success();
    }
}
