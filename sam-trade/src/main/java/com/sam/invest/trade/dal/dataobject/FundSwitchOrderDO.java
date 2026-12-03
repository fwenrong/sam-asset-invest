package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 基金转换订单。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fund_switch_order")
public class FundSwitchOrderDO extends BaseDO {

    private String switchNo;

    private Long customerId;
    private String customerName;

    private Long fromProductId;
    private String fromProductCode;
    private String fromProductName;

    private Long toProductId;
    private String toProductCode;
    private String toProductName;

    /** 0-按份额 1-全额转出 */
    private Integer switchMode;

    private BigDecimal switchShares;
    private BigDecimal frozenShares;

    private LocalDate applyDate;
    private LocalDate confirmDate;

    private BigDecimal fromNav;
    private BigDecimal toNav;

    /** 转出总金额（分） */
    private Long outAmount;
    /** 转出赎回费（分） */
    private Long outFee;
    /** 转入申购补差费（分） */
    private Long inFee;
    /** 实际转入净额（分） */
    private Long inNetAmount;
    /** 确认转入份额 */
    private BigDecimal inShares;

    private String feeRemark;

    /** SUBMIT-待确认 CONFIRMED-已确认 CANCELLED-已撤单 */
    private String status;

    private String cancelReason;
    private String remark;
    private String clientReqId;
}
