package com.sam.invest.common.exception;

/**
 * 错误码接口。模块错误码按段划分，避免冲突：
 * <pre>
 * system   : 1-002-000-000
 * customer : 1-003-000-000
 * product  : 1-004-000-000
 * trade    : 1-005-000-000
 * settlement: 1-006-000-000
 * holding  : 1-007-000-000
 * ta       : 1-008-000-000
 * dividend : 1-009-000-000
 * </pre>
 */
public interface ErrorCode {

    int getCode();

    String getMsg();

    default ServiceException exception() {
        return new ServiceException(this);
    }

    default ServiceException exception(String message) {
        return new ServiceException(getCode(), message);
    }
}
