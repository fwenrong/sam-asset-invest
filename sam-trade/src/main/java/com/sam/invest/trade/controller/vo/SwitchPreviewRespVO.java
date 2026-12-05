package com.sam.invest.trade.controller.vo;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class SwitchPreviewRespVO {

    private Boolean pass;
    private String blockReason;

    private String riskCheckStatus;
    private String riskCheckMessage;

    private BigDecimal fromTotalShares;
    private BigDecimal fromFrozenShares;
    private BigDecimal fromAvailableShares;
    private BigDecimal switchShares;

    private Long estimatedOutAmount;
    private Long estimatedOutFee;
    private Long estimatedInFee;
    private Long estimatedInNetAmount;
    private BigDecimal estimatedInShares;

    private Boolean punitiveFeeTriggered;
    private String feeRemark;

    private java.time.LocalDate applyDate;
    private java.time.LocalDate confirmDate;
    private Boolean afterCutOff;
    private String cutOffNotice;
}
