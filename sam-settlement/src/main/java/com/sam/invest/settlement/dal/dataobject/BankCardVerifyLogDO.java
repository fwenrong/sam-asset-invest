package com.sam.invest.settlement.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("bank_card_verify_log")
public class BankCardVerifyLogDO extends BaseDO {

    private String verifyNo;

    private Long customerId;

    private Long fundAccountId;

    private String channelCode;

    private String accountName;

    private String idNoMasked;

    private String bankAccountMasked;

    private String mobileMasked;

    /** 1-通过 2-未通过 */
    private Integer status;

    private String failReason;

    private String providerTraceNo;

    private LocalDateTime verifyTime;
}
