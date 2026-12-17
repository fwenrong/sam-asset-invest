package com.sam.invest.holding.dal.mysql;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.holding.dal.dataobject.HoldingSnapshotDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.Map;

@Mapper
public interface HoldingSnapshotMapper extends BaseMapper<HoldingSnapshotDO> {

    @Insert("INSERT INTO holding_daily_snapshot ("
            + "snapshot_date, customer_id, customer_name, product_id, product_code, product_name, org_code, "
            + "shares, frozen_shares, available_shares, cost_amount, nav, market_value, unrealized_profit, profit_rate, dividend_method, creator, updater) "
            + "VALUES ("
            + "#{s.snapshotDate}, #{s.customerId}, #{s.customerName}, #{s.productId}, #{s.productCode}, #{s.productName}, #{s.orgCode}, "
            + "#{s.shares}, #{s.frozenShares}, #{s.availableShares}, #{s.costAmount}, #{s.nav}, #{s.marketValue}, #{s.unrealizedProfit}, #{s.profitRate}, #{s.dividendMethod}, #{s.creator}, #{s.updater}) "
            + "ON DUPLICATE KEY UPDATE "
            + "customer_name = VALUES(customer_name), product_name = VALUES(product_name), org_code = VALUES(org_code), "
            + "shares = VALUES(shares), frozen_shares = VALUES(frozen_shares), available_shares = VALUES(available_shares), "
            + "cost_amount = VALUES(cost_amount), nav = VALUES(nav), market_value = VALUES(market_value), "
            + "unrealized_profit = VALUES(unrealized_profit), profit_rate = VALUES(profit_rate), "
            + "dividend_method = VALUES(dividend_method), updater = VALUES(updater), deleted = 0")
    int upsertSnapshot(@Param("s") HoldingSnapshotDO snapshot);

    @Select("SELECT COUNT(*) AS rowCount, COALESCE(SUM(market_value), 0) AS totalMarketValue, "
            + "COALESCE(SUM(cost_amount), 0) AS totalCostAmount, COALESCE(SUM(unrealized_profit), 0) AS totalUnrealizedProfit "
            + "FROM holding_daily_snapshot WHERE deleted = 0 AND snapshot_date = #{snapshotDate} "
            + "AND (#{orgCode} IS NULL OR org_code = #{orgCode})")
    Map<String, Object> aggregateSummary(@Param("snapshotDate") LocalDate snapshotDate, @Param("orgCode") String orgCode);

    @Select("SELECT COUNT(*) FROM holding_daily_snapshot WHERE deleted = 0 "
            + "AND product_id = #{productId} AND snapshot_date = #{snapshotDate}")
    long countByProductAndDate(@Param("productId") Long productId, @Param("snapshotDate") LocalDate snapshotDate);

    @Select("SELECT COALESCE(SUM(shares), 0) FROM holding_daily_snapshot WHERE deleted = 0 "
            + "AND product_id = #{productId} AND snapshot_date = #{snapshotDate}")
    java.math.BigDecimal sumSharesByProductAndDate(@Param("productId") Long productId,
                                                   @Param("snapshotDate") LocalDate snapshotDate);
}
