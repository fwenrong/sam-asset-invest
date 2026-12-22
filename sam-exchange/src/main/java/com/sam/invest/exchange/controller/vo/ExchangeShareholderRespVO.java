package com.sam.invest.exchange.controller.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class ExchangeShareholderRespVO {

    private Long id;
    private Long customerId;
    private String customerNo;
    private String customerName;
    private String exchange;
    private String shareholderNo;
    private String pbuCode;
    private Integer designatedStatus;
    private Integer status;
    private String orgCode;
    private String bookCode;
    private String remark;
    private LocalDateTime createTime;
}
