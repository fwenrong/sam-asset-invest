package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_order")
public class ExchangeOrderDO extends BaseDO {

    private String orderNo;
    private String clientReqId;
    private Long customerId;
    private Long shareholderId;
    private Long fundAccountId;
    private String exchange;
    private Long securityId;
    private String securityCode;
    private String securityName;
    private String side;
    private String orderType;
    private BigDecimal price;
    private Long qty;
    private Long filledQty;
    private BigDecimal avgFillPrice;
    private Long filledAmountFen;
    private Long frozenAmountFen;
    private Long frozenQty;
    private String brokerChannel;
    private String brokerOrderId;
    private java.time.LocalDateTime sentTime;
    private String status;
    private String riskEvidenceJson;
    private String rejectReason;
    private LocalDate tradeDate;
    private String orgCode;
    private String bookCode;
}
