package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_gateway_txn")
public class BankGatewayTxnDO extends BaseDO {

    private String gatewayTxnNo;

    private String clientReqId;

    /** BILL_PAYOUT / BILL_WITHHOLD / CUSTOMER_RECHARGE / CUSTOMER_WITHDRAW */
    private String bizType;

    private Long refId;

    private String refNo;

    private Long customerId;

    private String customerName;

    private Long fundAccountId;

    private String channelCode;

    private String providerTxnNo;

    private Long amount;

    private String bankName;

    private String bankAccountNo;

    private String ourAccountNo;

    /** PROCESSING / SUCCESS / BOUNCED / FAILED */
    private String status;

    private String failReason;

    private String requestPayload;

    private String callbackPayload;

    private Integer notifyCount;

    private LocalDateTime submittedTime;

    private LocalDateTime settledTime;

    private String remark;
}
