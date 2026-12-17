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

    /** 客户类型：0-个人 1-机构 */
    private Integer customerType;

    /** 税前应分红金额（分） */
    private Long grossDividendAmount;

    /** 适用红利税率 */
    private BigDecimal taxRate;

    /** 代扣红利所得税（分） */
    private Long taxAmount;

    /** 税后分红金额（现金=实发金额；再投=折算金额，分） */
    private Long dividendAmount;

    /** 该客户分红方式：0-现金分红 1-红利再投（NULL=按方案） */
    private Integer method;

    /** 再投新增份额（method=1） */
    private BigDecimal reinvestShares;

    /** 再投适用净值（method=1） */
    private BigDecimal reinvestNav;

    /** 状态：PENDING-待发放 PAID-已发放 */
    private String status;
}
