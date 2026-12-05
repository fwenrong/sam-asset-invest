package com.sam.invest.trade.controller.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 下单前实时试算与风控预检响应。
 */
@Data
public class OrderPreviewRespVO {

    /** 是否通过全部强校验 */
    private Boolean pass;
    /** 阻断原因（pass=false 时非空） */
    private String blockReason;

    /** 适当性核验：MATCH / MISMATCH_CONFIRMABLE / MISMATCH_BLOCKED / EXPIRED */
    private String riskCheckStatus;
    private String riskCheckMessage;
    private String customerRiskLevel;
    private String productRiskLevel;

    /** 是否属于追加申购 */
    private Boolean isAdditionalPurchase;

    /** 资金账户可用余额 / 总余额（分） */
    private Long fundAvailableBalance;
    private Long fundBalance;

    /** 持仓总份额 / 在途冻结 / 可用份额 */
    private BigDecimal totalShares;
    private BigDecimal frozenShares;
    private BigDecimal availableShares;

    /** 预估确认/冻结份额 */
    private BigDecimal estimatedShares;
    /** 预估交易金额（按份额/全额赎回时返回估算总额，分） */
    private Long estimatedAmount;
    /** 匹配费率、预估费用（分）、净申购/预计实得返款（分） */
    private BigDecimal effectiveFeeRate;
    private Long estimatedFee;
    private Long estimatedNetOrPayout;
    private Boolean punitiveFeeTriggered;
    private String feeRemark;

    /** 15:00 截点与生命周期预检字段 */
    private java.time.LocalDate applyDate;
    private java.time.LocalDate confirmDate;
    private Boolean afterCutOff;
    private String cutOffNotice;
    private Integer orderKind;
    private Integer coolingPeriodHours;
    private String hugeRedeemWarning;
    private Boolean quickRedeemAvailable;
    private Long quickRedeemDailyRemaining;
}
