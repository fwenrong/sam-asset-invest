package com.sam.invest.system.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("alert_record")
public class AlertRecordDO extends BaseDO {

    private String alertNo;
    private String ruleCode;
    private String category;
    private String severity;
    private String bizKey;
    private String orgCode;
    private String title;
    private String content;
    private String payloadJson;
    private String status;
    private String ackBy;
    private LocalDateTime ackTime;
    private String resolveBy;
    private LocalDateTime resolveTime;
    private String resolveRemark;
    private String notifyStatus;
    private String notifyError;
    private LocalDateTime lastNotifyTime;
}
