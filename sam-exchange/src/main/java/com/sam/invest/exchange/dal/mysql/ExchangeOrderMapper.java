package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangeOrderDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExchangeOrderMapper extends BaseMapper<ExchangeOrderDO> {

    @Select("SELECT * FROM exchange_order WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    ExchangeOrderDO selectForUpdate(@Param("id") Long id);
}
