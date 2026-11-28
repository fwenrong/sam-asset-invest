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
}
