package com.sam.invest.holding.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 每日日终持仓快照（对应表 holding_daily_snapshot）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("holding_daily_snapshot")
public class HoldingSnapshotDO extends BaseDO {

    private LocalDate snapshotDate;
    private Long customerId;
    private String customerName;
    private Long productId;
    private String productCode;
    private String productName;
    private String orgCode;
    private BigDecimal shares;
    private BigDecimal frozenShares;
    private BigDecimal availableShares;
    private Long costAmount;
    private BigDecimal nav;
    private Long marketValue;
    private Long unrealizedProfit;
    private BigDecimal profitRate;
    private Integer dividendMethod;
}
