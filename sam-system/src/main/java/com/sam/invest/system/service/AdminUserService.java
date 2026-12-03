package com.sam.invest.system.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.system.controller.user.vo.MfaSetupRespVO;
import com.sam.invest.system.controller.user.vo.ProfileChangePasswordReqVO;
import com.sam.invest.system.controller.user.vo.ProfileRespVO;
import com.sam.invest.system.controller.user.vo.ProfileUpdateReqVO;
import com.sam.invest.system.controller.user.vo.UserPageReqVO;
import com.sam.invest.system.controller.user.vo.UserRespVO;
import com.sam.invest.system.controller.user.vo.UserSaveReqVO;

/**
 * 系统用户与个人中心安全服务。
 */
public interface AdminUserService {

    PageResult<UserRespVO> getUserPage(UserPageReqVO pageReqVO);

    Long createUser(UserSaveReqVO reqVO);

    void updateUser(UserSaveReqVO reqVO);

    void updateUserStatus(Long id, Integer status);

    void resetPassword(Long id, String newPassword);

    /** 管理员解锁连续登录失败锁定的账号 */
    void unlockUser(Long id);

    /** 获取当前登录用户个人中心档案与安全状态 */
    ProfileRespVO getOwnProfile(Long userId);

    /** 自助修改个人基本资料 */
    void updateOwnProfile(Long userId, ProfileUpdateReqVO reqVO);

    /** 自助修改登录密码（校验原密码 + 复杂度规则） */
    void changeOwnPassword(Long userId, ProfileChangePasswordReqVO reqVO);

    /** 生成 MFA 绑定密钥与二维码 */
    MfaSetupRespVO setupOwnMfa(Long userId);

    /** 验证 TOTP 动态口令并正式开启 MFA */
    void enableOwnMfa(Long userId, String code);

    /** 核验密码与动态口令后关闭 MFA */
    void disableOwnMfa(Long userId, String password, String code);
}
