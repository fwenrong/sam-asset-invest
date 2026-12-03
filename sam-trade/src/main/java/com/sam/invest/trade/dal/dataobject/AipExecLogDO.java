package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 定投计划扣款执行日志。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("aip_exec_log")
public class AipExecLogDO extends BaseDO {

    private Long planId;
    private String planNo;

    private LocalDate execDate;

    /** SUCCESS / FAILED */
    private String status;

    private Long orderId;
    private String orderNo;

    private Long amount;
    private String message;
}
