package com.sam.invest.trade.controller.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class OrderRespVO {

    private Long id;
    private String orderNo;
    private Integer bizType;
    private Integer redeemMode;
    private Integer orderKind;
    private Long customerId;
    private String customerName;
    private Long productId;
    private String productCode;
    private String productName;
    private Long fundAccountId;
    private LocalDate applyDate;
    private LocalDate confirmDate;
    /** 金额（分） */
    private Long amount;
    private BigDecimal shares;
    private BigDecimal frozenShares;
    private BigDecimal nav;
    /** 费用（分） */
    private Long fee;
    private BigDecimal appliedFeeRate;
    private String feeRemark;
    private String status;
    private String statusLabel;
    private String cancelReason;
    private String remark;
    private LocalDateTime coolingUntil;
    private Integer callbackConfirmed;
    private LocalDateTime callbackTime;
    private String callbackOperator;
    private LocalDate deferredDate;
    private Integer hugeFlag;
    private Integer largeRedeemAction;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String riskEvidenceJson;

    /** 状态时间线（详情用） */
    private List<OrderLogRespVO> logs;
}
