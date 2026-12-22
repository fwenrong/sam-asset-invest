package com.sam.invest.exchange.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("exchange_execution")
public class ExchangeExecutionDO extends BaseDO {

    private Long orderId;
    private String orderNo;
    private String brokerOrderId;
    private String execId;
    private String execType;
    private Long customerId;
    private Long shareholderId;
    private String exchange;
    private String securityCode;
    private String side;
    private BigDecimal execPrice;
    private Long execQty;
    private Long execAmountFen;
    private Long commissionFen;
    private Long stampDutyFen;
    private Long transferFeeFen;
    private Long handlingFeeFen;
    private Long secMgmtFeeFen;
    private Long totalFeeFen;
    private Long netAmountFen;
    private Long realizedPnlFen;
    private LocalDateTime execTime;
    private String rawPayload;
}
