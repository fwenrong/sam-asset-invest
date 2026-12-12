package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.AlertRuleDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface AlertRuleMapper extends BaseMapper<AlertRuleDO> {

    default AlertRuleDO selectByRuleCode(String ruleCode) {
        return selectOne(new LambdaQueryWrapper<AlertRuleDO>()
                .eq(AlertRuleDO::getRuleCode, ruleCode)
                .last("LIMIT 1"));
    }

    default List<AlertRuleDO> selectAllEnabled() {
        return selectList(new LambdaQueryWrapper<AlertRuleDO>()
                .eq(AlertRuleDO::getEnabled, 1)
                .orderByAsc(AlertRuleDO::getId));
    }
}
