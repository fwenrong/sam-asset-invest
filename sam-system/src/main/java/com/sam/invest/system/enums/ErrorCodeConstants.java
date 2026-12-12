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
    CAPTCHA_INVALID(1_002_000_004, "图形验证码错误或已过期"),
    CAPTCHA_REQUIRED(1_002_000_005, "请输入图形验证码"),
    USER_LOCKED(1_002_000_006, "账号因连续登录失败已锁定，请稍后再试"),
    PASSWORD_COMPLEXITY_INVALID(1_002_000_007, "密码复杂度不满足安全策略要求"),
    OLD_PASSWORD_ERROR(1_002_000_008, "原密码不正确"),
    PASSWORD_SAME_AS_OLD(1_002_000_009, "新密码不能与原密码相同"),
    MFA_CODE_INVALID(1_002_000_010, "动态口令错误或已过期"),
    MFA_TICKET_INVALID(1_002_000_011, "二次验证票据已失效，请重新登录"),
    MENU_NOT_EXISTS(1_002_001_000, "菜单不存在"),
    MENU_NAME_DUPLICATE(1_002_001_001, "同级菜单名称已存在"),
    MENU_PARENT_INVALID(1_002_001_002, "父菜单不合法"),
    MENU_HAS_CHILDREN(1_002_001_003, "存在子菜单，请先删除子级"),
    ROLE_NOT_EXISTS(1_002_002_000, "角色不存在"),
    ROLE_CODE_DUPLICATE(1_002_002_001, "角色编码已存在"),
    ROLE_SUPER_ADMIN_PROTECTED(1_002_002_002, "内置超级管理员角色不允许修改或删除"),
    ROLE_HAS_USERS(1_002_002_003, "角色已分配给用户，请先解除绑定后再删除"),
    DICT_TYPE_NOT_EXISTS(1_002_003_000, "字典类型不存在"),
    DICT_TYPE_CODE_DUPLICATE(1_002_003_001, "字典编码已存在"),
    DICT_TYPE_HAS_DATA(1_002_003_002, "字典类型下存在字典项，请先清空后再删除"),
    DICT_DATA_NOT_EXISTS(1_002_003_003, "字典项不存在"),
    DICT_DATA_VALUE_DUPLICATE(1_002_003_004, "同一字典下存储值已存在"),
    CALENDAR_YEAR_INVALID(1_002_004_000, "年份范围不合法（支持 2000~2100）"),
    CALENDAR_DATE_NOT_EXISTS(1_002_004_001, "交易日历日期不存在，请先初始化该年份"),

    // === 双人复核与数据权限 1-002-005 ===
    APPROVAL_POLICY_NOT_EXISTS(1_002_005_000, "复核策略配置不存在"),
    APPROVAL_REQUEST_NOT_EXISTS(1_002_005_001, "复核工单不存在"),
    APPROVAL_REQUEST_STATUS_INVALID(1_002_005_002, "当前复核工单状态不允许该操作"),
    APPROVAL_SELF_REVIEW_FORBIDDEN(1_002_005_003, "双人复核禁止自审（经办人与复核人必须为不同操作员）"),
    APPROVAL_PENDING_DUPLICATE(1_002_005_004, "同一业务对象已存在待复核工单"),
    APPROVAL_REQUIRED_DIRECT_BLOCKED(1_002_005_005, "当前高风险操作已启用强制双人复核，请先提交复核工单并在复核中心审批后生效"),
    APPROVAL_HANDLER_NOT_FOUND(1_002_005_006, "未注册对应动作的复核执行器"),
    APPROVAL_REASON_REQUIRED(1_002_005_007, "请填写操作或更正原因说明"),
    DATA_SCOPE_FORBIDDEN(1_002_005_008, "数据权限不足：无权访问或操作该机构/产品线/归属业务数据"),
    ROLE_DATA_SCOPE_INVALID(1_002_005_009, "角色数据权限范围仅支持 ALL / ORG / SELF"),

    // === 实时事件与告警中心 1-002-006 ===
    ALERT_RULE_NOT_EXISTS(1_002_006_000, "告警规则不存在"),
    ALERT_RECORD_NOT_EXISTS(1_002_006_001, "告警记录不存在"),
    ALERT_STATUS_INVALID(1_002_006_002, "当前告警状态不允许该操作");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
