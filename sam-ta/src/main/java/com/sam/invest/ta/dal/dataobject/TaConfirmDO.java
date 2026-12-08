package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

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

    /** 业务类型：0-申购 1-赎回 2-再投 4-转出 5-转入 6-货币收益 7-T+0快赎 8-红冲调账 */
    private Integer bizType;

    private Long customerId;
    private String customerName;

    private Long productId;
    private String productCode;
    private String productName;

    /** 申请归属日（匹配该日净值） */
    private LocalDate applyDate;

    /** 确认日（T+N） */
    private LocalDate confirmDate;

    /** 确认净值 */
    private BigDecimal nav;

    private Long productNavId;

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

    /** 状态：0-有效 1-已冲正 2-红冲单 */
    private Integer status;

    /** 红冲对应原确认编号 */
    private String originConfirmNo;

    /** 冲正/调账原因 */
    private String reverseReason;

    /** 冲正时间 */
    private LocalDateTime reverseTime;

    /** 冲正操作人 */
    private String reverseOperator;
}
