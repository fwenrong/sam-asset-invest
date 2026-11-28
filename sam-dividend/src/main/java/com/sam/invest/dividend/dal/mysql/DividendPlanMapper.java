package com.sam.invest.dividend.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.dividend.dal.dataobject.DividendPlanDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 分红方案 Mapper。
 */
@Mapper
public interface DividendPlanMapper extends BaseMapper<DividendPlanDO> {

    default Long countByPrefix(String prefix) {
        return selectCount(new LambdaQueryWrapper<DividendPlanDO>().likeRight(DividendPlanDO::getPlanNo, prefix));
    }
}
