package com.sam.invest.exchange.service;

import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;

import java.util.List;

/**
 * 场内实时行情快照服务。
 */
public interface ExchangeQuoteService {

    List<ExchangeQuoteSnapshotDO> listQuotes(String exchange, String keyword);

    ExchangeQuoteSnapshotDO getQuote(String exchange, String securityCode);

    ExchangeQuoteSnapshotDO refreshQuote(Long securityId);

    int refreshAllQuotes();
}
