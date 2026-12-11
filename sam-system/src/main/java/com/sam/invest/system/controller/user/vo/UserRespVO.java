package com.sam.invest.system.controller.user.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class UserRespVO {

    private Long id;
    private String username;
    private String nickname;
    private String mobile;
    private String email;
    private String orgCode;
    private Integer status;
    private LocalDateTime createTime;
    private LocalDateTime passwordUpdateTime;
    private Integer mustChangePassword;
    private Integer mfaEnabled;

    /** 是否处于登录失败锁定中 */
    private Boolean locked;
    /** 锁定剩余分钟数 */
    private Long lockRemainMinutes;

    /** 用户所属角色 ID 集合 */
    private List<Long> roleIds;
}
