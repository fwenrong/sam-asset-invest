package com.sam.invest.ta.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * ta 模块错误码：1-008-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    ORDER_NOT_CONFIRMABLE(1_008_000_000, "订单当前状态不可确认"),
    PRODUCT_NAV_MISSING(1_008_000_001, "产品缺少可用确认净值"),
    HOLDING_INSUFFICIENT(1_008_000_002, "持仓份额不足，超额赎回");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
