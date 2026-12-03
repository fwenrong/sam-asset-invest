package com.sam.invest.common.operlog;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作审计日志注解：自动记录操作人、模块、动作、脱敏参数、结果码、IP 与耗时到 sys_oper_log。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OperLog {

    /** 业务模块，例如：认证、系统用户、交易管理、资金清算 */
    String module();

    /** 具体操作名称，例如：登录、新建交易、重置密码 */
    String operation();

    /** 是否记录请求参数（自动对密码/密钥/Token 脱敏） */
    boolean recordParams() default true;
}
