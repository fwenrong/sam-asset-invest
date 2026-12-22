package com.sam.invest.exchange.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.exchange.controller.vo.ExchangeMarketSessionSaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeMarketStatusRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeOrderRuleCheckRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeSecuritySaveReqVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderRespVO;
import com.sam.invest.exchange.controller.vo.ExchangeShareholderSaveReqVO;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 场内证券主数据、股东账户与市场交易规则服务。
 */
public interface ExchangeRuleService {

    PageResult<ExchangeSecurityDO> getSecurityPage(String exchange, String securityType, Integer status, String keyword, int pageNo, int pageSize);

    Long saveSecurity(ExchangeSecuritySaveReqVO reqVO);

    void updateSecurityStatus(Long id, Integer status);

    ExchangeOrderRuleCheckRespVO validateOrderRule(ExchangeOrderRuleCheckReqVO reqVO);

    PageResult<ExchangeShareholderRespVO> getShareholderPage(String exchange, Long customerId, String keyword, int pageNo, int pageSize);

    Long saveShareholder(ExchangeShareholderSaveReqVO reqVO);

    void updateShareholderStatus(Long id, Integer status);

    List<ExchangeMarketSessionDO> listSessions(String exchange);

    Long saveSession(ExchangeMarketSessionSaveReqVO reqVO);

    ExchangeMarketStatusRespVO getMarketStatus(String exchange, LocalDateTime atTime);
}
