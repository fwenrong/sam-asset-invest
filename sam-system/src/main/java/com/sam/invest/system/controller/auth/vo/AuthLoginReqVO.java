package com.sam.invest.system.controller.auth.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AuthLoginReqVO {

    @NotBlank(message = "用户名不能为空")
    private String username;

    @NotBlank(message = "密码不能为空")
    private String password;

    /** 图片验证码 ID */
    private String captchaId;

    /** 图片验证码输入值 */
    private String captchaCode;

    /** 可选：一步传入的 MFA 动态口令 */
    private String mfaCode;
}
