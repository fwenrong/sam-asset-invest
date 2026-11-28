package com.sam.invest.ta.dal.dataobject;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 台账聚合行（日终核对用）：客户×产品的分录份额合计。
 */
@Data
public class LedgerAggRow {

    private Long customerId;

    private Long productId;

    /** Σ change_shares */
    private BigDecimal totalShares;
}
