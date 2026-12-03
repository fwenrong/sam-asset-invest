package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * TA 确认记录（份额确认）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ta_confirm")
public class TaConfirmDO extends BaseDO {

    /** 确认编号：TA + yyMMdd + 4 位流水 */
    private String confirmNo;

    /** 关联订单 ID（红利再投确认关联分红计划） */
    private Long orderId;
    private String orderNo;

    /** 业务类型：0-申购确认 1-赎回确认 2-红利再投确认 */
    private Integer bizType;

    private Long customerId;
    private String customerName;

    private Long productId;
    private String productCode;
    private String productName;

    /** 确认日（T+N） */
    private LocalDate confirmDate;

    /** 确认净值 */
    private BigDecimal nav;

    /** 确认份额（赎回为减少份额） */
    private BigDecimal confirmShares;

    /** 确认金额（分） */
    private Long confirmAmount;

    /** 费用（分） */
    private Long fee;

    /** 实际适用费率 */
    private BigDecimal appliedFeeRate;

    /** 费率适用说明 */
    private String feeRemark;

    /** 状态：0-有效 1-已撤销 */
    private Integer status;
}
