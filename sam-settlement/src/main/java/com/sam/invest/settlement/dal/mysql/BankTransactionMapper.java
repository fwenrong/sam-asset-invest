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

    /** 查询返款单关联的未冲正出金银行流水（direction = 1） */
    default BankTransactionDO selectLatestUnreversedOutflow(Long billId, String channelTxnNo) {
        BankTransactionDO byBill = billId == null ? null : selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<BankTransactionDO>()
                        .eq(BankTransactionDO::getBillId, billId)
                        .eq(BankTransactionDO::getDirection, 1)
                        .notExists("SELECT 1 FROM settlement_bounce_reversal r WHERE r.deleted = 0 AND r.orig_bank_txn_no = bank_transaction.txn_no")
                        .orderByDesc(BankTransactionDO::getId)
                        .last("LIMIT 1"));
        if (byBill != null || !org.springframework.util.StringUtils.hasText(channelTxnNo)) {
            return byBill;
        }
        BankTransactionDO byTxnNo = selectByTxnNo(channelTxnNo.trim());
        if (byTxnNo != null && Integer.valueOf(1).equals(byTxnNo.getDirection())) {
            return byTxnNo;
        }
        return null;
    }
}
