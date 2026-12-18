package com.sam.invest.customer.service;

import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.customer.controller.vo.BankCardVerifyReqVO;
import com.sam.invest.customer.controller.vo.BankCardVerifyRespVO;
import com.sam.invest.customer.controller.vo.FundAccountAdjustReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;

import java.util.Map;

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

    /** 正式净值更正多付赎回款合规回扣 */
    void clawbackForNavCorrection(Long customerId, Long preferredAccountId,
                                  Long amountFen, String orderNo, String correctionNo, String remark);

    record BounceReversalResult(boolean hasCreditedEntry, boolean reversed, String reversalTxnNo, String message) {
    }

    /** 跨日退票自动回冲已入账的返款/分红/清盘资金（余额不足时返回 reversed=false 挂起人工追回） */
    BounceReversalResult reversePayoutInflow(Long customerId, Long preferredAccountId,
                                             String orderNo, String billNo, String reversalNo, String reason);

    /** 客户提现跨日退票自动退回资金账户余额 */
    void refundWithdrawBounce(Long fundAccountId, Long amountFen, String gatewayTxnNo, String channelCode, String reason);

    /** 人工充值入账 */
    void recharge(Long accountId, Long amountFen, String remark);

    /** 经多银行资金网关发起充值（支持同步入账或异步 PROCESSING 待核销） */
    Map<String, Object> rechargeWithGateway(FundAccountAdjustReqVO reqVO);

    /** 人工提现出金 */
    void withdraw(Long accountId, Long amountFen, String remark);

    /** 经多银行资金网关发起提现（支持同步出金或异步 PROCESSING 在途冻结+退票解冻） */
    Map<String, Object> withdrawWithGateway(FundAccountAdjustReqVO reqVO);

    /** 银行卡四要素实名认证 */
    BankCardVerifyRespVO verifyFourFactor(BankCardVerifyReqVO reqVO);

    /** 异步资金网关回调/对账终态落账：客户充值入账或异步提现确认扣划/退票解冻 */
    void settleAsyncCapitalOrder(String bizType, Long fundAccountId, Long amountFen,
                                 String gatewayTxnNo, String channelCode,
                                 boolean success, String failReason);

    /** 分页查询资金流水 */
    PageResult<CustomerFundTxnDO> getFundTxnPage(Long customerId, Long accountId, int pageNo, int pageSize);

    /** 独立冻结 / 解冻指定资金账户（解冻时校验客户本身未处于冻结状态） */
    void updateAccountStatus(Long accountId, Integer status);
}
