package com.sam.invest.customer.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 客户资金账户 Mapper。
 */
@Mapper
public interface CustomerFundAccountMapper extends BaseMapper<CustomerFundAccountDO> {

    default List<CustomerFundAccountDO> selectListByCustomerId(Long customerId) {
        return selectList(new LambdaQueryWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getCustomerId, customerId)
                .orderByAsc(CustomerFundAccountDO::getId));
    }
}
