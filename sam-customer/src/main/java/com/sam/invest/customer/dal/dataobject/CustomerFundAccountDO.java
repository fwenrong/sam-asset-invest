package com.sam.invest.customer.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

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

    /** 开户行联行号 */
    private String bankNo;

    private String bankAccountNo;

    private String bankAccountName;

    /** 账户余额（分） */
    private Long balance;

    /** 在途冻结余额（分，待缴款申购占用） */
    private Long frozenBalance;

    /** 状态：0-正常 1-冻结 */
    private Integer status;

    /** 银行卡四要素认证状态：0-未认证 1-已认证 2-认证失败 */
    private Integer verifyStatus;

    /** 银行预留手机号 */
    private String verifyMobile;

    /** 最近认证通道编码 */
    private String verifyChannel;

    /** 最近认证时间 */
    private java.time.LocalDateTime verifyTime;

    /** 归属独立财务账套编码 */
    private String bookCode;
}
