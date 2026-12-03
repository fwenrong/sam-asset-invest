package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 交易订单（申购 / 赎回）。
 *
 * <p>冗余 customer_name / product_code / product_name 仅供列表展示，
 * 关联以 ID 为准；金额一律 Long（分），份额/净值一律 BigDecimal。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("trade_order")
public class TradeOrderDO extends BaseDO {

    /** 订单号：SG(申购)/SH(赎回) + yyMMdd + 5 位流水 */
    private String orderNo;

    /** 业务类型：0-申购 1-赎回 */
    private Integer bizType;

    /** 赎回模式：0-按金额 1-按份额 2-一键全额清仓 */
    private Integer redeemMode;

    private Long customerId;
    private String customerName;

    private Long productId;
    private String productCode;
    private String productName;

    /** 联动客户资金账户 ID */
    private Long fundAccountId;

    /** 申请日（T 日） */
    private LocalDate applyDate;

    /** 预计确认日（T+N，默认 T+1，跳过节假日为后续增强项） */
    private LocalDate confirmDate;

    /** 申购：申购金额；赎回：赎回金额（按份额 × 净值于确认时回填；MVP 按金额赎回）。单位：分 */
    private Long amount;

    /** 份额（申购确认后回填；赎回为按金额折算，确认时回填） */
    private BigDecimal shares;

    /** 赎回下单时冻结的在途份额 */
    private BigDecimal frozenShares;

    /** 适用净值（确认时回填） */
    private BigDecimal nav;

    /** 费用（确认时计算，分） */
    private Long fee;

    /** 实际适用费率 */
    private BigDecimal appliedFeeRate;

    /** 费率适用说明 */
    private String feeRemark;

    /** 状态：见 {@link com.sam.invest.trade.enums.OrderStatusEnum} */
    private String status;

    private String cancelReason;

    private String remark;

    /** 客户端幂等键（防重复下单，唯一约束兜底） */
    private String clientReqId;
}
