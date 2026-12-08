package com.sam.invest.customer.controller.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class BankCardVerifyRespVO {

    private Long accountId;
    private boolean passed;
    private Integer verifyStatus;
    private String verifyNo;
    private String channelCode;
    private String traceNo;
    private String failReason;
    private String verifyMobile;
    private LocalDateTime verifyTime;
}
