package com.sam.invest.product.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 产品 Mapper。
 */
@Mapper
public interface ProductMapper extends BaseMapper<ProductDO> {

    default ProductDO selectByProductCode(String productCode) {
        return selectOne(new LambdaQueryWrapper<ProductDO>().eq(ProductDO::getProductCode, productCode));
    }
}
