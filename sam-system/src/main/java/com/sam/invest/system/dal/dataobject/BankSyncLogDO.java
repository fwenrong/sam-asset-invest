package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;

/**
 * 银行联行号同步日志（每次同步一行：定时下载 / 手工导入 / 启动引导）。
 */
@Data
@TableName("bank_sync_log")
public class BankSyncLogDO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;

    /** 触发方式：url-定时下载 / import-手工导入 / bootstrap-启动引导 */
    private String triggerType;

    /** 数据版本（NIBS 序列） */
    private String version;

    /** 文件机构行数 */
    private Integer totalRows;

    private Integer insertedCount;

    private Integer updatedCount;

    private Integer disabledCount;

    /** 0-失败 1-成功 */
    private Integer success;

    /** 备注/失败原因 */
    private String message;

    /** 耗时（毫秒） */
    private Integer costMs;

    private String creator;

    private java.time.LocalDateTime createTime;
}
