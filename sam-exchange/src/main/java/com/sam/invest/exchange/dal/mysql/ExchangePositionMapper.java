package com.sam.invest.exchange.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.exchange.dal.dataobject.ExchangePositionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ExchangePositionMapper extends BaseMapper<ExchangePositionDO> {

    @Select("SELECT * FROM exchange_position WHERE customer_id = #{customerId} " +
            "AND shareholder_id = #{shareholderId} AND exchange = #{exchange} " +
            "AND security_code = #{securityCode} AND deleted = 0 FOR UPDATE")
    ExchangePositionDO selectForUpdate(@Param("customerId") Long customerId,
                                       @Param("shareholderId") Long shareholderId,
                                       @Param("exchange") String exchange,
                                       @Param("securityCode") String securityCode);
}
