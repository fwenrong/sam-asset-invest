package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_special_order")
public class ExchangeSpecialOrderDO extends BaseDO {

    private String bizNo;
    private String bizCategory;
    private Long customerId;
    private Long shareholderId;
    private Long fundAccountId;
    private String exchange;
    private String securityCode;
    private String securityName;
    private Long applyQty;
    private String targetCode;
    private Long targetQty;
    private BigDecimal convertPrice;
    private Long cashDiffFen;
    private String status;
    private String detailJson;
    private LocalDate bizDate;
}
