package com.sam.invest.trade.enums;

import lombok.Getter;

/**
 * 订单动作：谁可以触发哪次状态转移（模块间通过 service 调用，动作集中在此定义）。
 */
@Getter
public enum OrderActionEnum {

    /** 提交订单（下单） */
    SUBMIT("submit", "下单"),

    /** 缴款到账确认（清算模块 M3 调用，申购 SUBMIT → PAID） */
    PAY_CONFIRM("pay_confirm", "缴款到账"),

    /** 份额确认（TA 模块 M4 调用，申购 PAID → CONFIRMED / 赎回 SUBMIT → CONFIRMED） */
    SHARE_CONFIRM("share_confirm", "份额确认"),

    /** 份额登记（TA 模块 M4 调用，申购 CONFIRMED → REGISTERED） */
    REGISTER("register", "份额登记"),

    /** 返款到账（清算模块 M3 调用，赎回 CONFIRMED → COMPLETED） */
    PAYOUT_DONE("payout_done", "返款完成"),

    /** 跨日/返款退票回退（清算模块 M3 调用，赎回 COMPLETED → CONFIRMED） */
    PAYOUT_BOUNCE("payout_bounce", "返款退票回退"),

    /** T+0 快赎到账（货币基金 SUBMIT → COMPLETED） */
    QUICK_REDEEM("quick_redeem", "T+0快赎到账"),

    /** 越级冷静期回访确认 */
    CALLBACK_CONFIRM("callback_confirm", "回访确认"),

    /** 巨额赎回处理 */
    HUGE_REDEEM("huge_redeem", "巨额赎回处置"),

    /** 错账红冲调账（TA 确认记录冲正） */
    REVERSE("reverse", "冲正调账"),

    /** 募集失败自动退款（PAID/SUBMIT → CANCELLED） */
    RAISE_FAIL_REFUND("raise_fail_refund", "募集失败退款"),

    /** 撤单（交易岗，非终态 → CANCELLED） */
    CANCEL("cancel", "撤单");

    private final String code;
    private final String label;

    OrderActionEnum(String code, String label) {
        this.code = code;
        this.label = label;
    }
}
