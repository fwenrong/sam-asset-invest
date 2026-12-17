package com.sam.invest.ta.service.manager;

import com.sam.invest.ta.dal.dataobject.OfdExchangeLogDO;
import com.sam.invest.ta.dal.mysql.OfdExchangeLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 中登 OFD 报盘交换日志原子事务 Manager。
 */
@Component
@RequiredArgsConstructor
public class OfdExchangeManager {

    private final OfdExchangeLogMapper ofdLogMapper;

    @Transactional(rollbackFor = Exception.class)
    public OfdExchangeLogDO insertLogAtomically(OfdExchangeLogDO logDO) {
        ofdLogMapper.insert(logDO);
        return logDO;
    }
}
