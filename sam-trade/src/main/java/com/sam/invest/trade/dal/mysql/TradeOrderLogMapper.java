package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.TradeOrderLogDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 订单流转日志 Mapper。
 */
@Mapper
public interface TradeOrderLogMapper extends BaseMapper<TradeOrderLogDO> {

    default List<TradeOrderLogDO> selectListByOrderId(Long orderId) {
        return selectList(new LambdaQueryWrapper<TradeOrderLogDO>()
                .eq(TradeOrderLogDO::getOrderId, orderId)
                .orderByAsc(TradeOrderLogDO::getId));
    }
}
