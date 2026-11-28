package com.sam.invest.settlement.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * settlement 模块错误码：1-006-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    BILL_NOT_EXISTS(1_006_000_000, "清算单据不存在"),
    BILL_STATUS_TRANSFER_INVALID(1_006_000_001, "当前单据状态不允许该操作");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
