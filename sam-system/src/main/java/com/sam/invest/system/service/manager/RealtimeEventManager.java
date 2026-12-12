package com.sam.invest.system.service.manager;

import com.sam.invest.system.dal.dataobject.SysRealtimeEventDO;
import com.sam.invest.system.dal.mysql.SysRealtimeEventMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 实时事件原子落库 Manager（仅负责独立短事务写入，不含查询/SSE 广播）。
 */
@Component
@RequiredArgsConstructor
public class RealtimeEventManager {

    private final SysRealtimeEventMapper eventMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public SysRealtimeEventDO insertEventNewTx(SysRealtimeEventDO row) {
        eventMapper.insert(row);
        return row;
    }
}
