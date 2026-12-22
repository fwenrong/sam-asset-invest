package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_position")
public class ExchangePositionDO extends BaseDO {

    private Long customerId;
    private Long shareholderId;
    private String exchange;
    private String securityCode;
    private Long totalQty;
    private Long availableQty;
    private Long todayBoughtQty;
    private Long frozenSellQty;
    private BigDecimal avgCost;
    private String costMethod;
    private Long realizedPnlFen;
    private Long totalFeeFen;
    private String orgCode;
    private String bookCode;
}
