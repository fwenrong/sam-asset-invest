package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeMarketSessionDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ExchangeMarketSessionMapper extends BaseMapper<ExchangeMarketSessionDO> {
}
