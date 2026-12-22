package com.sam.invest.exchange.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.broker.BrokerOrderGateway;
import com.sam.invest.exchange.controller.vo.ExchangeExecutionReportReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;

import java.math.BigDecimal;

public interface ExchangeExecutionService {

    BrokerOrderGateway.GatewayStatus getGatewayStatus();

    BrokerOrderGateway.GatewayStatus disconnectGateway();

    BrokerOrderGateway.GatewayStatus reconnectAndSync();

    int syncOpenOrders();

    ExchangeExecutionDO onExecutionReport(ExchangeExecutionReportReqVO reqVO);

    ExchangeExecutionDO simulateFill(Long orderId, Long execQty, BigDecimal execPrice);

    PageResult<ExchangeExecutionDO> getExecutionPage(String exchange, String keyword, int pageNo, int pageSize);
}
