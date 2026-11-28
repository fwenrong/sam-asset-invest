package com.sam.invest.system.service;

import com.sam.invest.system.controller.auth.vo.AuthLoginReqVO;
import com.sam.invest.system.controller.auth.vo.AuthLoginRespVO;
import com.sam.invest.system.controller.auth.vo.AuthPermissionInfoRespVO;

/**
 * 认证服务：登录、登出、权限信息。
 */
public interface AdminAuthService {

    /** 账号密码登录，成功返回访问令牌 */
    AuthLoginRespVO login(AuthLoginReqVO reqVO);

    /** 登出当前会话 */
    void logout();

    /** 当前登录用户的资料、角色、权限标识与菜单树 */
    AuthPermissionInfoRespVO getPermissionInfo();
}
