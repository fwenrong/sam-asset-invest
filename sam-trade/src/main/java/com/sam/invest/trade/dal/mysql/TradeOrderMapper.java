package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.OrderDayAggRow;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 交易订单 Mapper。
 */
@Mapper
public interface TradeOrderMapper extends BaseMapper<TradeOrderDO> {

    default TradeOrderDO selectByOrderNo(String orderNo) {
        return selectOne(new LambdaQueryWrapper<TradeOrderDO>().eq(TradeOrderDO::getOrderNo, orderNo));
    }

    default TradeOrderDO selectByClientReqId(String clientReqId) {
        return selectOne(new LambdaQueryWrapper<TradeOrderDO>().eq(TradeOrderDO::getClientReqId, clientReqId));
    }

    /** 单日申赎金额聚合（SQL 聚合替代全量加载，百万级/日友好） */
    @Select("SELECT apply_date, SUM(CASE WHEN biz_type = 0 THEN amount END) AS purchase, "
            + "SUM(CASE WHEN biz_type = 1 THEN amount END) AS redeem, COUNT(*) AS cnt "
            + "FROM trade_order WHERE deleted = 0 AND status != 'CANCELLED' AND apply_date = #{date} "
            + "GROUP BY apply_date")
    OrderDayAggRow aggregateByDate(@Param("date") LocalDate date);

    /** 区间申赎金额按日聚合（近 7 日对比图用） */
    @Select("SELECT apply_date, SUM(CASE WHEN biz_type = 0 THEN amount END) AS purchase, "
            + "SUM(CASE WHEN biz_type = 1 THEN amount END) AS redeem, COUNT(*) AS cnt "
            + "FROM trade_order WHERE deleted = 0 AND status != 'CANCELLED' AND apply_date >= #{begin} "
            + "GROUP BY apply_date")
    List<OrderDayAggRow> aggregateByDateRange(@Param("begin") LocalDate begin);

    @Select("SELECT COALESCE(SUM(amount), 0) FROM trade_order "
            + "WHERE deleted = 0 AND biz_type = 0 AND customer_id = #{customerId} "
            + "AND product_id = #{productId} AND apply_date = #{applyDate} AND status <> 'CANCELLED'")
    Long sumDailyPurchaseAmount(@Param("customerId") Long customerId,
                                @Param("productId") Long productId,
                                @Param("applyDate") LocalDate applyDate);

    @Select("SELECT COALESCE(SUM(amount), 0) FROM trade_order "
            + "WHERE deleted = 0 AND biz_type = 0 AND customer_id = #{customerId} "
            + "AND product_id = #{productId} AND status IN ('SUBMIT', 'PAID', 'CONFIRMED')")
    Long sumPendingPurchaseAmount(@Param("customerId") Long customerId,
                                  @Param("productId") Long productId);

    /** 游标分页按状态扫描订单（避免全表加载 OOM） */
    default List<TradeOrderDO> selectByStatusAfterId(String status, Integer bizType, Long afterId, int limit) {
        LambdaQueryWrapper<TradeOrderDO> qw = new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getStatus, status)
                .eq(bizType != null, TradeOrderDO::getBizType, bizType)
                .gt(afterId != null && afterId > 0, TradeOrderDO::getId, afterId)
                .orderByAsc(TradeOrderDO::getId)
                .last("LIMIT " + Math.max(1, limit));
        return selectList(qw);
    }
}
