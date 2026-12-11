package com.sam.invest.system.service.approval;

import lombok.Builder;
import lombok.Data;

/**
 * 复核动作执行结果（用于落库快照与审计日志）。
 */
@Data
@Builder
public class ApprovalExecutionResult {

    private String beforeValueJson;
    private String afterValueJson;
    private String execResultSummary;
}
