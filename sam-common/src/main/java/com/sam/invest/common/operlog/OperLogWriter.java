package com.sam.invest.common.operlog;

/**
 * 操作审计日志落库抽象（由 sam-system 提供独立事务写入实现）。
 */
public interface OperLogWriter {

    void write(OperLogRecord record);
}
