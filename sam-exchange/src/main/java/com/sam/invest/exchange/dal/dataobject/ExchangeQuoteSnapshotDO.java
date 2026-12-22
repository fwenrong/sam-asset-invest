package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_quote_snapshot")
public class ExchangeQuoteSnapshotDO extends BaseDO {

    private String exchange;
    private String securityCode;
    private String sourceCode;
    private BigDecimal lastPrice;
    private BigDecimal prevClose;
    private BigDecimal openPrice;
    private BigDecimal highPrice;
    private BigDecimal lowPrice;
    private BigDecimal upperLimit;
    private BigDecimal lowerLimit;
    private BigDecimal bid1Price;
    private Long bid1Vol;
    private BigDecimal bid2Price;
    private Long bid2Vol;
    private BigDecimal bid3Price;
    private Long bid3Vol;
    private BigDecimal bid4Price;
    private Long bid4Vol;
    private BigDecimal bid5Price;
    private Long bid5Vol;
    private BigDecimal ask1Price;
    private Long ask1Vol;
    private BigDecimal ask2Price;
    private Long ask2Vol;
    private BigDecimal ask3Price;
    private Long ask3Vol;
    private BigDecimal ask4Price;
    private Long ask4Vol;
    private BigDecimal ask5Price;
    private Long ask5Vol;
    private Long volume;
    private Long turnoverFen;
    private LocalDateTime quoteTime;
}
