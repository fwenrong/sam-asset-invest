package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 日终批处理定时调度执行日志。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("eod_batch_log")
public class EodBatchLogDO extends BaseDO {

    private String batchNo;
    private LocalDate bizDate;
    private String stepCode;
    private String triggerType;
    private String status;
    private Integer processedCount;
    private Integer successCount;
    private Integer failedCount;
    private String summary;
    private Long costMs;
    private String operator;
}
