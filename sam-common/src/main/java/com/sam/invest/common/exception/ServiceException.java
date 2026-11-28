package com.sam.invest.common.exception;

import lombok.Getter;

/**
 * 业务异常。service 层抛出，由 GlobalExceptionHandler 统一转换为 CommonResult。
 */
@Getter
public class ServiceException extends RuntimeException {

    private final Integer code;

    public ServiceException(ErrorCode errorCode) {
        super(errorCode.getMsg());
        this.code = errorCode.getCode();
    }

    public ServiceException(Integer code, String message) {
        super(message);
        this.code = code;
    }
}
