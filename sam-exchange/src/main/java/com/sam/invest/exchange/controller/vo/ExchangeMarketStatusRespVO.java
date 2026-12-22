package com.sam.invest.exchange.controller.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExchangeMarketStatusRespVO {

    private String exchange;
    private String date;
    private String time;
    private boolean tradingDay;
    private String sessionCode;
    private String sessionName;
    private boolean allowOrder;
    private boolean allowCancel;
}
