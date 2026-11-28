package com.sam.invest.system.controller.role.vo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class RoleUpdateStatusReqVO {

    @NotNull(message = "角色 ID 不能为空")
    private Long id;

    /** 0-启用 1-停用 */
    @NotNull(message = "状态不能为空")
    private Integer status;
}
