package com.sam.invest.ta.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 货币基金每日万份收益结转记录。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("money_fund_accrual")
public class MoneyFundAccrualDO extends BaseDO {

    private Long productId;
    private Long customerId;
    private LocalDate accrualDate;
    private BigDecimal holdingShares;
    @TableField("profit_10k")
    private BigDecimal profit10k;
    private BigDecimal sharesGain;
    private String accrualMode;
    private Integer settledFlag;
    private String ledgerNo;
}
