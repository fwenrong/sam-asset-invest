package com.sam.invest.system.controller.menu.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class MenuSaveReqVO {

    /** 更新时必填，创建时为空 */
    private Long id;

    @NotBlank(message = "菜单名称不能为空")
    private String name;

    private String permission;

    @NotBlank(message = "菜单类型不能为空")
    private String type;

    @NotNull(message = "父菜单不能为空")
    private Long parentId;

    private String path;
    private String component;
    private String icon;
    private Integer sort;
    private Integer status;
}
