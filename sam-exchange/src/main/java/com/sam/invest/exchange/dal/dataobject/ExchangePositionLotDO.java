package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_position_lot")
public class ExchangePositionLotDO extends BaseDO {

    private Long positionId;
    private Long customerId;
    private Long shareholderId;
    private String exchange;
    private String securityCode;
    private String orderNo;
    private String execId;
    private LocalDate buyDate;
    private Long origQty;
    private Long remainQty;
    private BigDecimal costPrice;
    private Long feeFen;
    private String orgCode;
    private String bookCode;
}
