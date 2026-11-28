package com.sam.invest.system.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * system 模块错误码：1-002-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    USER_NOT_EXISTS(1_002_000_000, "用户不存在"),
    USER_DISABLED(1_002_000_001, "用户已被停用"),
    USER_PASSWORD_ERROR(1_002_000_002, "账号或密码不正确"),
    USER_USERNAME_DUPLICATE(1_002_000_003, "用户名已存在"),
    MENU_NOT_EXISTS(1_002_001_000, "菜单不存在"),
    MENU_NAME_DUPLICATE(1_002_001_001, "同级菜单名称已存在"),
    MENU_PARENT_INVALID(1_002_001_002, "父菜单不合法");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
