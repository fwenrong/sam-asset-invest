package com.sam.invest.common.exception;

import cn.dev33.satoken.exception.DisableServiceException;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.NotRoleException;
import com.sam.invest.common.pojo.CommonResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static com.sam.invest.common.exception.GlobalErrorCodeConstants.BAD_REQUEST;
import static com.sam.invest.common.exception.GlobalErrorCodeConstants.FORBIDDEN;
import static com.sam.invest.common.exception.GlobalErrorCodeConstants.INTERNAL_SERVER_ERROR;
import static com.sam.invest.common.exception.GlobalErrorCodeConstants.NOT_FOUND;
import static com.sam.invest.common.exception.GlobalErrorCodeConstants.UNAUTHORIZED;

/**
 * 全局异常处理：所有异常统一转换为 {@link CommonResult}。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：可预期，warn 级别即可 */
    @ExceptionHandler(ServiceException.class)
    public CommonResult<Void> serviceExceptionHandler(ServiceException ex) {
        log.warn("[serviceException] code={}, msg={}", ex.getCode(), ex.getMessage());
        return CommonResult.error(ex.getCode(), ex.getMessage());
    }

    /** 参数校验失败（@Valid） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public CommonResult<Void> methodArgumentNotValidExceptionHandler(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String msg = fieldError != null ? fieldError.getDefaultMessage() : BAD_REQUEST.getMsg();
        log.warn("[invalidParam] {}", msg);
        return CommonResult.error(BAD_REQUEST.getCode(), msg);
    }

    /** Sa-Token：未登录 */
    @ExceptionHandler(NotLoginException.class)
    public CommonResult<Void> notLoginExceptionHandler(NotLoginException ex) {
        log.warn("[notLogin] type={}", ex.getType());
        return CommonResult.error(UNAUTHORIZED.getCode(), UNAUTHORIZED.getMsg());
    }

    /** Sa-Token：缺权限/缺角色/被禁用 */
    @ExceptionHandler({NotPermissionException.class, NotRoleException.class, DisableServiceException.class})
    public CommonResult<Void> permissionExceptionHandler(Exception ex) {
        log.warn("[noPermission] {}", ex.getMessage());
        return CommonResult.error(FORBIDDEN.getCode(), FORBIDDEN.getMsg());
    }

    /** 静态资源/路径不存在 */
    @ExceptionHandler(NoResourceFoundException.class)
    public CommonResult<Void> noResourceFoundExceptionHandler(NoResourceFoundException ex) {
        return CommonResult.error(NOT_FOUND.getCode(), NOT_FOUND.getMsg());
    }

    /** 兜底：未知异常，error 级别并带堆栈 */
    @ExceptionHandler(Exception.class)
    public CommonResult<Void> defaultExceptionHandler(Exception ex) {
        log.error("[unexpected] {}", ex.getMessage(), ex);
        return CommonResult.error(INTERNAL_SERVER_ERROR.getCode(), INTERNAL_SERVER_ERROR.getMsg());
    }
}
