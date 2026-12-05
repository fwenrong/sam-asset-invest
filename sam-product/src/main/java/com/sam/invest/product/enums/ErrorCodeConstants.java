package com.sam.invest.product.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * product 模块错误码：1-004-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    PRODUCT_NOT_EXISTS(1_004_000_000, "产品不存在"),
    PRODUCT_CODE_DUPLICATE(1_004_000_001, "产品代码已存在"),
    PRODUCT_PURCHASE_SUSPENDED(1_004_000_002, "该产品已暂停申购"),
    PRODUCT_NAV_DATE_EXISTS(1_004_000_003, "该净值日的净值已存在"),
    PRODUCT_NAV_DATE_INVALID(1_004_000_004, "净值日期不能晚于今天"),
    PRODUCT_NAV_NOT_TRADING_DAY(1_004_000_005, "净值日期非 A 股交易日，请选择开市日录入"),
    QUICK_REDEEM_POOL_INSUFFICIENT(1_004_000_006, "货币基金 T+0 快赎垫资池可用额度不足");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
