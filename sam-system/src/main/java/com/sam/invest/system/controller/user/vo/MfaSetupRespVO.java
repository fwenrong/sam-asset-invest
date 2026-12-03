package com.sam.invest.system.controller.user.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MfaSetupRespVO {

    private String secret;
    private String otpAuthUri;
    private String qrImageBase64;
}
