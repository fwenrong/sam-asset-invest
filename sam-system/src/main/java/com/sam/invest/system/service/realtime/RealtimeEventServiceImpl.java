package com.sam.invest.system.service.realtime;

import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.system.dal.dataobject.SysRealtimeEventDO;
import com.sam.invest.system.dal.mysql.SysRealtimeEventMapper;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.RealtimeEventService;
import com.sam.invest.system.service.manager.RealtimeEventManager;
import com.sam.invest.system.service.scope.DataScopeInfo;
import com.sam.invest.system.service.scope.DataScopeServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 基于持久化游标表 + SseEmitter 的实时事件推送服务。
 * 支持事务提交后广播、断线重连 Last-Event-ID / afterId 自动补拉、以及按机构隔离订阅。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RealtimeEventServiceImpl implements RealtimeEventService {

    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L;

    private final SysRealtimeEventMapper eventMapper;
    private final SerialService serialService;
    private final DataScopeService dataScopeService;
    private final RealtimeEventManager realtimeEventManager;

    private final CopyOnWriteArrayList<Subscriber> subscribers = new CopyOnWriteArrayList<>();

    private record Subscriber(SseEmitter emitter, String orgFilter, Set<String> topics) {
        boolean matches(SysRealtimeEventDO ev) {
            if (orgFilter != null && !orgFilter.equalsIgnoreCase(ev.getOrgCode())) {
                return false;
            }
            return topics == null || topics.isEmpty() || topics.contains(ev.getTopic());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDomainRealtimeEvent(RealtimeEventCmd cmd) {
        if (cmd == null) {
            return;
        }
        try {
            publishAndSave(cmd);
        } catch (Exception ex) {
            log.warn("[realtime] persist/broadcast failed for topic={}, title={}: {}",
                    cmd.getTopic(), cmd.getTitle(), ex.getMessage());
        }
    }

    @Override
    public SysRealtimeEventDO publishAndSave(RealtimeEventCmd cmd) {
        String key = serialService.dateKey("EV");
        SysRealtimeEventDO row = new SysRealtimeEventDO();
        row.setEventNo(key + serialService.nextFormatted(key, 8));
        row.setTopic(StringUtils.hasText(cmd.getTopic()) ? cmd.getTopic().trim().toUpperCase() : "TRADE");
        row.setEventType(StringUtils.hasText(cmd.getEventType()) ? cmd.getEventType().trim() : "EVENT");
        row.setSeverity(StringUtils.hasText(cmd.getSeverity()) ? cmd.getSeverity().trim().toUpperCase() : "INFO");
        row.setBizNo(cmd.getBizNo());
        row.setOrgCode(DataScopeServiceImpl.normalizeOrg(cmd.getOrgCode()));
        row.setTitle(truncate(cmd.getTitle(), 200));
        row.setDetail(truncate(cmd.getDetail(), 600));
        row.setTargetPath(cmd.getTargetPath());
        row.setPayloadJson(cmd.getPayloadJson());
        row.setCreateTime(LocalDateTime.now());
        SysRealtimeEventDO saved = realtimeEventManager.insertEventNewTx(row);
        if (saved != null) {
            broadcast(saved);
        }
        return saved;
    }

    @Override
    public SseEmitter subscribe(Long afterId, List<String> topics) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String orgFilter = scope.isAllOrg() ? null : scope.getOrgCode();
        Set<String> topicSet = normalizeTopicSet(topics);

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        Subscriber sub = new Subscriber(emitter, orgFilter, topicSet);
        subscribers.add(sub);
        emitter.onCompletion(() -> subscribers.remove(sub));
        emitter.onTimeout(() -> subscribers.remove(sub));
        emitter.onError(ex -> subscribers.remove(sub));

        try {
            long cursor = eventMapper.selectMaxId();
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(cursor))
                    .name("connected")
                    .data(Map.of("cursorId", cursor, "connectedAt", LocalDateTime.now().toString()), MediaType.APPLICATION_JSON));
            if (afterId != null && afterId >= 0) {
                List<SysRealtimeEventDO> missed = eventMapper.selectAfterId(afterId, orgFilter, topics, 100);
                for (SysRealtimeEventDO ev : missed) {
                    emitter.send(SseEmitter.event()
                            .id(String.valueOf(ev.getId()))
                            .name(ev.getTopic())
                            .data(ev, MediaType.APPLICATION_JSON));
                }
            }
        } catch (Exception ex) {
            subscribers.remove(sub);
            emitter.completeWithError(ex);
        }
        return emitter;
    }

    @Override
    public Map<String, Object> pullAfter(Long afterId, List<String> topics, int limit) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String orgFilter = scope.isAllOrg() ? null : scope.getOrgCode();
        long startCursor = afterId != null && afterId >= 0 ? afterId : 0L;
        List<SysRealtimeEventDO> list = eventMapper.selectAfterId(startCursor, orgFilter, topics, limit);
        long maxCursor = list.isEmpty() ? Math.max(startCursor, eventMapper.selectMaxId())
                : list.getLast().getId();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("cursorId", maxCursor);
        res.put("events", list);
        return res;
    }

    @Override
    public Map<String, Object> listRecent(List<String> topics, int limit) {
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        String orgFilter = scope.isAllOrg() ? null : scope.getOrgCode();
        List<SysRealtimeEventDO> desc = new ArrayList<>(eventMapper.selectRecent(orgFilter, topics, limit));
        long maxCursor = desc.isEmpty() ? eventMapper.selectMaxId() : desc.getFirst().getId();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("cursorId", maxCursor);
        res.put("events", desc);
        return res;
    }

    @Scheduled(fixedDelay = 25000L)
    public void sendHeartbeats() {
        if (subscribers.isEmpty()) {
            return;
        }
        for (Subscriber sub : subscribers) {
            try {
                sub.emitter().send(SseEmitter.event().name("ping").data("keepalive"));
            } catch (Exception ex) {
                subscribers.remove(sub);
            }
        }
    }

    private void broadcast(SysRealtimeEventDO ev) {
        if (subscribers.isEmpty()) {
            return;
        }
        for (Subscriber sub : subscribers) {
            if (!sub.matches(ev)) {
                continue;
            }
            try {
                sub.emitter().send(SseEmitter.event()
                        .id(String.valueOf(ev.getId()))
                        .name(ev.getTopic())
                        .data(ev, MediaType.APPLICATION_JSON));
            } catch (Exception ex) {
                subscribers.remove(sub);
            }
        }
    }

    private static Set<String> normalizeTopicSet(List<String> topics) {
        if (topics == null || topics.isEmpty()) {
            return Collections.emptySet();
        }
        return topics.stream()
                .filter(StringUtils::hasText)
                .map(s -> s.trim().toUpperCase())
                .collect(java.util.stream.Collectors.toSet());
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
