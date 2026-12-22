package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeExecutionDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ExchangeExecutionMapper extends BaseMapper<ExchangeExecutionDO> {
}
