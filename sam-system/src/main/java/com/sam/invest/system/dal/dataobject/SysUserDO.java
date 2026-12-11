package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 系统用户。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_user")
public class SysUserDO extends BaseDO {

    /** 登录账号 */
    private String username;

    /** BCrypt 加密后的密码 */
    private String password;

    /** 姓名 */
    private String nickname;

    /** 手机号 */
    private String mobile;

    /** 邮箱 */
    private String email;

    /** 状态：0-启用 1-停用 */
    private Integer status;

    /** 密码最后修改时间 */
    private LocalDateTime passwordUpdateTime;

    /** 是否必须改密：0-否 1-是 */
    private Integer mustChangePassword;

    /** 是否开启 MFA（TOTP）：0-否 1-是 */
    private Integer mfaEnabled;

    /** TOTP Base32 密钥 */
    private String mfaSecret;

    /** 所属机构编码（数据权限隔离用，默认 HQ） */
    private String orgCode;
}
