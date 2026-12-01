package com.sam.invest.product.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.product.dal.dataobject.ProductNavDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 产品净值 Mapper。
 */
@Mapper
public interface ProductNavMapper extends BaseMapper<ProductNavDO> {

    default List<ProductNavDO> selectListByProductId(Long productId) {
        return selectList(new LambdaQueryWrapper<ProductNavDO>()
                .eq(ProductNavDO::getProductId, productId)
                .orderByAsc(ProductNavDO::getNavDate));
    }

    default ProductNavDO selectByProductAndDate(Long productId, String navDate) {
        return selectOne(new LambdaQueryWrapper<ProductNavDO>()
                .eq(ProductNavDO::getProductId, productId)
                .eq(ProductNavDO::getNavDate, navDate));
    }

    /** 查询不晚于指定日期的最新一条净值（分红除息日取净值） */
    default ProductNavDO selectLatestOnOrBefore(Long productId, java.time.LocalDate navDate) {
        return selectOne(new LambdaQueryWrapper<ProductNavDO>()
                .eq(ProductNavDO::getProductId, productId)
                .le(ProductNavDO::getNavDate, navDate)
                .orderByDesc(ProductNavDO::getNavDate)
                .last("LIMIT 1"));
    }
}
