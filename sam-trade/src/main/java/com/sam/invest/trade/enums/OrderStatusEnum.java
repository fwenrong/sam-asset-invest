package com.sam.invest.trade.enums;

import lombok.Getter;

import java.util.Set;

/**
 * 订单状态机（jPOS TransactionManager 范式：每次转移落日志，禁止跳跃）。
 *
 * <pre>
 * 申购：SUBMIT(待缴款) → PAID(已缴款) → CONFIRMED(已确认) → REGISTERED(已登记)
 * 赎回：SUBMIT(待确认) → CONFIRMED(已确认) → COMPLETED(已完成，返款到账)
 * 任意非终态可撤单：CANCELLED
 * </pre>
 */
@Getter
public enum OrderStatusEnum {

    SUBMIT("待缴款"),
    PAID("已缴款"),
    CONFIRMED("已确认"),
    REGISTERED("已登记"),
    COMPLETED("已完成"),
    CANCELLED("已撤单");

    private final String label;

    OrderStatusEnum(String label) {
        this.label = label;
    }

    /** 终态：不可再推进或撤单 */
    public static final Set<OrderStatusEnum> FINAL = Set.of(REGISTERED, COMPLETED, CANCELLED);

    public boolean isFinal() {
        return FINAL.contains(this);
    }
}
