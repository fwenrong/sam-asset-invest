package com.sam.invest.product.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.product.dal.dataobject.ProductFeeTierDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface ProductFeeTierMapper extends BaseMapper<ProductFeeTierDO> {

    default List<ProductFeeTierDO> selectByProduct(Long productId, Integer bizType) {
        return selectList(new LambdaQueryWrapper<ProductFeeTierDO>()
                .eq(ProductFeeTierDO::getProductId, productId)
                .eq(bizType != null, ProductFeeTierDO::getBizType, bizType)
                .orderByAsc(ProductFeeTierDO::getBizType)
                .orderByAsc(ProductFeeTierDO::getThresholdMin)
                .orderByAsc(ProductFeeTierDO::getId));
    }
}
