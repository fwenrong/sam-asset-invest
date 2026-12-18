package com.sam.invest.dashboard.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.dashboard.dal.dataobject.FundAccountAnomalyDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FundAccountAnomalyMapper extends BaseMapper<FundAccountAnomalyDO> {
}
