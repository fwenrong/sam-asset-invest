package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.RiskRuleVersionDO;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface RiskRuleVersionMapper extends BaseMapper<RiskRuleVersionDO> {

    default RiskRuleVersionDO selectActive(String ruleCode) {
        return selectOne(new LambdaQueryWrapper<RiskRuleVersionDO>()
                .eq(RiskRuleVersionDO::getRuleCode, ruleCode)
                .eq(RiskRuleVersionDO::getStatus, "ACTIVE")
                .orderByDesc(RiskRuleVersionDO::getVersionNo)
                .last("LIMIT 1"));
    }

    default Integer selectMaxVersionNo(String ruleCode) {
        RiskRuleVersionDO latest = selectOne(new LambdaQueryWrapper<RiskRuleVersionDO>()
                .eq(RiskRuleVersionDO::getRuleCode, ruleCode)
                .orderByDesc(RiskRuleVersionDO::getVersionNo)
                .last("LIMIT 1"));
        return latest == null ? 0 : latest.getVersionNo();
    }

    default List<RiskRuleVersionDO> selectByRuleCode(String ruleCode) {
        return selectList(new LambdaQueryWrapper<RiskRuleVersionDO>()
                .eq(ruleCode != null && !ruleCode.isBlank(), RiskRuleVersionDO::getRuleCode, ruleCode)
                .orderByDesc(RiskRuleVersionDO::getVersionNo)
                .orderByDesc(RiskRuleVersionDO::getId));
    }
}
