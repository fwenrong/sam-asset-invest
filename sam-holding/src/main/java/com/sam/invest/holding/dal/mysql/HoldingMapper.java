package com.sam.invest.holding.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.holding.dal.dataobject.HoldingDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 持仓 Mapper。
 */
@Mapper
public interface HoldingMapper extends BaseMapper<HoldingDO> {

    default HoldingDO selectByCustomerAndProduct(Long customerId, Long productId) {
        return selectOne(new LambdaQueryWrapper<HoldingDO>()
                .eq(HoldingDO::getCustomerId, customerId)
                .eq(HoldingDO::getProductId, productId)
                .last("LIMIT 1"));
    }

    /**
     * 行锁读取（SELECT ... FOR UPDATE）：确认事务内串行化同一持仓的并发变更，
     * 使「余额校验 → 台账 afterShares 计算 → 扣减/加持仓」成为原子操作。
     * 必须在调用方事务内使用。
     */
    @Select("SELECT * FROM holding WHERE customer_id = #{customerId} AND product_id = #{productId} FOR UPDATE")
    HoldingDO lockByCustomerProduct(@Param("customerId") Long customerId, @Param("productId") Long productId);

    /** 汇总产品有效持仓总份额（用于巨额赎回阈值核算） */
    @Select("SELECT COALESCE(SUM(shares), 0) FROM holding WHERE product_id = #{productId} AND deleted = 0 AND shares > 0")
    BigDecimal sumTotalSharesByProduct(@Param("productId") Long productId);

    /** 游标分页查询产品有效持仓（shares > 0），避免分红生成明细时全表加载 OOM */
    default List<HoldingDO> selectPositiveByProductAfterId(Long productId, Long afterId, int limit) {
        return selectList(new LambdaQueryWrapper<HoldingDO>()
                .eq(HoldingDO::getProductId, productId)
                .gt(HoldingDO::getShares, BigDecimal.ZERO)
                .gt(afterId != null && afterId > 0, HoldingDO::getId, afterId)
                .orderByAsc(HoldingDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /**
     * SQL 侧直接比对台账聚合与持仓表，仅返回存在差异的记录（千万级下零差异时返回 0 行，避免全表加载 OOM）。
     */
    @Select("SELECT h.customer_id AS customerId, h.product_id AS productId, "
            + "COALESCE(l.total_shares, 0) AS ledgerShares, h.shares AS holdingShares "
            + "FROM holding h "
            + "LEFT JOIN ("
            + "  SELECT customer_id, product_id, SUM(change_shares) AS total_shares "
            + "  FROM share_ledger_entry WHERE deleted = 0 "
            + "  GROUP BY customer_id, product_id"
            + ") l ON h.customer_id = l.customer_id AND h.product_id = l.product_id "
            + "WHERE h.deleted = 0 AND h.shares <> COALESCE(l.total_shares, 0) "
            + "UNION ALL "
            + "SELECT l.customer_id AS customerId, l.product_id AS productId, "
            + "l.total_shares AS ledgerShares, 0 AS holdingShares "
            + "FROM ("
            + "  SELECT customer_id, product_id, SUM(change_shares) AS total_shares "
            + "  FROM share_ledger_entry WHERE deleted = 0 "
            + "  GROUP BY customer_id, product_id"
            + ") l "
            + "LEFT JOIN holding h ON h.customer_id = l.customer_id AND h.product_id = l.product_id AND h.deleted = 0 "
            + "WHERE h.id IS NULL AND l.total_shares <> 0")
    List<Map<String, Object>> findHoldingLedgerDiffs();
}
