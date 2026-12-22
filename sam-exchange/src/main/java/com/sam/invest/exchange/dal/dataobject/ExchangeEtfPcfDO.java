package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_etf_pcf")
public class ExchangeEtfPcfDO extends BaseDO {

    private String pcfNo;
    private LocalDate tradeDate;
    private String exchange;
    private String etfCode;
    private String etfName;
    private Long creationUnitShares;
    private Long estimateCashFen;
    private Long cashComponentFen;
    private BigDecimal maxCashSubRatio;
    private BigDecimal navPerUnit;
    private String componentsJson;
    private String status;
}
