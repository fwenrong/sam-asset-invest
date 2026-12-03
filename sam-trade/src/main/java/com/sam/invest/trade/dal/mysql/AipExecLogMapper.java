package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.trade.dal.dataobject.AipExecLogDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AipExecLogMapper extends BaseMapper<AipExecLogDO> {

    default Page<AipExecLogDO> selectPageByPlanId(Long planId, int pageNo, int pageSize) {
        return selectPage(new Page<>(pageNo, pageSize), new LambdaQueryWrapper<AipExecLogDO>()
                .eq(planId != null, AipExecLogDO::getPlanId, planId)
                .orderByDesc(AipExecLogDO::getId));
    }
}
