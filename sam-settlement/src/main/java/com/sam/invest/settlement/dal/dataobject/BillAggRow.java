package com.sam.invest.settlement.dal.dataobject;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 清算汇总聚合行：业务类型 × 状态的笔数与金额合计。
 */
@Data
public class BillAggRow {

    private Integer bizType;

    private String status;

    private Long cnt;

    private BigDecimal total;
}
