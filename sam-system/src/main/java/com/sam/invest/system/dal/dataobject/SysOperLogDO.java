package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 系统操作审计日志（对应表 sys_oper_log）。
 */
@Data
@TableName("sys_oper_log")
public class SysOperLogDO implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String username;

    private String module;

    private String operation;

    private String method;

    private String params;

    private String beforeValue;

    private String afterValue;

    private Integer resultCode;

    private String ip;

    private Integer durationMs;

    private LocalDateTime createTime;
}
