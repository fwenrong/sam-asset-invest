package com.sam.invest.system.controller.user.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class MfaConfirmReqVO {

    @NotBlank(message = "请输入 6 位动态口令")
    private String code;
}
