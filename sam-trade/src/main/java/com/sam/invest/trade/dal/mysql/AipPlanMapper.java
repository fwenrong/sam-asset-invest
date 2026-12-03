package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.AipPlanDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface AipPlanMapper extends BaseMapper<AipPlanDO> {

    default List<AipPlanDO> selectDueActiveAfterId(LocalDate today, Long afterId, int limit) {
        return selectList(new LambdaQueryWrapper<AipPlanDO>()
                .eq(AipPlanDO::getStatus, "ACTIVE")
                .le(AipPlanDO::getNextExecDate, today)
                .gt(afterId != null && afterId > 0, AipPlanDO::getId, afterId)
                .orderByAsc(AipPlanDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }
}
