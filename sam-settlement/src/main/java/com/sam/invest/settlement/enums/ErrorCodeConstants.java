package com.sam.invest.settlement.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * settlement 模块错误码：1-006-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    BILL_NOT_EXISTS(1_006_000_000, "清算单据不存在"),
    BILL_STATUS_TRANSFER_INVALID(1_006_000_001, "当前单据状态不允许该操作"),
    FLOW_NOT_EXISTS(1_006_001_000, "银行流水不存在"),
    FLOW_TXN_DUPLICATE(1_006_001_001, "银行流水号已存在"),
    FLOW_STATUS_INVALID(1_006_001_002, "流水当前状态不允许匹配"),
    FLOW_BILL_MISMATCH(1_006_001_003, "流水金额与单据金额不一致，不可匹配");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
