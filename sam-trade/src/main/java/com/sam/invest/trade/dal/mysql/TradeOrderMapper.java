package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.OrderDayAggRow;
import com.sam.invest.trade.dal.dataobject.TradeOrderDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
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

    /** 统计单客户×产品当日 T+0 快速赎回已用总额（分） */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM trade_order "
            + "WHERE deleted = 0 AND biz_type = 1 AND redeem_mode = 3 AND customer_id = #{customerId} "
            + "AND product_id = #{productId} AND apply_date = #{applyDate} AND status <> 'CANCELLED'")
    Long sumDailyQuickRedeemAmount(@Param("customerId") Long customerId,
                                   @Param("productId") Long productId,
                                   @Param("applyDate") LocalDate applyDate);

    /** 统计某产品在指定受理日待确认+已确认普通赎回申请折算份额合计（含T+1普通赎回，不含T+0快赎） */
    @Select("SELECT COALESCE(SUM(COALESCE(frozen_shares, shares, 0)), 0) FROM trade_order "
            + "WHERE deleted = 0 AND biz_type = 1 AND redeem_mode <> 3 AND product_id = #{productId} "
            + "AND apply_date = #{applyDate} AND status IN ('SUBMIT', 'CONFIRMED', 'COMPLETED')")
    BigDecimal sumDayRedeemShares(@Param("productId") Long productId,
                                  @Param("applyDate") LocalDate applyDate);

    /** 统计某产品在指定受理日有效申购总额（分，用于净赎回抵减） */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM trade_order "
            + "WHERE deleted = 0 AND biz_type = 0 AND product_id = #{productId} "
            + "AND apply_date = #{applyDate} AND status <> 'CANCELLED'")
    Long sumDayPurchaseAmountByProduct(@Param("productId") Long productId,
                                       @Param("applyDate") LocalDate applyDate);

    /** 查询某产品在指定受理日待确认（SUBMIT）普通赎回订单列表 */
    default List<TradeOrderDO> selectDaySubmitRedeems(Long productId, LocalDate applyDate) {
        return selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, 1)
                .ne(TradeOrderDO::getRedeemMode, 3)
                .eq(TradeOrderDO::getProductId, productId)
                .eq(TradeOrderDO::getApplyDate, applyDate)
                .eq(TradeOrderDO::getStatus, "SUBMIT")
                .orderByAsc(TradeOrderDO::getId));
    }

    /** 查询募集期产品已缴款（PAID）认购订单列表，供基金成立日统一按面值折算 */
    default List<TradeOrderDO> selectPaidSubscriptionsByProduct(Long productId) {
        return selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getBizType, 0)
                .eq(TradeOrderDO::getOrderKind, 1)
                .eq(TradeOrderDO::getProductId, productId)
                .eq(TradeOrderDO::getStatus, "PAID")
                .orderByAsc(TradeOrderDO::getId));
    }

    /** 查询指定产品待缴款/待确认（SUBMIT）订单列表 */
    default List<TradeOrderDO> selectSubmitOrdersByProduct(Long productId) {
        return selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getProductId, productId)
                .eq(TradeOrderDO::getStatus, "SUBMIT")
                .orderByAsc(TradeOrderDO::getId));
    }

    /** 查询指定产品尚未进入终态（SUBMIT/PAID/CONFIRMED）的在途订单列表 */
    default List<TradeOrderDO> selectNonFinalOrdersByProduct(Long productId) {
        return selectList(new LambdaQueryWrapper<TradeOrderDO>()
                .eq(TradeOrderDO::getProductId, productId)
                .in(TradeOrderDO::getStatus, "SUBMIT", "PAID", "CONFIRMED")
                .orderByAsc(TradeOrderDO::getId));
    }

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
