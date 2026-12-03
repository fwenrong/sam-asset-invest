package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.FundSwitchOrderDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface FundSwitchOrderMapper extends BaseMapper<FundSwitchOrderDO> {

    default FundSwitchOrderDO selectByClientReqId(String clientReqId) {
        return selectOne(new LambdaQueryWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getClientReqId, clientReqId));
    }

    default List<FundSwitchOrderDO> selectByStatusAfterId(String status, Long afterId, int limit) {
        return selectList(new LambdaQueryWrapper<FundSwitchOrderDO>()
                .eq(FundSwitchOrderDO::getStatus, status)
                .gt(afterId != null && afterId > 0, FundSwitchOrderDO::getId, afterId)
                .orderByAsc(FundSwitchOrderDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /** 统计单客户×目标产品当日非撤单基金转换转入总额（分） */
    @Select("SELECT COALESCE(SUM(out_amount), 0) FROM fund_switch_order "
            + "WHERE deleted = 0 AND customer_id = #{customerId} AND to_product_id = #{toProductId} "
            + "AND apply_date = #{applyDate} AND status <> 'CANCELLED'")
    Long sumDailySwitchInAmount(@Param("customerId") Long customerId,
                                @Param("toProductId") Long toProductId,
                                @Param("applyDate") LocalDate applyDate);

    /** 统计单客户×目标产品在途待确认（SUBMIT）基金转换转入总额（分） */
    @Select("SELECT COALESCE(SUM(out_amount), 0) FROM fund_switch_order "
            + "WHERE deleted = 0 AND customer_id = #{customerId} AND to_product_id = #{toProductId} "
            + "AND status = 'SUBMIT'")
    Long sumPendingSwitchInAmount(@Param("customerId") Long customerId,
                                  @Param("toProductId") Long toProductId);
}
