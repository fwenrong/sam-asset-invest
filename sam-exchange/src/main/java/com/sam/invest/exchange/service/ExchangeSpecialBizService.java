package com.sam.invest.exchange.service;

import com.sam.invest.exchange.controller.vo.ExchangeCbondReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeCorporateActionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfOrderReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeEtfPcfSaveReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeCorporateActionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeEtfPcfDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;

import java.util.List;

public interface ExchangeSpecialBizService {

    ExchangeCorporateActionDO saveCorporateAction(ExchangeCorporateActionSaveReqVO reqVO);

    List<ExchangeCorporateActionDO> listCorporateActions(String exchange, String securityCode);

    ExchangeCorporateActionDO executeCorporateAction(Long actionId);

    ExchangeEtfPcfDO saveEtfPcf(ExchangeEtfPcfSaveReqVO reqVO);

    List<ExchangeEtfPcfDO> listEtfPcfs(String exchange, String etfCode);

    ExchangeSpecialOrderDO submitEtfCreationOrRedemption(ExchangeEtfOrderReqVO reqVO);

    ExchangeSpecialOrderDO submitCbondAction(ExchangeCbondReqVO reqVO);

    List<ExchangeSpecialOrderDO> listSpecialOrders(String bizCategory, String exchange);
}
