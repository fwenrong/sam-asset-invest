package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.ProductFeeAccrualDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;

@Mapper
public interface ProductFeeAccrualMapper extends BaseMapper<ProductFeeAccrualDO> {

    default ProductFeeAccrualDO selectByProductAndDate(Long productId, LocalDate accrualDate) {
        return selectOne(new LambdaQueryWrapper<ProductFeeAccrualDO>()
                .eq(ProductFeeAccrualDO::getProductId, productId)
                .eq(ProductFeeAccrualDO::getAccrualDate, accrualDate)
                .last("LIMIT 1"));
    }
}
