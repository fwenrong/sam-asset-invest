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
    private Integer status;
    private LocalDateTime createTime;

    /** 用户所属角色 ID 集合 */
    private List<Long> roleIds;
}
