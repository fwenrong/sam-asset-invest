package com.sam.invest.ta.dal.dataobject;

import lombok.Data;

import java.math.BigDecimal;

/**
 * TA 确认单日汇总聚合行（金额单位：分）。
 */
@Data
public class TaConfirmAggRow {

    private Long cnt;

    /** 确认份额合计 */
    private BigDecimal shares;

    /** 确认金额合计（分） */
    private Long amount;

    /** 费用合计（分） */
    private Long fee;
}
