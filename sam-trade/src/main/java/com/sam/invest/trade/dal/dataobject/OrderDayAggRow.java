package com.sam.invest.trade.dal.dataobject;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 订单按日聚合行（仪表盘 SQL 聚合用，金额单位：分）。
 */
@Data
public class OrderDayAggRow {

    private String applyDate;

    /** 申购金额合计（分） */
    private BigDecimal purchase;

    /** 赎回金额合计（分） */
    private BigDecimal redeem;

    private Long cnt;
}
