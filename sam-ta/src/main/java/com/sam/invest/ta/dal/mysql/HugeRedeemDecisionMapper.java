package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.HugeRedeemDecisionDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;

@Mapper
public interface HugeRedeemDecisionMapper extends BaseMapper<HugeRedeemDecisionDO> {

    default HugeRedeemDecisionDO selectByProductAndDate(Long productId, LocalDate tradeDate) {
        return selectOne(new LambdaQueryWrapper<HugeRedeemDecisionDO>()
                .eq(HugeRedeemDecisionDO::getProductId, productId)
                .eq(HugeRedeemDecisionDO::getTradeDate, tradeDate)
                .last("LIMIT 1"));
    }
}
