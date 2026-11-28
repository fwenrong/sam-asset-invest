package com.sam.invest.trade.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * trade 模块错误码：1-005-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    ORDER_NOT_EXISTS(1_005_000_000, "订单不存在"),
    ORDER_AMOUNT_INVALID(1_005_000_001, "交易金额不合法"),
    ORDER_STATUS_TRANSFER_INVALID(1_005_000_002, "当前订单状态不允许该操作"),
    ORDER_ALREADY_FINAL(1_005_000_003, "订单已到达终态");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
