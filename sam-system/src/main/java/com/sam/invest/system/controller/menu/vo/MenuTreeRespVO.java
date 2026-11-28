package com.sam.invest.system.controller.menu.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class MenuTreeRespVO {

    private Long id;
    private String name;
    /** D-目录 M-菜单 B-按钮 */
    private String type;
    private Long parentId;
    private String permission;
    private String path;
    private String component;
    private String icon;
    private Integer sort;
    private Integer status;
    private List<MenuTreeRespVO> children = new ArrayList<>();
}
