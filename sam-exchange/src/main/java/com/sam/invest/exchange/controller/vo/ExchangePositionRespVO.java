package com.sam.invest.exchange.controller.vo;

import lombok.Data;

import java.math.BigDecimal;

@Data
public class ExchangePositionRespVO {

    private Long id;
    private Long customerId;
    private String customerName;
    private Long shareholderId;
    private String shareholderNo;
    private String exchange;
    private String securityCode;
    private String securityName;
    private Long totalQty;
    private Long availableQty;
    private Long todayBoughtQty;
    private Long frozenSellQty;
    private BigDecimal avgCost;
    private BigDecimal lastPrice;
    private Long marketValueFen;
    private String marketValueYuan;
    private Long unrealizedPnlFen;
    private String unrealizedPnlYuan;
    private String costMethod;
    private Long realizedPnlFen;
    private String realizedPnlYuan;
    private Long totalFeeFen;
    private String totalFeeYuan;
    private String orgCode;
    private String bookCode;
}
