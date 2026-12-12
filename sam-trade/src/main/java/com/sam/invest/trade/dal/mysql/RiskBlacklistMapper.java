package com.sam.invest.trade.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.trade.dal.dataobject.RiskBlacklistDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface RiskBlacklistMapper extends BaseMapper<RiskBlacklistDO> {

    default List<RiskBlacklistDO> selectActiveMatches(List<String> targetValues) {
        if (targetValues == null || targetValues.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        return selectList(new LambdaQueryWrapper<RiskBlacklistDO>()
                .eq(RiskBlacklistDO::getStatus, 1)
                .in(RiskBlacklistDO::getTargetValue, targetValues)
                .and(w -> w.isNull(RiskBlacklistDO::getExpireTime)
                        .or().gt(RiskBlacklistDO::getExpireTime, now))
                .orderByDesc(RiskBlacklistDO::getId));
    }
}
