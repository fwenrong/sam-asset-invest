package com.sam.invest.system.controller.user.vo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ProfileUpdateReqVO {

    @NotBlank(message = "姓名不能为空")
    private String nickname;

    private String mobile;

    private String email;
}
