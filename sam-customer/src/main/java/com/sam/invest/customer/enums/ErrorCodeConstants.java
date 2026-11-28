package com.sam.invest.customer.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * customer 模块错误码：1-003-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    CUSTOMER_NOT_EXISTS(1_003_000_000, "客户不存在"),
    CUSTOMER_CERT_DUPLICATE(1_003_000_001, "该证件号已登记过客户"),
    CUSTOMER_FROZEN(1_003_000_002, "客户已冻结，禁止该操作");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
