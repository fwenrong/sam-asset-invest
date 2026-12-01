package com.sam.invest.dividend.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.dividend.dal.dataobject.DividendDetailDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 分红明细 Mapper。
 */
@Mapper
public interface DividendDetailMapper extends BaseMapper<DividendDetailDO> {

    default List<DividendDetailDO> selectByPlanId(Long planId) {
        return selectList(new LambdaQueryWrapper<DividendDetailDO>()
                .eq(DividendDetailDO::getPlanId, planId)
                .orderByDesc(DividendDetailDO::getDividendAmount));
    }

    /** 游标分块查询待发放分红明细（避免百万持有人产品分红发放时全量加载 OOM） */
    default List<DividendDetailDO> selectPendingByPlanAfterId(Long planId, Long afterId, int limit) {
        return selectList(new LambdaQueryWrapper<DividendDetailDO>()
                .eq(DividendDetailDO::getPlanId, planId)
                .eq(DividendDetailDO::getStatus, "PENDING")
                .gt(afterId != null && afterId > 0, DividendDetailDO::getId, afterId)
                .orderByAsc(DividendDetailDO::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }
}
