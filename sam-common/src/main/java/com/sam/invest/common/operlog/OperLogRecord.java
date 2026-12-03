package com.sam.invest.common.operlog;

import java.time.LocalDateTime;

/**
 * 操作审计日志传输载体（sam-common -> sam-system 解耦）。
 */
public record OperLogRecord(
        Long userId,
        String username,
        String module,
        String operation,
        String method,
        String params,
        Integer resultCode,
        String ip,
        Integer durationMs,
        LocalDateTime createTime
) {
}
