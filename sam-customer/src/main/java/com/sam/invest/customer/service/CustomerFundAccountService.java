package com.sam.invest.customer.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;

/**
 * 客户资金账户实时联动与流水服务。
 */
public interface CustomerFundAccountService {

    /** 查询客户主可用账户（非锁定，供预览/展示使用） */
    CustomerFundAccountDO getPrimaryActiveAccount(Long customerId, Long preferredAccountId);

    /** 申购下单：校验可用余额并冻结在途资金，返回扣划账户 ID */
    Long freezeForPurchase(Long customerId, Long preferredAccountId, Long amountFen, String orderNo);

    /** 申购撤单：解冻在途申购资金 */
    void unfreezeForPurchase(Long accountId, Long amountFen, String orderNo, String remark);

    /** 清算缴款到账：从冻结与总余额实扣申购资金 */
    void deductFrozenForPurchase(Long accountId, Long amountFen, String orderNo, String billNo);

    /** 赎回返款 / 现金分红到账：实时增加资金账户余额 */
    void creditInflow(Long customerId, Long preferredAccountId, String bizType,
                      Long amountFen, String orderNo, String billNo, String remark);

    /** 人工充值入账 */
    void recharge(Long accountId, Long amountFen, String remark);

    /** 人工提现出金 */
    void withdraw(Long accountId, Long amountFen, String remark);

    /** 分页查询资金流水 */
    PageResult<CustomerFundTxnDO> getFundTxnPage(Long customerId, Long accountId, int pageNo, int pageSize);
}
