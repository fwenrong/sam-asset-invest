package com.sam.invest.exchange.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.dal.dataobject.ExchangeClearingReconDO;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionLotDO;
import com.sam.invest.exchange.fee.ExchangeFeeCalculator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public interface ExchangeClearingService {

    ExchangeFeeCalculator.FeeBreakdown calculateFee(
            String exchange, String securityType, String side, BigDecimal price, Long qty);

    void switchCostMethod(Long positionId, String costMethod);

    List<ExchangePositionLotDO> listPositionLots(Long positionId);

    ExchangeClearingReconDO runEodClearingAndRecon(
            LocalDate tradeDate, String exchange, BigDecimal brokerNetCashYuan, Integer brokerExecCount);

    PageResult<ExchangeClearingReconDO> getReconPage(String exchange, int pageNo, int pageSize);
}
