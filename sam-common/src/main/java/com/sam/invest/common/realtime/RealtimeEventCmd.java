package com.sam.invest.common.realtime;

import lombok.Builder;
import lombok.Value;

/**
 * 跨模块统一实时事件领域指令（经 Spring EventBus 异步/提交后落库并通过 SSE 实时推送）。
 */
@Value
@Builder
public class RealtimeEventCmd {

    public static final String TOPIC_TRADE = "TRADE";
    public static final String TOPIC_SETTLE = "SETTLE";
    public static final String TOPIC_TA = "TA";
    public static final String TOPIC_APPROVAL = "APPROVAL";
    public static final String TOPIC_RISK = "RISK";
    public static final String TOPIC_ALERT = "ALERT";

    public static final String SEV_INFO = "INFO";
    public static final String SEV_WARN = "WARN";
    public static final String SEV_CRITICAL = "CRITICAL";

    String topic;
    String eventType;
    @Builder.Default
    String severity = SEV_INFO;
    String bizNo;
    @Builder.Default
    String orgCode = "HQ";
    String title;
    String detail;
    String targetPath;
    String payloadJson;
}
