package com.sam.invest.system.controller.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AuthCaptchaRespVO {

    private String captchaId;
    private String imageBase64;
    private Boolean captchaRequired;
    private String defaultCode;
}
