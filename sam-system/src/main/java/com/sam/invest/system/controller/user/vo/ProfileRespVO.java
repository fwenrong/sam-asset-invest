package com.sam.invest.system.controller.user.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 个人中心档案与安全概览。
 */
@Data
public class ProfileRespVO {

    private Long id;
    private String username;
    private String nickname;
    private String mobile;
    private String email;
    private List<String> roleNames;
    private LocalDateTime createTime;
    private LocalDateTime passwordUpdateTime;
    private Boolean passwordExpired;
    private Boolean passwordExpiringSoon;
    private Long passwordExpireDaysLeft;
    private Boolean mustChangePassword;
    private Boolean mfaEnabled;
    private String passwordPolicyDesc;
}
