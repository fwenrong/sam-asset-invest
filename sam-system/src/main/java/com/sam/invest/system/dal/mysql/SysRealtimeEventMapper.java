package com.sam.invest.system.dal.mysql;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sam.invest.system.dal.dataobject.SysRealtimeEventDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SysRealtimeEventMapper extends BaseMapper<SysRealtimeEventDO> {

    @Select("SELECT COALESCE(MAX(id), 0) FROM sys_realtime_event")
    long selectMaxId();

    default List<SysRealtimeEventDO> selectAfterId(long afterId, String orgCode, List<String> topics, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return selectList(new LambdaQueryWrapper<SysRealtimeEventDO>()
                .gt(SysRealtimeEventDO::getId, afterId)
                .eq(orgCode != null && !orgCode.isBlank(), SysRealtimeEventDO::getOrgCode, orgCode)
                .in(topics != null && !topics.isEmpty(), SysRealtimeEventDO::getTopic, topics)
                .orderByAsc(SysRealtimeEventDO::getId)
                .last("LIMIT " + safeLimit));
    }

    default List<SysRealtimeEventDO> selectRecent(String orgCode, List<String> topics, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return selectList(new LambdaQueryWrapper<SysRealtimeEventDO>()
                .eq(orgCode != null && !orgCode.isBlank(), SysRealtimeEventDO::getOrgCode, orgCode)
                .in(topics != null && !topics.isEmpty(), SysRealtimeEventDO::getTopic, topics)
                .orderByDesc(SysRealtimeEventDO::getId)
                .last("LIMIT " + safeLimit));
    }
}
