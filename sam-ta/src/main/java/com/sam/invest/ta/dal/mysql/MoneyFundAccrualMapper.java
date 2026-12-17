package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.MoneyFundAccrualDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;

@Mapper
public interface MoneyFundAccrualMapper extends BaseMapper<MoneyFundAccrualDO> {

    default MoneyFundAccrualDO selectByProductCustomerDate(Long productId, Long customerId, LocalDate date) {
        return selectOne(new LambdaQueryWrapper<MoneyFundAccrualDO>()
                .eq(MoneyFundAccrualDO::getProductId, productId)
                .eq(MoneyFundAccrualDO::getCustomerId, customerId)
                .eq(MoneyFundAccrualDO::getAccrualDate, date)
                .last("LIMIT 1"));
    }

    default MoneyFundAccrualDO selectByProductCustomerDateAndMode(Long productId, Long customerId,
                                                                 LocalDate date, String mode) {
        return selectOne(new LambdaQueryWrapper<MoneyFundAccrualDO>()
                .eq(MoneyFundAccrualDO::getProductId, productId)
                .eq(MoneyFundAccrualDO::getCustomerId, customerId)
                .eq(MoneyFundAccrualDO::getAccrualDate, date)
                .eq(MoneyFundAccrualDO::getAccrualMode, mode)
                .last("LIMIT 1"));
    }
}
