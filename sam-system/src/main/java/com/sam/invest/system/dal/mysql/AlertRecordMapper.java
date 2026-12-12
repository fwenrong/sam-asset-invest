package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.AlertRecordDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

@Mapper
public interface AlertRecordMapper extends BaseMapper<AlertRecordDO> {

    default AlertRecordDO selectActiveOrCooldown(String ruleCode, String bizKey, LocalDateTime cooldownCutoff) {
        return selectOne(new LambdaQueryWrapper<AlertRecordDO>()
                .eq(AlertRecordDO::getRuleCode, ruleCode)
                .eq(AlertRecordDO::getBizKey, bizKey)
                .and(w -> w.in(AlertRecordDO::getStatus, "OPEN", "ACKED")
                        .or().ge(AlertRecordDO::getCreateTime, cooldownCutoff))
                .orderByDesc(AlertRecordDO::getId)
                .last("LIMIT 1"));
    }
}
