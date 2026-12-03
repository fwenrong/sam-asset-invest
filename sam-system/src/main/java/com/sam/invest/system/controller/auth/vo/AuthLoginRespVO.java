package com.sam.invest.system.controller.auth.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AuthLoginRespVO {

    private Long userId;
    /** 令牌名（请求头名称） */
    private String tokenName;
    /** 令牌值（需 MFA 二次验证时为空） */
    private String tokenValue;

    /** 是否需要 MFA 二次验证 */
    private Boolean mfaRequired;
    /** MFA 二次验证临时票据 */
    private String mfaTicket;

    /** 密码是否已过期或首次登录必须修改 */
    private Boolean passwordExpired;
    /** 密码是否临近过期 */
    private Boolean passwordExpiringSoon;
    /** 密码距过期剩余天数 */
    private Long passwordExpireDaysLeft;
    /** 是否强制要求改密 */
    private Boolean mustChangePassword;
}
