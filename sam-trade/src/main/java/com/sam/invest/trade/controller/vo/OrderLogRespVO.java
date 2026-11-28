package com.sam.invest.trade.controller.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class OrderLogRespVO {

    private Long id;
    private String fromStatus;
    private String toStatus;
    private String action;
    private String actionLabel;
    private String operator;
    private String remark;
    private LocalDateTime createTime;
}
