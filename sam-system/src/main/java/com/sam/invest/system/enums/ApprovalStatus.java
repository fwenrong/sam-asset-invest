package com.sam.invest.system.enums;

/**
 * 复核工单流转状态（轻量级工作流状态机）。
 */
public final class ApprovalStatus {

    private ApprovalStatus() {
    }

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String CANCELLED = "CANCELLED";
    public static final String FAILED = "FAILED";
}
