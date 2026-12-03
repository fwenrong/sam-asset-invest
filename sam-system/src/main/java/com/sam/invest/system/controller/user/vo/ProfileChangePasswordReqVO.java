package com.sam.invest.system.controller.user.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ProfileChangePasswordReqVO {

    @NotBlank(message = "原密码不能为空")
    private String oldPassword;

    @NotBlank(message = "新密码不能为空")
    private String newPassword;
}
