package com.sam.invest.system.service;

import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.system.dal.dataobject.SysRealtimeEventDO;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

public interface RealtimeEventService {

    /** 持久化并向匹配 SSE 订阅端推送实时事件（供事务提交后监听器及内部直接调用） */
    SysRealtimeEventDO publishAndSave(RealtimeEventCmd cmd);

    /** 建立 SSE 长连接并按游标补拉断线期间事件 */
    SseEmitter subscribe(Long afterId, List<String> topics);

    /** 按游标 id > afterId 增量补拉事件（断线重连/降级轮询共用） */
    Map<String, Object> pullAfter(Long afterId, List<String> topics, int limit);

    /** 获取最新实时事件（供监控台首屏初始化） */
    Map<String, Object> listRecent(List<String> topics, int limit);
}
