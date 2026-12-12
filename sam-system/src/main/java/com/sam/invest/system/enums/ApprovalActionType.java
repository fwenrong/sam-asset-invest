package com.sam.invest.system.enums;

/**
 * 双人复核（Maker-Checker）支持的高风险动作类型。
 */
public final class ApprovalActionType {

    private ApprovalActionType() {
    }

    /** 高风险/大额赎回出款放行 */
    public static final String PAYOUT_RELEASE = "PAYOUT_RELEASE";
    /** 银行未达账/错账人工处理 */
    public static final String MANUAL_ARRIVAL_RESOLVE = "MANUAL_ARRIVAL_RESOLVE";
    /** 正式净值更正与关联订单差额重算 */
    public static final String NAV_CORRECTION = "NAV_CORRECTION";
    /** TA 错账冲正与手工调账 */
    public static final String TA_REVERSAL_ADJUST = "TA_REVERSAL_ADJUST";
    /** 客户/产品银行账户变更 */
    public static final String BANK_ACCOUNT_CHANGE = "BANK_ACCOUNT_CHANGE";
    /** 大额现金分红派息发放 */
    public static final String DIVIDEND_LARGE_PAY = "DIVIDEND_LARGE_PAY";
    /** 产品清盘结算与资金返还 */
    public static final String PRODUCT_LIQUIDATE = "PRODUCT_LIQUIDATE";
}
