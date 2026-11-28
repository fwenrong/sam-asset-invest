package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * TA 确认记录 Mapper。
 */
@Mapper
public interface TaConfirmMapper extends BaseMapper<TaConfirmDO> {

    default TaConfirmDO selectByOrderId(Long orderId) {
        return selectOne(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(TaConfirmDO::getOrderId, orderId)
                .last("LIMIT 1"));
    }

    default Long countByPrefix(String prefix) {
        return selectCount(new LambdaQueryWrapper<TaConfirmDO>().likeRight(TaConfirmDO::getConfirmNo, prefix));
    }

    default List<TaConfirmDO> selectByCustomerProduct(Long customerId, Long productId) {
        return selectList(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(customerId != null, TaConfirmDO::getCustomerId, customerId)
                .eq(productId != null, TaConfirmDO::getProductId, productId)
                .orderByDesc(TaConfirmDO::getId));
    }
}
