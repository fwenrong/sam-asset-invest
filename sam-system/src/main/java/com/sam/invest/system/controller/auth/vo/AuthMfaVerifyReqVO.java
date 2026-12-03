package com.sam.invest.system.controller.auth.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AuthMfaVerifyReqVO {

    @NotBlank(message = "MFA 票据不能为空")
    private String mfaTicket;

    @NotBlank(message = "动态口令不能为空")
    private String mfaCode;
}
