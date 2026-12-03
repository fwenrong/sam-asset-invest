package com.sam.invest.holding.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.holding.dal.dataobject.HoldingLotDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface HoldingLotMapper extends BaseMapper<HoldingLotDO> {

    /** FIFO 顺序读取剩余份额 > 0 的批次（调用方应已持有 holding 行锁，保证并发串行） */
    default List<HoldingLotDO> selectPositiveLotsFifo(Long customerId, Long productId) {
        return selectList(new LambdaQueryWrapper<HoldingLotDO>()
                .eq(HoldingLotDO::getCustomerId, customerId)
                .eq(HoldingLotDO::getProductId, productId)
                .gt(HoldingLotDO::getRemainingShares, BigDecimal.ZERO)
                .orderByAsc(HoldingLotDO::getBizDate)
                .orderByAsc(HoldingLotDO::getId));
    }

    @Select("SELECT COUNT(*) FROM holding_lot WHERE customer_id = #{customerId} AND product_id = #{productId} AND deleted = 0")
    long countHistoryLots(@Param("customerId") Long customerId, @Param("productId") Long productId);
}
