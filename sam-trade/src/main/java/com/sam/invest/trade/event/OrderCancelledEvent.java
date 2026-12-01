package com.sam.invest.trade.event;

/**
 * 订单撤单领域事件（事务内同步发布，供下游清算等模块作废关联未决单据）。
 */
public record OrderCancelledEvent(Long orderId, String orderNo, Integer bizType, String operator) {
}
