package com.sam.invest.system.controller.role.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class RoleMenuAssignReqVO {

    @NotNull(message = "角色 ID 不能为空")
    private Long roleId;

    /** 全量勾选的菜单/按钮 ID 集合（空集合 = 清空授权） */
    private List<Long> menuIds;
}
