package com.sam.invest.settlement.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.settlement.dal.dataobject.BillAggRow;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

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

    /** 查找尚未生成缴款单的待缴款申购订单 ID（避免前 N 单已有缴款单时阻塞后续补单） */
    @Select("SELECT o.id FROM trade_order o "
            + "WHERE o.deleted = 0 AND o.biz_type = 0 AND o.status = 'SUBMIT' "
            + "AND NOT EXISTS (SELECT 1 FROM settlement_bill b "
            + "WHERE b.order_id = o.id AND b.biz_type = 0 AND b.deleted = 0) "
            + "ORDER BY o.id ASC LIMIT #{limit}")
    List<Long> selectOrderIdsMissingPurchaseBill(@org.apache.ibatis.annotations.Param("limit") int limit);
}
