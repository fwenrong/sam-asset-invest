package com.sam.invest.holding.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 持仓（客户 × 产品）。
 *
 * <p>shares / cost_amount 是唯一事实；nav / market_value / profit 为展示缓存，
 * 查询时按产品最新净值实时计算，日终核对任务用份额台账分录重算校验。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("holding")
public class HoldingDO extends BaseDO {

    private Long customerId;

    private Long productId;
    private String productCode;
    private String productName;

    /** 持仓份额（赎回确认后扣减） */
    private BigDecimal shares;

    /** 在途冻结份额（待确认赎回订单占用，可用份额 = shares - frozenShares） */
    private BigDecimal frozenShares;

    /** 货币基金未付收益（待月度或全额赎回结转份额） */
    private BigDecimal unpaidYield;

    /** 持仓成本（申购确认金额含费；赎回按比例结转，分） */
    private Long costAmount;

    /** 默认分红方式：0-现金分红 1-红利再投 */
    private Integer dividendMethod;
}
