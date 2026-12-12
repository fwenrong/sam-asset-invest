package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BillAggRow;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 清算单据 Mapper。
 */
@Mapper
public interface SettlementBillMapper extends BaseMapper<SettlementBillDO> {

    default SettlementBillDO selectByOrderId(Long orderId, Integer bizType) {
        return selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId)
                .eq(SettlementBillDO::getBizType, bizType)
                .last("LIMIT 1"));
    }

    default SettlementBillDO selectByDividendDetailId(Long dividendDetailId) {
        return selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getDividendDetailId, dividendDetailId)
                .last("LIMIT 1"));
    }

    default SettlementBillDO selectBySourceRef(Integer sourceType, String sourceRefNo) {
        return selectOne(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getSourceType, sourceType)
                .eq(SettlementBillDO::getSourceRefNo, sourceRefNo)
                .last("LIMIT 1"));
    }

    default List<SettlementBillDO> selectListByOrderId(Long orderId) {
        return selectList(new LambdaQueryWrapper<SettlementBillDO>()
                .eq(SettlementBillDO::getOrderId, orderId));
    }

    /** 业务类型 × 状态聚合（工作台/清算页 KPI 用，避免百万级单据全表加载） */
    @Select("SELECT biz_type AS bizType, status, COUNT(*) AS cnt, "
            + "COALESCE(SUM(amount), 0) AS total "
            + "FROM settlement_bill WHERE deleted = 0 "
            + "GROUP BY biz_type, status")
    List<BillAggRow> aggregateByBizStatus();

    @Select("""
            SELECT COUNT(*) FROM (
                SELECT b.id
                FROM settlement_bill b
                LEFT JOIN trade_order o ON o.id = b.order_id
                LEFT JOIN customer_fund_txn f ON f.bill_no = b.bill_no AND f.deleted = 0
                  AND f.biz_type = CASE
                    WHEN b.biz_type = 0 THEN 'PURCHASE_DEDUCT'
                    WHEN b.source_type = 1 THEN 'DIVIDEND_INFLOW'
                    WHEN b.source_type = 2 THEN 'RAISE_FAIL_REFUND'
                    WHEN b.source_type = 3 THEN 'LIQUIDATE_INFLOW'
                    ELSE 'REDEEM_INFLOW' END
                WHERE b.deleted = 0 AND b.confirm_time >= #{start} AND b.confirm_time < #{end}
                  AND ((b.biz_type = 0 AND b.status = 'ARRIVED' AND o.fund_account_id IS NOT NULL)
                    OR (b.biz_type = 1 AND b.status = 'COMPLETED'))
                GROUP BY b.id, b.amount, b.customer_id, b.biz_type, o.fund_account_id
                HAVING COUNT(f.id) <> 1 OR COALESCE(SUM(f.amount), 0) <> b.amount
                  OR MAX(f.customer_id) <> b.customer_id
                  OR (b.biz_type = 0 AND MAX(f.account_id) <> o.fund_account_id)
            ) differences
            """)
    long countFundLedgerDiffs(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** 查找尚未生成缴款单的待缴款申购订单 ID（避免前 N 单已有缴款单时阻塞后续补单） */
    @Select("SELECT o.id FROM trade_order o "
            + "WHERE o.deleted = 0 AND o.biz_type = 0 AND o.status = 'SUBMIT' "
            + "AND NOT EXISTS (SELECT 1 FROM settlement_bill b "
            + "WHERE b.order_id = o.id AND b.biz_type = 0 AND b.deleted = 0) "
            + "ORDER BY o.id ASC LIMIT #{limit}")
    List<Long> selectOrderIdsMissingPurchaseBill(@org.apache.ibatis.annotations.Param("limit") int limit);
}
