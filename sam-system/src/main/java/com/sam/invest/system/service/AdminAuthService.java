package com.sam.invest.system.service;

import com.sam.invest.system.controller.auth.vo.AuthCaptchaRespVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginReqVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginRespVO;
import com.sam.invest.system.controller.auth.vo.AuthMfaVerifyReqVO;
import com.sam.invest.system.controller.auth.vo.AuthPermissionInfoRespVO;

/**
 * 认证服务：验证码、登录（含失败锁定与 MFA 二次认证）、登出、权限信息。
 */
public interface AdminAuthService {

    /** 生成图形验证码 */
    AuthCaptchaRespVO createCaptcha(String username);

    /** 账号密码登录，成功返回访问令牌或 MFA 二次验证票据 */
    AuthLoginRespVO login(AuthLoginReqVO reqVO);

    /** MFA 二次校验并完成登录签发 */
    AuthLoginRespVO verifyMfa(AuthMfaVerifyReqVO reqVO);

    /** 登出当前会话 */
    void logout();

    /** 当前登录用户的资料、角色、权限标识、菜单树与密码安全状态 */
    AuthPermissionInfoRespVO getPermissionInfo();
}
