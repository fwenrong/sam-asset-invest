package com.sam.invest.system.service.approval;

import java.util.function.Supplier;

/**
 * 双人复核执行上下文（线程绑定）：在 Checker 审批回调业务服务期间放行对应直连守卫。
 */
public final class ApprovalExecutionContext {

    private static final ThreadLocal<Long> ACTIVE_APPROVAL_ID = new ThreadLocal<>();

    private ApprovalExecutionContext() {
    }

    public static boolean isApprovedExecution() {
        return ACTIVE_APPROVAL_ID.get() != null;
    }

    public static Long getActiveApprovalId() {
        return ACTIVE_APPROVAL_ID.get();
    }

    public static <T> T runApproved(Long approvalRequestId, Supplier<T> action) {
        Long prev = ACTIVE_APPROVAL_ID.get();
        ACTIVE_APPROVAL_ID.set(approvalRequestId);
        try {
            return action.get();
        } finally {
            if (prev == null) {
                ACTIVE_APPROVAL_ID.remove();
            } else {
                ACTIVE_APPROVAL_ID.set(prev);
            }
        }
    }
}
