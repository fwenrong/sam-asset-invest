package com.sam.invest.exchange.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.controller.vo.ExchangeOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangePositionRespVO;
import com.sam.invest.exchange.controller.vo.ExchangePreTradeCheckRespVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;

import java.util.List;

public interface ExchangePreTradeService {

    List<ExchangePositionRespVO> listPositions(Long customerId, String exchange, String keyword);

    PageResult<ExchangeOrderDO> getOrderPage(String exchange, String side, String status, String keyword, int pageNo, int pageSize);

    ExchangePreTradeCheckRespVO preCheckOrder(ExchangeOrderReqVO reqVO);

    ExchangeOrderDO submitOrder(ExchangeOrderReqVO reqVO);

    void cancelOrder(Long orderId);
}
