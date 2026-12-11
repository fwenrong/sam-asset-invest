package com.sam.invest.common.operlog;

import java.time.LocalDateTime;

/**
 * 操作审计日志落库抽象（由 sam-system 提供独立事务写入实现）。
 */
public interface OperLogWriter {

    void write(OperLogRecord record);

    default void writeSnapshot(Long userId,
                               String username,
                               String module,
                               String operation,
                               String method,
                               String params,
                               String beforeValue,
                               String afterValue,
                               Integer resultCode) {
        write(new OperLogRecord(userId, username, module, operation, method, params,
                beforeValue, afterValue, resultCode != null ? resultCode : 0, null, 0, LocalDateTime.now()));
    }
}
