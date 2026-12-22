package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeShareholderAccountDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ExchangeShareholderAccountMapper extends BaseMapper<ExchangeShareholderAccountDO> {
}
