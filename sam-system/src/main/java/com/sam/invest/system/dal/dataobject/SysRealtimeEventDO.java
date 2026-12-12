package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实时事件推送与游标补拉流水 DO（只追加，不逻辑删除）。
 */
@Data
@TableName("sys_realtime_event")
public class SysRealtimeEventDO implements Serializable {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String eventNo;
    private String topic;
    private String eventType;
    private String severity;
    private String bizNo;
    private String orgCode;
    private String title;
    private String detail;
    private String targetPath;
    private String payloadJson;
    private LocalDateTime createTime;
}
