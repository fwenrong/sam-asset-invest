package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankTransactionDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BankTransactionMapper extends BaseMapper<BankTransactionDO> {

    /** 按银行流水号查询（唯一键兜底并发重复登记） */
    default BankTransactionDO selectByTxnNo(String txnNo) {
        return selectOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BankTransactionDO>()
                .eq(BankTransactionDO::getTxnNo, txnNo));
    }
}
