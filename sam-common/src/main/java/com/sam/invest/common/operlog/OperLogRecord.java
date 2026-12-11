package com.sam.invest.common.operlog;

import java.time.LocalDateTime;

/**
 * 操作审计日志记录（不可变载荷，支持变更前后快照）。
 */
public record OperLogRecord(
        Long userId,
        String username,
        String module,
        String operation,
        String method,
        String params,
        String beforeValue,
        String afterValue,
        Integer resultCode,
        String ip,
        Integer durationMs,
        LocalDateTime createTime
) {
    public OperLogRecord(
            Long userId,
            String username,
            String module,
            String operation,
            String method,
            String params,
            Integer resultCode,
            String ip,
            Integer durationMs,
            LocalDateTime createTime) {
        this(userId, username, module, operation, method, params, null, null, resultCode, ip, durationMs, createTime);
    }
}
