package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BankGatewayTxnMapper extends BaseMapper<BankGatewayTxnDO> {

    default BankGatewayTxnDO selectByGatewayTxnNo(String gatewayTxnNo) {
        return selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getGatewayTxnNo, gatewayTxnNo)
                .last("LIMIT 1"));
    }

    default BankGatewayTxnDO selectByProviderTxnNo(String providerTxnNo) {
        return selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getProviderTxnNo, providerTxnNo)
                .last("LIMIT 1"));
    }

    default BankGatewayTxnDO selectByClientReqId(String clientReqId) {
        return selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getClientReqId, clientReqId)
                .last("LIMIT 1"));
    }

    default List<BankGatewayTxnDO> selectProcessingBatch(String channelCode, int limit) {
        return selectList(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .eq(channelCode != null && !channelCode.isBlank(), BankGatewayTxnDO::getChannelCode, channelCode)
                .orderByAsc(BankGatewayTxnDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }
}
