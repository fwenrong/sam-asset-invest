package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 中登 / 外接 TA OFD 报盘导入导出日志。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ofd_exchange_log")
public class OfdExchangeLogDO extends BaseDO {

    private String batchNo;
    private String fileType;
    private String direction;
    private String formatType;
    private String channelMode;
    private String fileName;
    private LocalDate bizDate;
    private Integer recordCount;
    private Integer successCount;
    private Integer failedCount;
    private String status;
    private String checksum;
    private String contentPreview;
    private String operator;
    private String remark;
}
