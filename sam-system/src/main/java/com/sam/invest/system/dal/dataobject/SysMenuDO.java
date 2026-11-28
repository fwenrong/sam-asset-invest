package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 菜单与权限：D-目录 M-菜单 B-按钮权限。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_menu")
public class SysMenuDO extends BaseDO {

    /** 菜单名称 */
    private String name;

    /** 权限标识（按钮级，如 trade:order:create），目录/菜单可为空 */
    private String permission;

    /** 类型：D-目录 M-菜单 B-按钮 */
    private String type;

    /** 父菜单 ID，顶级为 0 */
    private Long parentId;

    /** 前端路由路径 */
    private String path;

    /** 前端组件路径 */
    private String component;

    /** 图标名（Element Plus 图标组件名） */
    private String icon;

    /** 排序，越小越靠前 */
    private Integer sort;

    /** 状态：0-启用 1-停用 */
    private Integer status;
}
