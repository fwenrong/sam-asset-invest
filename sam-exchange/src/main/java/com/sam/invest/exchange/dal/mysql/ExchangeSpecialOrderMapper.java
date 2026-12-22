package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeSpecialOrderDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ExchangeSpecialOrderMapper extends BaseMapper<ExchangeSpecialOrderDO> {
}
