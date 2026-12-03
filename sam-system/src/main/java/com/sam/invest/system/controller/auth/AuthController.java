package com.sam.invest.system.controller.auth;

import com.sam.invest.common.operlog.OperLog;
import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.controller.auth.vo.AuthCaptchaRespVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginReqVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginRespVO;
import com.sam.invest.system.controller.auth.vo.AuthMfaVerifyReqVO;
import com.sam.invest.system.controller.auth.vo.AuthPermissionInfoRespVO;
import com.sam.invest.system.service.AdminAuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "认证")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AdminAuthService authService;

    @Operation(summary = "获取图形验证码")
    @GetMapping("/captcha")
    public CommonResult<AuthCaptchaRespVO> captcha(
            @RequestParam(value = "username", required = false) String username) {
        return CommonResult.success(authService.createCaptcha(username));
    }

    @Operation(summary = "账号密码登录")
    @OperLog(module = "认证安全", operation = "账号密码登录")
    @PostMapping("/login")
    public CommonResult<AuthLoginRespVO> login(@Valid @RequestBody AuthLoginReqVO reqVO) {
        return CommonResult.success(authService.login(reqVO));
    }

    @Operation(summary = "MFA 双因素动态口令核验")
    @OperLog(module = "认证安全", operation = "MFA二次认证")
    @PostMapping("/mfa/verify")
    public CommonResult<AuthLoginRespVO> verifyMfa(@Valid @RequestBody AuthMfaVerifyReqVO reqVO) {
        return CommonResult.success(authService.verifyMfa(reqVO));
    }

    @Operation(summary = "登出")
    @OperLog(module = "认证安全", operation = "安全退出", recordParams = false)
    @PostMapping("/logout")
    public CommonResult<Void> logout() {
        authService.logout();
        return CommonResult.success();
    }

    @Operation(summary = "获取当前用户权限与安全状态")
    @GetMapping("/permission-info")
    public CommonResult<AuthPermissionInfoRespVO> getPermissionInfo() {
        return CommonResult.success(authService.getPermissionInfo());
    }
}
