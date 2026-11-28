package com.sam.invest.common.pojo;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.IdType;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 审计字段基类：所有业务表 DO 继承。
 *
 * <p>create_time / update_time 由 MetaObjectHandler 自动填充，
 * creator / updater 由登录上下文填充（定时任务上下文填充 "system"）。
 */
@Data
public abstract class BaseDO implements Serializable {

    /** 填充器写入的定时任务操作人标识 */
    public static final String SYSTEM_OPERATOR = "system";

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableField(fill = FieldFill.INSERT)
    private String creator;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updater;

    /** 逻辑删除位：0-正常 1-已删除 */
    @TableLogic
    @TableField(fill = FieldFill.INSERT)
    private Boolean deleted;
}
