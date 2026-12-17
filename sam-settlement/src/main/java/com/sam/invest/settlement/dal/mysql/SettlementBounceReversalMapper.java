package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.SettlementBounceReversalDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface SettlementBounceReversalMapper extends BaseMapper<SettlementBounceReversalDO> {

    default SettlementBounceReversalDO selectByReversalNo(String reversalNo) {
        return selectOne(new LambdaQueryWrapper<SettlementBounceReversalDO>()
                .eq(SettlementBounceReversalDO::getReversalNo, reversalNo)
                .last("LIMIT 1"));
    }

    default List<SettlementBounceReversalDO> selectByBillId(Long billId) {
        return selectList(new LambdaQueryWrapper<SettlementBounceReversalDO>()
                .eq(SettlementBounceReversalDO::getBillId, billId)
                .orderByAsc(SettlementBounceReversalDO::getId));
    }
}
