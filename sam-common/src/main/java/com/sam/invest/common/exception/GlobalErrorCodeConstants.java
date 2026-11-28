package com.sam.invest.common.exception;

import lombok.Getter;

/**
 * 全局错误码：0 成功；4xx 客户端问题；5xx 服务端问题。模块业务错误码见 {@link ErrorCode} 注释分段。
 */
@Getter
public enum GlobalErrorCodeConstants implements ErrorCode {

    SUCCESS(0, "成功"),

    BAD_REQUEST(400, "请求参数不正确"),
    UNAUTHORIZED(401, "账号未登录或登录已过期"),
    FORBIDDEN(403, "没有该操作权限"),
    NOT_FOUND(404, "请求资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    CONFLICT(409, "请求冲突"),
    INTERNAL_SERVER_ERROR(500, "系统异常"),
    SERVICE_UNAVAILABLE(503, "服务暂不可用");

    private final int code;
    private final String msg;

    GlobalErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getMsg() {
        return msg;
    }
}
