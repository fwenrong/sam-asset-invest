package com.sam.invest.holding.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 持仓 Mapper。
 */
@Mapper
public interface HoldingMapper extends BaseMapper<HoldingDO> {

    default HoldingDO selectByCustomerAndProduct(Long customerId, Long productId) {
        return selectOne(new LambdaQueryWrapper<HoldingDO>()
                .eq(HoldingDO::getCustomerId, customerId)
                .eq(HoldingDO::getProductId, productId)
                .last("LIMIT 1"));
    }

    /**
     * 行锁读取（SELECT ... FOR UPDATE）：确认事务内串行化同一持仓的并发变更，
     * 使「余额校验 → 台账 afterShares 计算 → 扣减/加持仓」成为原子操作。
     * 必须在调用方事务内使用。
     */
    @Select("SELECT * FROM holding WHERE customer_id = #{customerId} AND product_id = #{productId} FOR UPDATE")
    HoldingDO lockByCustomerProduct(@Param("customerId") Long customerId, @Param("productId") Long productId);
}
