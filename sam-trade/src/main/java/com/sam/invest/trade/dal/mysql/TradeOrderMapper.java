package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 交易订单 Mapper。
 */
@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrderDO> {

    default TradeOrderDO selectByOrderNo(String orderNo) {
        return selectOne(new LambdaQueryWrapper<TradeOrderDO>().eq(TradeOrderDO::getOrderNo, orderNo));
    }

    default TradeOrderDO selectByClientReqId(String clientReqId) {
        return selectOne(new LambdaQueryWrapper<TradeOrderDO>().eq(TradeOrderDO::getClientReqId, clientReqId));
    }
}
