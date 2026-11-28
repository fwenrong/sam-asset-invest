package com.sam.invest.dashboard.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 工作台汇总。
 */
@Data
public class DashboardSummaryRespVO {

    /** 管理规模（Σ 产品规模，元） */
    private BigDecimal totalScale;
    /** 今日申购金额 */
    private BigDecimal todayPurchase;
    /** 今日赎回金额 */
    private BigDecimal todayRedeem;

    private int todoPayBills;
    private int todoRedeemBills;
    private int todoShareConfirm;
    private int todoRegister;
    private int todoDividend;

    private List<TodoItem> todos;

    @Data
    public static class TodoItem {
        private String title;
        private String desc;
        /** 前端跳转路径 */
        private String target;
    }
}
