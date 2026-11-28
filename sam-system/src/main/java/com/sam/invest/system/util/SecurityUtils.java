package com.sam.invest.system.util;

import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.common.pojo.BaseDO;

/**
 * 登录上下文工具。
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    /** 当前登录用户 ID；定时任务等无会话场景抛出异常，调用方需自行判断 */
    public static Long getLoginUserId() {
        return StpUtil.getLoginIdAsLong();
    }

    /** 审计字段操作人：有会话取用户名，无会话（定时任务）取 system */
    public static String getUsernameOrSystem() {
        try {
            Object loginId = StpUtil.getLoginIdDefaultNull();
            return loginId != null ? loginId.toString() : BaseDO.SYSTEM_OPERATOR;
        } catch (Exception ex) {
            return BaseDO.SYSTEM_OPERATOR;
        }
    }
}
