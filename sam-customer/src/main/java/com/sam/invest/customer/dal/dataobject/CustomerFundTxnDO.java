package com.sam.invest.customer.dal.dataobject;

import com.baomidou.mybatisplus.annotation.TableName;
import com.sam.invest.common.pojo.BaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 客户资金账户变动流水。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("customer_fund_txn")
public class CustomerFundTxnDO extends BaseDO {

    private String txnNo;

    private Long accountId;

    private Long customerId;

    /** PURCHASE_FREEZE / PURCHASE_UNFREEZE / PURCHASE_DEDUCT / REDEEM_INFLOW / DIVIDEND_INFLOW / RECHARGE / WITHDRAW */
    private String bizType;

    /** 变动金额（分） */
    private Long amount;

    private Long beforeBalance;

    private Long afterBalance;

    private Long beforeFrozen;

    private Long afterFrozen;

    private String orderNo;

    private String billNo;

    /** 归属独立财务账套编码 */
    private String bookCode;

    private String remark;
}
