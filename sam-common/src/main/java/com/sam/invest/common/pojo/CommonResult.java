package com.sam.invest.common.pojo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.sam.invest.common.exception.ErrorCode;
import com.sam.invest.common.exception.GlobalErrorCodeConstants;
import com.sam.invest.common.exception.ServiceException;
import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应体。
 *
 * <p>约定：code = 0 表示成功；非 0 为错误码，msg 为面向调用方的提示。
 */
@Data
public class CommonResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private Integer code;
    private T data;
    private String msg;

    public static <T> CommonResult<T> success(T data) {
        CommonResult<T> result = new CommonResult<>();
        result.code = GlobalErrorCodeConstants.SUCCESS.getCode();
        result.data = data;
        return result;
    }

    public static <T> CommonResult<T> success() {
        return success(null);
    }

    public static <T> CommonResult<T> error(Integer code, String msg) {
        CommonResult<T> result = new CommonResult<>();
        result.code = code;
        result.msg = msg;
        return result;
    }

    public static <T> CommonResult<T> error(ErrorCode errorCode) {
        return error(errorCode.getCode(), errorCode.getMsg());
    }

    public static <T> CommonResult<T> error(ServiceException ex) {
        return error(ex.getCode(), ex.getMessage());
    }

    @JsonIgnore
    public boolean isSuccess() {
        return code != null && code == GlobalErrorCodeConstants.SUCCESS.getCode();
    }
}
