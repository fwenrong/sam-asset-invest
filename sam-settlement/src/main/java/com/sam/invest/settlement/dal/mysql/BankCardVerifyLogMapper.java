package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface BankCardVerifyLogMapper extends BaseMapper<BankCardVerifyLogDO> {

    default List<BankCardVerifyLogDO> selectRecentByAccountId(Long fundAccountId, int limit) {
        return selectList(new LambdaQueryWrapper<BankCardVerifyLogDO>()
                .eq(fundAccountId != null, BankCardVerifyLogDO::getFundAccountId, fundAccountId)
                .orderByDesc(BankCardVerifyLogDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }
}
