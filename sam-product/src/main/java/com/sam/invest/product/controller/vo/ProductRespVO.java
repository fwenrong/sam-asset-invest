package com.sam.invest.product.controller.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
public class ProductRespVO {

    private Long id;
    private String productCode;
    private String name;
    private String shortName;
    private Integer type;
    private String shareClass;
    private String riskLevel;
    private Integer forbidMismatch;
    private Integer coolingPeriodHours;
    private BigDecimal nav;
    private BigDecimal navAcc;
    private LocalDate navDate;
    /** 日涨跌幅（较前一净值日，%）；列表展示用 */
    private BigDecimal navChangePct;
    /** 产品规模（分） */
    private Long scale;
    private String manager;
    private String custodian;
    private BigDecimal feePurchase;
    private BigDecimal feeRedeem;
    private BigDecimal feeManagement;
    private BigDecimal feeCustodian;
    private BigDecimal feeSalesService;
    private Long minPurchaseAmount;
    private Long minAddPurchaseAmount;
    private Long maxSinglePurchaseAmount;
    private Long dailyPurchaseLimit;
    private Long maxHoldingAmount;
    private BigDecimal minRedeemShares;
    private BigDecimal minHoldingShares;
    private LocalDate estDate;
    private LocalDate raiseStartDate;
    private LocalDate raiseEndDate;
    private LocalDate closedEndDate;
    private BigDecimal raiseInterestRate;
    private Long minEstablishAmount;
    private Integer minEstablishHolders;
    private String raiseFailReason;
    private LocalDate liquidateDate;
    private String liquidateReason;
    private Integer hugeRedeemEnabled;
    private BigDecimal hugeRedeemThreshold;
    private String hugeRedeemPolicy;
    private Integer quickRedeemEnabled;
    private Long quickRedeemDailyLimit;
    private Long quickRedeemAdvanceMax;
    private Long quickRedeemAdvanceBalance;
    private BigDecimal profit10k;
    private BigDecimal annualized7d;
    private Integer status;
    private String orgCode;
    private String bookCode;
    private String remark;
    private LocalDateTime createTime;

    /** 募集账户（缴款入金）：开户行 */
    private String raiseBankName;
    /** 募集账户（缴款入金）：账号 */
    private String raiseBankAccountNo;
    /** 募集账户（缴款入金）：户名 */
    private String raiseBankAccountName;
    /** 募集账户联行号 */
    private String raiseBankNo;
    /** 产品专户（返款出金）：开户行 */
    private String productBankName;
    /** 产品专户（返款出金）：账号 */
    private String productBankAccountNo;
    /** 产品专户（返款出金）：户名 */
    private String productBankAccountName;
    /** 产品专户联行号 */
    private String productBankNo;

    private List<NavPoint> navHistory;
    private List<ProductFeeTierVO> feeTiers;

    @Data
    public static class NavPoint {
        private String navDate;
        private BigDecimal nav;
        private BigDecimal navAcc;
        private String sourceCode;
        private Integer version;
        private Integer correctedFlag;
        private String correctionReason;
    }
}
