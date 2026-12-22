package com.sam.invest.exchange.quote;

import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;

/**
 * 场内证券实时行情接入适配接口（Level-1 / Level-2 五档快照）。
 */
public interface MarketQuoteAdapter {

    /** 适配器通道编码（如 MOCK / SINA / L2_FEED） */
    String channelCode();

    /** 拉取指定证券最新五档行情快照 */
    ExchangeQuoteSnapshotDO fetchQuote(ExchangeSecurityDO security, ExchangeQuoteSnapshotDO previous);
}
