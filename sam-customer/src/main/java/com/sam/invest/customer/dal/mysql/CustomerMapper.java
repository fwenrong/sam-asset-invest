package com.sam.invest.customer.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户 Mapper。
 */
@Mapper
public interface CustomerMapper extends BaseMapper<CustomerDO> {

    default CustomerDO selectByCustomerNo(String customerNo) {
        return selectOne(new LambdaQueryWrapper<CustomerDO>().eq(CustomerDO::getCustomerNo, customerNo));
    }

    default CustomerDO selectByCertNo(Integer certType, String certNo) {
        return selectOne(new LambdaQueryWrapper<CustomerDO>()
                .eq(CustomerDO::getCertType, certType)
                .eq(CustomerDO::getCertNo, certNo));
    }
}
