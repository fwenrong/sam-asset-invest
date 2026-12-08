package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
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
                .orderByAsc(BankGatewayTxnDO::getUpdateTime, BankGatewayTxnDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    default List<BankGatewayTxnDO> selectPreparedBatch(int limit) {
        return selectList(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getStatus, "PREPARED")
                .orderByAsc(BankGatewayTxnDO::getUpdateTime, BankGatewayTxnDO::getId)
                .last("LIMIT " + limit));
    }

    @Select("""
            SELECT COUNT(*) FROM (
                SELECT g.id
                FROM bank_gateway_txn g
                LEFT JOIN customer_fund_txn f ON f.bill_no = g.gateway_txn_no AND f.deleted = 0
                  AND f.biz_type = CASE WHEN g.biz_type = 'CUSTOMER_RECHARGE' THEN 'RECHARGE' ELSE 'WITHDRAW' END
                WHERE g.deleted = 0 AND g.status = 'SUCCESS'
                  AND g.biz_type IN ('CUSTOMER_RECHARGE', 'CUSTOMER_WITHDRAW')
                  AND g.settled_time >= #{start} AND g.settled_time < #{end}
                GROUP BY g.id, g.amount, g.fund_account_id
                HAVING COUNT(f.id) <> 1 OR COALESCE(SUM(f.amount), 0) <> g.amount
                  OR MAX(f.account_id) <> g.fund_account_id
            ) differences
            """)
    long countFundLedgerDiffs(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
