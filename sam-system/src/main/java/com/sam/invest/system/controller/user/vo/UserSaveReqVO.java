package com.sam.invest.system.controller.user.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class UserSaveReqVO {

    /** 更新时必填 */
    private Long id;

    @NotBlank(message = "用户名不能为空")
    @Size(max = 30, message = "用户名最长 30 个字符")
    private String username;

    @NotBlank(message = "姓名不能为空")
    private String nickname;

    private String mobile;
    private String email;

    /** 所属机构编码（默认 HQ） */
    private String orgCode;

    /** 角色集合 */
    private List<Long> roleIds;
}
