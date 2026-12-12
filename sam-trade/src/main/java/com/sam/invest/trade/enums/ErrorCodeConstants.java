package com.sam.invest.trade.enums;

import com.sam.invest.common.exception.ErrorCode;
import lombok.Getter;

/**
 * trade 模块错误码：1-005-000-000 起。
 */
@Getter
public enum ErrorCodeConstants implements ErrorCode {

    ORDER_NOT_EXISTS(1_005_000_000, "订单不存在"),
    ORDER_AMOUNT_INVALID(1_005_000_001, "交易金额不合法"),
    ORDER_STATUS_TRANSFER_INVALID(1_005_000_002, "当前订单状态不允许该操作"),
    ORDER_ALREADY_FINAL(1_005_000_003, "订单已到达终态"),
    RISK_MISMATCH(1_005_000_004, "客户风险承受能力与产品风险等级不匹配"),
    RISK_ASSESS_EXPIRED(1_005_000_005, "客户风险测评已过期，请重新完成测评后再申购"),
    ORDER_BELOW_MIN_PURCHASE(1_005_000_006, "低于产品最低申购金额要求"),
    ORDER_EXCEED_SINGLE_LIMIT(1_005_000_007, "超过产品单笔申购金额上限"),
    ORDER_EXCEED_DAILY_LIMIT(1_005_000_008, "超过单客户当日累计申购上限"),
    ORDER_EXCEED_HOLDING_LIMIT(1_005_000_009, "超过单客户最大持有金额上限"),
    HOLDING_AVAILABLE_INSUFFICIENT(1_005_000_010, "可用持仓份额不足（含在途冻结份额）"),
    ORDER_BELOW_MIN_REDEEM(1_005_000_011, "低于产品最低赎回份额要求"),
    ORDER_BELOW_MIN_REMAINING(1_005_000_012, "部分赎回后剩余可用份额不能低于最低保留份额，请调整金额或全额赎回"),
    SWITCH_SAME_PRODUCT(1_005_000_013, "转出产品与转入产品不能相同"),
    SWITCH_NOT_EXISTS(1_005_000_014, "基金转换订单不存在"),
    SWITCH_STATUS_INVALID(1_005_000_015, "当前基金转换订单状态不允许该操作"),
    AIP_PLAN_NOT_EXISTS(1_005_000_016, "定投计划不存在"),
    AIP_STATUS_INVALID(1_005_000_017, "当前定投计划状态不允许该操作"),
    COOLING_PERIOD_ACTIVE(1_005_000_018, "订单处于风险越级冷静期或待回访确认，暂不可确认份额"),
    PRODUCT_CLOSED_PERIOD(1_005_000_019, "产品处于封闭期，暂不允许常规申购、赎回或转换"),
    QUICK_REDEEM_NOT_SUPPORTED(1_005_000_020, "该产品不支持 T+0 快速赎回"),
    QUICK_REDEEM_LIMIT_EXCEEDED(1_005_000_021, "超过单客户单日 T+0 快速赎回限额"),
    RISK_BLACKLIST_HIT(1_005_000_022, "命中交易风控/反洗钱黑名单，禁止发起当前交易"),
    RISK_GLOBAL_SINGLE_LIMIT(1_005_000_023, "超过全局风控规则单笔申购金额上限"),
    RISK_GLOBAL_DAILY_LIMIT(1_005_000_024, "超过全局风控规则单客户当日累计申购上限"),
    RISK_RULE_NOT_EXISTS(1_005_000_025, "风控规则版本不存在"),
    RISK_RULE_STATUS_INVALID(1_005_000_026, "当前风控规则版本状态不允许该操作"),
    BLACKLIST_NOT_EXISTS(1_005_000_027, "黑名单记录不存在");

    private final int code;
    private final String msg;

    ErrorCodeConstants(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
