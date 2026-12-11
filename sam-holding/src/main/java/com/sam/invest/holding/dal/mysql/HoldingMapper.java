package com.sam.invest.holding.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sam.invest.holding.controller.vo.HoldingPageReqVO;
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

    /** 多条件真分页查询（支持客户/产品模糊检索，及总份额、浮动盈亏分值、盈亏比例区间、机构/产品线数据权限过滤） */
    @Select({"<script>"
            + "SELECT h.* FROM holding h "
            + "LEFT JOIN customer c ON h.customer_id = c.id AND c.deleted = 0 "
            + "LEFT JOIN product p ON h.product_id = p.id AND p.deleted = 0 "
            + "WHERE h.deleted = 0 "
            + "AND (#{req.customerId} IS NULL OR h.customer_id = #{req.customerId}) "
            + "AND (#{req.productId} IS NULL OR h.product_id = #{req.productId}) "
            + "AND (#{req.scopeOrgCode} IS NULL OR COALESCE(p.org_code, c.org_code, 'HQ') = #{req.scopeOrgCode}) "
            + "<if test='req.scopeProductTypes != null and req.scopeProductTypes.size() &gt; 0'>"
            + "  AND p.type IN <foreach collection='req.scopeProductTypes' item='pt' open='(' separator=',' close=')'>#{pt}</foreach>"
            + "</if>"
            + "AND (#{req.customerKeyword} IS NULL "
            + "     OR c.name LIKE CONCAT('%', #{req.customerKeyword}, '%') "
            + "     OR c.customer_no LIKE CONCAT('%', #{req.customerKeyword}, '%')) "
            + "AND (#{req.productCode} IS NULL OR h.product_code LIKE CONCAT('%', #{req.productCode}, '%')) "
            + "AND (#{req.productName} IS NULL OR COALESCE(p.name, h.product_name) LIKE CONCAT('%', #{req.productName}, '%')) "
            + "AND (#{req.minShares} IS NULL OR h.shares &gt;= #{req.minShares}) "
            + "AND (#{req.maxShares} IS NULL OR h.shares &lt;= #{req.maxShares}) "
            + "AND (#{req.minProfit} IS NULL OR (ROUND(h.shares * COALESCE(p.nav, 0) * 100, 0) - h.cost_amount) &gt;= #{req.minProfit}) "
            + "AND (#{req.maxProfit} IS NULL OR (ROUND(h.shares * COALESCE(p.nav, 0) * 100, 0) - h.cost_amount) &lt;= #{req.maxProfit}) "
            + "AND (#{req.minProfitRate} IS NULL OR ("
            + "  CASE WHEN h.cost_amount &gt; 0 THEN ROUND((ROUND(h.shares * COALESCE(p.nav, 0) * 100, 0) - h.cost_amount) * 100.0 / h.cost_amount, 2) "
            + "  ELSE 0.00 END) &gt;= #{req.minProfitRate}) "
            + "AND (#{req.maxProfitRate} IS NULL OR ("
            + "  CASE WHEN h.cost_amount &gt; 0 THEN ROUND((ROUND(h.shares * COALESCE(p.nav, 0) * 100, 0) - h.cost_amount) * 100.0 / h.cost_amount, 2) "
            + "  ELSE 0.00 END) &lt;= #{req.maxProfitRate}) "
            + "ORDER BY h.customer_id ASC, h.product_code ASC"
            + "</script>"})
    IPage<HoldingDO> selectHoldingPage(IPage<HoldingDO> page, @Param("req") HoldingPageReqVO req);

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
