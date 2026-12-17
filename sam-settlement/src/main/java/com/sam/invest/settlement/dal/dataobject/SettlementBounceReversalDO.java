package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 清算返款退票冲正凭证与账务回冲台账（记录 TRANSFERRED / 跨日 COMPLETED 退票后的银行流水冲正、客户资金回冲与业务回退链路）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("settlement_bounce_reversal")
public class SettlementBounceReversalDO extends BaseDO {

    /** 退票冲正凭证号（TP + yyMMdd + 8 位流水） */
    private String reversalNo;

    private Long billId;
    private String billNo;
    private Integer bizType;
    private Integer sourceType;
    private Long orderId;
    private String orderNo;
    private Long customerId;
    private String customerName;
    private Long productId;

    /** 退票金额（分） */
    private Long amount;

    /** 退票前单据状态：PROCESSING / TRANSFERRED / COMPLETED */
    private String origBillStatus;

    /** 是否跨日/终态退票：0-当日未终态 1-跨日或已终态退票 */
    private Integer crossDayFlag;

    /** 关联原网关流水号 */
    private String gatewayTxnNo;

    /** 关联原银行出账流水号 */
    private String origBankTxnNo;

    /** 自动生成的银行冲正回流流水号（TP-...） */
    private String reversalBankTxnNo;

    /** 自动生成的客户资金账务回冲流水号 */
    private String fundReversalTxnNo;

    /** 是否已回退订单状态（COMPLETED -> CONFIRMED） */
    private Integer orderRolledBack;

    /** 是否已回退产品费用核销状态（SETTLED -> PAYING） */
    private Integer feeRolledBack;

    /** 退票来源（WEBHOOK / ACTIVE_POLL / RECONCILE / MANUAL） */
    private String bounceChannel;

    private String bounceReason;

    /** 冲正状态：COMPLETED-已全自动冲正 / CLAWBACK_PENDING-待追回客户余额 */
    private String status;

    private String orgCode;
    private LocalDateTime bounceTime;
    private String operatorName;
}
