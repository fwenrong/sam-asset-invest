package com.sam.invest.product.controller.vo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 产品交易规则与阶梯费率保存请求。
 */
@Data
public class ProductRulesSaveReqVO {

    @NotNull(message = "产品 ID 不能为空")
    private Long productId;

    /** 适当性越级策略：1-严格拦截 0-需风险确认放行 */
    private Integer forbidMismatch;

    /** 越级申购冷静期小时数（0=不启用，推荐24） */
    private Integer coolingPeriodHours;

    private LocalDate raiseStartDate;
    private LocalDate raiseEndDate;
    private LocalDate closedEndDate;
    private BigDecimal raiseInterestRate;
    @Min(value = 0, message = "最低成立规模不能为负")
    private Long minEstablishAmount;
    @Min(value = 0, message = "最低有效认购户数不能为负")
    private Integer minEstablishHolders;
    private Integer hugeRedeemEnabled;
    private BigDecimal hugeRedeemThreshold;
    private String hugeRedeemPolicy;
    private Integer quickRedeemEnabled;
    private Long quickRedeemDailyLimit;
    private Long quickRedeemAdvanceMax;
    private Long quickRedeemAdvanceBalance;

    @Min(value = 0, message = "最低首次申购金额不能为负")
    private Long minPurchaseAmount;

    @Min(value = 0, message = "最低追加申购金额不能为负")
    private Long minAddPurchaseAmount;

    /** 单笔申购上限（分，NULL 不限） */
    private Long maxSinglePurchaseAmount;

    /** 单客户单日累计申购上限（分，NULL 不限） */
    private Long dailyPurchaseLimit;

    /** 单客户最大持有上限（分，NULL 不限） */
    private Long maxHoldingAmount;

    @DecimalMin(value = "0", message = "最低赎回份额不能为负")
    private BigDecimal minRedeemShares;

    @DecimalMin(value = "0", message = "最低保留持仓份额不能为负")
    private BigDecimal minHoldingShares;

    @Valid
    private List<ProductFeeTierVO> feeTiers;
}
