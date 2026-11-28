package com.sam.invest.trade.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 订单状态流转日志（只追加，不修改）。
 */
@Data
@TableName("trade_order_log")
public class TradeOrderLogDO implements Serializable {

    private static final long serialVersionUID = 1L;

    private Long id;

    private Long orderId;
    private String orderNo;

    private String fromStatus;
    private String toStatus;

    /** 动作：见 {@link com.sam.invest.trade.enums.OrderActionEnum#getCode()} */
    private String action;

    private String operator;
    private String remark;

    private LocalDateTime createTime;
}
