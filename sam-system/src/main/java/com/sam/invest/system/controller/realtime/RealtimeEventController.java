package com.sam.invest.system.controller.realtime;

import com.sam.invest.common.pojo.CommonResult;
import com.sam.invest.system.service.RealtimeEventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Tag(name = "实时事件推送与游标补拉")
@RestController
@RequestMapping("/realtime")
@RequiredArgsConstructor
public class RealtimeEventController {

    private final RealtimeEventService realtimeEventService;

    @Operation(summary = "建立 SSE 实时事件流（支持 Last-Event-ID / afterId 断点补拉）")
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
            @RequestParam(value = "afterId", required = false) Long afterId,
            @RequestParam(value = "topics", required = false) String topics) {
        Long cursor = afterId;
        if (cursor == null && StringUtils.hasText(lastEventIdHeader)) {
            try {
                cursor = Long.parseLong(lastEventIdHeader.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return realtimeEventService.subscribe(cursor, parseTopics(topics));
    }

    @Operation(summary = "按游标增量补拉实时事件")
    @GetMapping("/pull")
    public CommonResult<Map<String, Object>> pull(
            @RequestParam(value = "afterId", required = false, defaultValue = "0") Long afterId,
            @RequestParam(value = "topics", required = false) String topics,
            @RequestParam(value = "limit", required = false, defaultValue = "50") int limit) {
        return CommonResult.success(realtimeEventService.pullAfter(afterId, parseTopics(topics), limit));
    }

    @Operation(summary = "获取最近实时事件列表与当前游标")
    @GetMapping("/recent")
    public CommonResult<Map<String, Object>> recent(
            @RequestParam(value = "topics", required = false) String topics,
            @RequestParam(value = "limit", required = false, defaultValue = "30") int limit) {
        return CommonResult.success(realtimeEventService.listRecent(parseTopics(topics), limit));
    }

    private static List<String> parseTopics(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(String::toUpperCase)
                .toList();
    }
}
