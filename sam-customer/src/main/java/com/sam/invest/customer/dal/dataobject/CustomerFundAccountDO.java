package com.sam.invest.customer.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 客户资金账户（绑定的银行账户 + 系统内余额视图）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("customer_fund_account")
public class CustomerFundAccountDO extends BaseDO {

    /** 账户编号（FA + 日期 + 流水） */
    private String accountNo;

    private Long customerId;

    private String bankName;

    private String bankAccountNo;

    private String bankAccountName;

    /** 账户余额（元） */
    private BigDecimal balance;

    /** 状态：0-正常 1-冻结 */
    private Integer status;
}
