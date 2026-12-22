package com.sam.invest.exchange.controller.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Data
public class ExchangePreTradeCheckRespVO {

    private boolean passed;
    private String exchange;
    private String securityCode;
    private String securityName;
    private String side;
    private BigDecimal price;
    private Long qty;
    private Long estimatedAmountFen;
    private String estimatedAmountYuan;
    private BigDecimal upperLimit;
    private BigDecimal lowerLimit;
    private BigDecimal referencePrice;
    private BigDecimal cageUpper;
    private BigDecimal cageLower;
    private Long fundAvailableFen;
    private String fundAvailableYuan;
    private Long positionAvailableQty;
    private Long positionTodayBoughtQty;
    private boolean sessionOpen;
    private String sessionCode;
    private String sessionName;
    private boolean blacklistHit;
    private boolean washTradeHit;
    private Long ruleVersionId;
    private List<String> reasons = new ArrayList<>();
    private String riskEvidenceJson;
}
