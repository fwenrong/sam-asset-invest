package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BankGatewayChannelMapper extends BaseMapper<BankGatewayChannelDO> {

    default BankGatewayChannelDO selectByChannelCode(String channelCode) {
        return selectOne(new LambdaQueryWrapper<BankGatewayChannelDO>()
                .eq(BankGatewayChannelDO::getChannelCode, channelCode)
                .last("LIMIT 1"));
    }

    default List<BankGatewayChannelDO> selectAllOrdered() {
        return selectList(new LambdaQueryWrapper<BankGatewayChannelDO>()
                .orderByAsc(BankGatewayChannelDO::getPriority)
                .orderByAsc(BankGatewayChannelDO::getId));
    }

    default List<BankGatewayChannelDO> selectEnabledOrdered() {
        return selectList(new LambdaQueryWrapper<BankGatewayChannelDO>()
                .eq(BankGatewayChannelDO::getEnabled, 1)
                .orderByAsc(BankGatewayChannelDO::getPriority)
                .orderByAsc(BankGatewayChannelDO::getId));
    }
}
