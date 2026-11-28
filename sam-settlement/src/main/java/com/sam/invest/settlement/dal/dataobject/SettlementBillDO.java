package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 清算单据：缴款单（客户资金流入系统）与返款单（资金划出给客户）。
 *
 * <pre>
 * 缴款单：PENDING(待确认) → ARRIVED(已到账)          [联动申购订单 SUBMIT → PAID]
 * 返款单：PENDING(待划款) → TRANSFERRED(已划出) → COMPLETED(已完成) [联动赎回订单 → COMPLETED]
 * </pre>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("settlement_bill")
public class SettlementBillDO extends BaseDO {

    /** 单据号：JK(缴款)/FK(返款) + yyMMdd + 4 位流水 */
    private String billNo;

    /** 类型：0-缴款单 1-返款单 */
    private Integer bizType;

    /** 来源：0-交易订单 1-分红发放 */
    private Integer sourceType;

    private Long orderId;
    private String orderNo;

    /** 分红明细 ID（sourceType=1 时） */
    private Long dividendDetailId;

    private Long customerId;
    private String customerName;

    /** 金额（分） */
    private Long amount;

    private String bankName;
    private String bankAccountNo;

    /** 产品侧开户行（缴款=募集户；返款=产品专户） */
    private String channelBankName;

    /** 产品侧账户账号（流水匹配键） */
    private String channelAccountNo;

    /** 产品侧账户户名 */
    private String channelAccountName;

    /** 状态：PENDING/ARRIVED/TRANSFERRED/COMPLETED/CANCELLED */
    private String status;

    /** 划款通道名称（如 mock / 工行直联） */
    private String channelName;

    /** 通道流水号（通道受理凭证） */
    private String channelTxnNo;

    /** 确认时间（到账 / 划出） */
    private LocalDateTime confirmTime;

    private String remark;
}
