package com.sam.invest.product.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.product.dal.dataobject.ProductDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 产品 Mapper。
 */
@Mapper
public interface ProductMapper extends BaseMapper<ProductDO> {

    default ProductDO selectByProductCode(String productCode) {
        return selectOne(new LambdaQueryWrapper<ProductDO>().eq(ProductDO::getProductCode, productCode));
    }

    /** 原子扣减货币基金 T+0 垫资池余额（防并发超额垫资） */
    @Update("UPDATE product SET quick_redeem_advance_balance = quick_redeem_advance_balance - #{amountFen}, "
            + "updater = #{operator} "
            + "WHERE id = #{productId} AND deleted = 0 AND quick_redeem_advance_balance >= #{amountFen}")
    int deductQuickRedeemPool(@Param("productId") Long productId,
                              @Param("amountFen") Long amountFen,
                              @Param("operator") String operator);

    /** 回补货币基金 T+0 垫资池余额 */
    @Update("UPDATE product SET quick_redeem_advance_balance = LEAST(COALESCE(quick_redeem_advance_max, quick_redeem_advance_balance + #{amountFen}), "
            + "quick_redeem_advance_balance + #{amountFen}), updater = #{operator} "
            + "WHERE id = #{productId} AND deleted = 0")
    int replenishQuickRedeemPool(@Param("productId") Long productId,
                                 @Param("amountFen") Long amountFen,
                                 @Param("operator") String operator);
}
