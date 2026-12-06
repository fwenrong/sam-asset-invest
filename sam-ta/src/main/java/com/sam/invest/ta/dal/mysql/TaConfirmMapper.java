package com.sam.invest.ta.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.ta.dal.dataobject.TaConfirmAggRow;
import com.sam.invest.ta.dal.dataobject.TaConfirmDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * TA 确认记录 Mapper。
 */
@Mapper
public interface TaConfirmMapper extends BaseMapper<TaConfirmDO> {

    /** 单日确认汇总（SQL 聚合替代全量加载，仅计有效确认 status=0） */
    @Select("SELECT COUNT(*) AS cnt, SUM(confirm_shares) AS shares, SUM(confirm_amount) AS amount, "
            + "SUM(fee) AS fee FROM ta_confirm WHERE deleted = 0 AND status = 0 AND confirm_date = #{date}")
    TaConfirmAggRow aggregateByDate(@Param("date") LocalDate date);

    default List<TaConfirmDO> selectByConfirmDate(LocalDate confirmDate) {
        return selectList(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(confirmDate != null, TaConfirmDO::getConfirmDate, confirmDate)
                .eq(TaConfirmDO::getStatus, 0)
                .orderByAsc(TaConfirmDO::getId));
    }

    default TaConfirmDO selectByOrderId(Long orderId) {
        return selectOne(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(TaConfirmDO::getOrderId, orderId)
                .last("LIMIT 1"));
    }

    default Long countByPrefix(String prefix) {
        return selectCount(new LambdaQueryWrapper<TaConfirmDO>().likeRight(TaConfirmDO::getConfirmNo, prefix));
    }

    default List<TaConfirmDO> selectByCustomerProduct(Long customerId, Long productId) {
        return selectList(new LambdaQueryWrapper<TaConfirmDO>()
                .eq(customerId != null, TaConfirmDO::getCustomerId, customerId)
                .eq(productId != null, TaConfirmDO::getProductId, productId)
                .orderByDesc(TaConfirmDO::getId));
    }
}
