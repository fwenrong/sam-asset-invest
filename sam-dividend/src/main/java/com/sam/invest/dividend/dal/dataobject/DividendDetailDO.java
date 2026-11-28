package com.sam.invest.dividend.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 分红明细（登记日持仓 × 每份额分红）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("dividend_detail")
public class DividendDetailDO extends BaseDO {

    private Long planId;

    private Long customerId;
    private String customerName;

    /** 登记日持仓份额 */
    private BigDecimal holdingShares;

    /** 分红金额（现金=实发金额；再投=折算金额） */
    private BigDecimal dividendAmount;

    /** 再投新增份额（method=1） */
    private BigDecimal reinvestShares;

    /** 再投适用净值（method=1） */
    private BigDecimal reinvestNav;

    /** 状态：PENDING-待发放 PAID-已发放 */
    private String status;
}
