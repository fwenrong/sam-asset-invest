package com.sam.invest.dividend.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * dividend 模块错误码：1-009-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    PLAN_NOT_EXISTS(1_009_000_000, "分红方案不存在"),
    PLAN_STATUS_INVALID(1_009_000_001, "方案当前状态不允许该操作"),
    PLAN_NO_HOLDING(1_009_000_002, "该产品无有效持仓，无法生成分红明细");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
