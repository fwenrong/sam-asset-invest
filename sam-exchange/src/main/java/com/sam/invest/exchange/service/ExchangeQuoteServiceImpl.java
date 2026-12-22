package com.sam.invest.exchange.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeQuoteSnapshotDO;
import com.sam.invest.exchange.dal.dataobject.ExchangeSecurityDO;
import com.sam.invest.exchange.dal.mysql.ExchangeQuoteSnapshotMapper;
import com.sam.invest.exchange.dal.mysql.ExchangeSecurityMapper;
import com.sam.invest.exchange.enums.ErrorCodeConstants;
import com.sam.invest.exchange.quote.MarketQuoteAdapter;
import com.sam.invest.exchange.service.manager.ExchangeManager;
import com.sam.invest.system.util.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ExchangeQuoteServiceImpl implements ExchangeQuoteService {

    private final ExchangeQuoteSnapshotMapper quoteMapper;
    private final ExchangeSecurityMapper securityMapper;
    private final MarketQuoteAdapter marketQuoteAdapter;
    private final ExchangeManager exchangeManager;

    @Override
    public List<ExchangeQuoteSnapshotDO> listQuotes(String exchange, String keyword) {
        return quoteMapper.selectList(new LambdaQueryWrapper<ExchangeQuoteSnapshotDO>()
                .eq(StringUtils.hasText(exchange), ExchangeQuoteSnapshotDO::getExchange, exchange == null ? null : exchange.trim().toUpperCase())
                .like(StringUtils.hasText(keyword), ExchangeQuoteSnapshotDO::getSecurityCode, keyword == null ? null : keyword.trim().toUpperCase())
                .orderByAsc(ExchangeQuoteSnapshotDO::getExchange, ExchangeQuoteSnapshotDO::getSecurityCode));
    }

    @Override
    public ExchangeQuoteSnapshotDO getQuote(String exchange, String securityCode) {
        return quoteMapper.selectOne(new LambdaQueryWrapper<ExchangeQuoteSnapshotDO>()
                .eq(ExchangeQuoteSnapshotDO::getExchange, exchange.trim().toUpperCase())
                .eq(ExchangeQuoteSnapshotDO::getSecurityCode, securityCode.trim().toUpperCase()));
    }

    @Override
    public ExchangeQuoteSnapshotDO refreshQuote(Long securityId) {
        ExchangeSecurityDO sec = securityMapper.selectById(securityId);
        if (sec == null) {
            throw ErrorCodeConstants.SECURITY_NOT_EXISTS.exception();
        }
        ExchangeQuoteSnapshotDO prev = getQuote(sec.getExchange(), sec.getSecurityCode());
        ExchangeQuoteSnapshotDO next = marketQuoteAdapter.fetchQuote(sec, prev);
        if (prev != null) {
            next.setId(prev.getId());
            next.setCreator(prev.getCreator());
        } else {
            next.setCreator(SecurityUtils.getUsernameOrSystem());
        }
        next.setUpdater(SecurityUtils.getUsernameOrSystem());
        return exchangeManager.saveQuoteSnapshotAtomically(next);
    }

    @Override
    public int refreshAllQuotes() {
        List<ExchangeSecurityDO> all = securityMapper.selectList(
                new LambdaQueryWrapper<ExchangeSecurityDO>().eq(ExchangeSecurityDO::getStatus, 0));
        int count = 0;
        for (ExchangeSecurityDO sec : all) {
            refreshQuote(sec.getId());
            count++;
        }
        return count;
    }
}
