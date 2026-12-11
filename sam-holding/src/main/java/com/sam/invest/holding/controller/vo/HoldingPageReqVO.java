package com.sam.invest.holding.controller.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 持仓分页多条件筛选请求（支持客户/代码/产品名称及总份额、浮动盈亏、盈亏比例区间）。
 */
@Data
public class HoldingPageReqVO {

    private int pageNo = 1;
    private int pageSize = 10;

    /** 精确客户 ID（兼容按客户直查） */
    private Long customerId;

    /** 精确产品 ID */
    private Long productId;

    /** 客户姓名或客户号模糊查询 */
    private String customerKeyword;

    /** 产品代码模糊查询 */
    private String productCode;

    /** 产品名称模糊查询 */
    private String productName;

    /** 总份额下限（含） */
    private BigDecimal minShares;

    /** 总份额上限（含） */
    private BigDecimal maxShares;

    /** 浮动盈亏下限（分，支持负数） */
    private Long minProfit;

    /** 浮动盈亏上限（分，支持负数） */
    private Long maxProfit;

    /** 浮动盈亏比例下限（%，如 -5.50） */
    private BigDecimal minProfitRate;

    /** 浮动盈亏比例上限（%，如 30.00） */
    private BigDecimal maxProfitRate;

    /** 内部数据权限过滤条件（后端自动填充） */
    private String scopeOrgCode;
    private java.util.List<Integer> scopeProductTypes;
}
