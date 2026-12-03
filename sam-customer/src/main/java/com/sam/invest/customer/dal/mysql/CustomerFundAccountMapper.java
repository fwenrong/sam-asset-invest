package com.sam.invest.customer.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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

    @Select("SELECT * FROM customer_fund_account WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    CustomerFundAccountDO lockById(@Param("id") Long id);

    @Select("SELECT * FROM customer_fund_account WHERE customer_id = #{customerId} AND status = 0 AND deleted = 0 ORDER BY id ASC LIMIT 1 FOR UPDATE")
    CustomerFundAccountDO lockActiveByCustomerId(@Param("customerId") Long customerId);

    @Select("SELECT * FROM customer_fund_account WHERE customer_id = #{customerId} AND deleted = 0 ORDER BY status ASC, id ASC LIMIT 1 FOR UPDATE")
    CustomerFundAccountDO lockPreferredByCustomerId(@Param("customerId") Long customerId);
}
