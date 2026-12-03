package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * 基金定投计划。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("aip_plan")
public class AipPlanDO extends BaseDO {

    private String planNo;

    private Long customerId;
    private String customerName;

    private Long productId;
    private String productCode;
    private String productName;

    private Long fundAccountId;

    /** 每期定投金额（分） */
    private Long amount;

    /** 周期：DAILY / WEEKLY / MONTHLY */
    private String cycleType;

    /** 周期值：WEEKLY=1..7; MONTHLY=1..28; DAILY=1 */
    private Integer cycleValue;

    private LocalDate nextExecDate;
    private LocalDate lastExecDate;

    /** 状态：ACTIVE-定投中 PAUSED-已暂停 TERMINATED-已终止 */
    private String status;

    private Integer totalCount;
    private Long totalAmount;
    private Integer failCount;

    private String lastExecStatus;
    private String lastExecMsg;

    private Integer confirmRiskMismatch;
    private String remark;
}
