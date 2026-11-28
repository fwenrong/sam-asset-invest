package com.sam.invest.system.controller.menu.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class MenuSaveReqVO {

    /** 更新时必填，创建时为空 */
    private Long id;

    @NotBlank(message = "菜单名称不能为空")
    private String name;

    private String permission;

    /** D-目录 M-菜单 B-按钮 */
    @NotBlank(message = "菜单类型不能为空")
    @Pattern(regexp = "^[DMB]$", message = "菜单类型只能为 D/M/B")
    private String type;

    @NotNull(message = "父菜单不能为空")
    private Long parentId;

    private String path;
    private String component;
    private String icon;
    private Integer sort;
    private Integer status;
}
