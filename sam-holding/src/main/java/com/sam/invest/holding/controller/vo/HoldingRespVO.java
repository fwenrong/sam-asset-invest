package com.sam.invest.holding.controller.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 持仓视图：市值与浮盈按产品最新净值实时计算。
 */
@Data
public class HoldingRespVO {

    private Long id;
    private Long customerId;
    private String customerName;
    private Long productId;
    private String productCode;
    private String productName;

    private BigDecimal shares;
    /** 在途冻结份额（待确认赎回占用） */
    private BigDecimal frozenShares;
    /** 可用份额 = shares - frozenShares */
    private BigDecimal availableShares;
    /** 持仓成本（分） */
    private Long costAmount;

    /** 默认分红方式：0-现金分红 1-红利再投 */
    private Integer dividendMethod;

    /** 最新单位净值 */
    private BigDecimal nav;
    /** 市值 = shares × nav（分） */
    private Long marketValue;
    /** 浮动盈亏 = marketValue - costAmount（正-盈红 负-亏绿，分） */
    private Long profit;
    /** 盈亏比例（%） */
    private BigDecimal profitRate;
}
