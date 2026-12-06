package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.EodBatchLogDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EodBatchLogMapper extends BaseMapper<EodBatchLogDO> {
}
