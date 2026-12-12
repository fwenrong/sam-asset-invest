package com.sam.invest.customer.service.manager;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 客户与资金账户原子事务 Manager：仅承载最小化数据库锁与账务提交，不包含外部 HTTP / Redis / 查询装配。
 */
@Component
@RequiredArgsConstructor
public class CustomerManager {

    private final CustomerMapper customerMapper;
    private final CustomerFundAccountMapper accountMapper;
    private final CustomerFundTxnMapper txnMapper;

    @Transactional(rollbackFor = Exception.class)
    public Long createCustomerAtomically(CustomerDO customer, CustomerFundAccountDO initAccount) {
        customerMapper.insert(customer);
        if (initAccount != null) {
            initAccount.setCustomerId(customer.getId());
            accountMapper.insert(initAccount);
        }
        return customer.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateCustomerAtomically(CustomerDO customer, CustomerFundAccountDO newBankAccount) {
        customerMapper.updateById(customer);
        if (newBankAccount != null) {
            newBankAccount.setCustomerId(customer.getId());
            accountMapper.insert(newBankAccount);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void upsertCustomerBankAccountAtomically(CustomerFundAccountDO newAccount,
                                                    Long fundAccountId,
                                                    String bankName,
                                                    String bankNo,
                                                    String bankAccountNo,
                                                    String bankAccountName,
                                                    String operator) {
        if (newAccount != null) {
            accountMapper.insert(newAccount);
            return;
        }
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, fundAccountId)
                .set(StringUtils.hasText(bankName), CustomerFundAccountDO::getBankName, bankName)
                .set(StringUtils.hasText(bankNo), CustomerFundAccountDO::getBankNo, bankNo)
                .set(StringUtils.hasText(bankAccountNo), CustomerFundAccountDO::getBankAccountNo, bankAccountNo)
                .set(StringUtils.hasText(bankAccountName), CustomerFundAccountDO::getBankAccountName, bankAccountName)
                .set(CustomerFundAccountDO::getVerifyStatus, 0)
                .set(CustomerFundAccountDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateStatusAtomically(Long customerId, Integer status, String operator) {
        customerMapper.update(null, new LambdaUpdateWrapper<CustomerDO>()
                .eq(CustomerDO::getId, customerId)
                .set(CustomerDO::getStatus, status)
                .set(CustomerDO::getUpdater, operator));
        if (Integer.valueOf(1).equals(status)) {
            accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                    .eq(CustomerFundAccountDO::getCustomerId, customerId)
                    .set(CustomerFundAccountDO::getStatus, 1)
                    .set(CustomerFundAccountDO::getUpdater, operator));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Long freezeForPurchaseAtomically(Long customerId, Long preferredAccountId,
                                            Long amountFen, String orderNo,
                                            String txnNo, String operator) {
        CustomerFundAccountDO acc = lockActiveAccount(customerId, preferredAccountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + "，需要 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        long newFrozen = frozen + amountFen;
        updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
        insertTxn(acc, txnNo, "PURCHASE_FREEZE", amountFen, balance, balance, frozen, newFrozen,
                orderNo, null, "申购下单冻结资金");
        return acc.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void unfreezeForPurchaseAtomically(Long accountId, Long amountFen, String orderNo,
                                              String remark, String txnNo, String operator) {
        if (accountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        CustomerFundAccountDO acc = accountMapper.lockById(accountId);
        if (acc == null) {
            return;
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long release = Math.min(frozen, amountFen);
        long newFrozen = frozen - release;
        updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
        insertTxn(acc, txnNo, "PURCHASE_UNFREEZE", amountFen, balance, balance, frozen, newFrozen,
                orderNo, null, StringUtils.hasText(remark) ? remark : "申购撤单解冻资金");
    }

    @Transactional(rollbackFor = Exception.class)
    public void deductFrozenForPurchaseAtomically(Long accountId, Long amountFen, String orderNo,
                                                  String billNo, String txnNo, String operator) {
        if (accountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        CustomerFundAccountDO acc = accountMapper.lockById(accountId);
        if (acc == null) {
            return;
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long release = Math.min(frozen, amountFen);
        if (balance < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "实扣资金时账户余额不足：¥" + MoneyUtil.toYuanPlain(balance));
        }
        long newBalance = balance - amountFen;
        long newFrozen = frozen - release;
        updateAccountAmounts(acc.getId(), newBalance, newFrozen, operator);
        insertTxn(acc, txnNo, "PURCHASE_DEDUCT", amountFen, balance, newBalance, frozen, newFrozen,
                orderNo, billNo, "申购缴款到账实扣资金");
    }

    @Transactional(rollbackFor = Exception.class)
    public void creditInflowAtomically(Long customerId, Long preferredAccountId, String bizType,
                                       Long amountFen, String orderNo, String billNo,
                                       String remark, String txnNo, String operator) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        CustomerFundAccountDO acc = preferredAccountId != null
                ? accountMapper.lockById(preferredAccountId) : null;
        if (acc == null) {
            acc = accountMapper.lockPreferredByCustomerId(customerId);
        }
        if (acc == null) {
            return;
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long newBalance = balance + amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
        insertTxn(acc, txnNo, bizType, amountFen, balance, newBalance, frozen, frozen,
                orderNo, billNo, remark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void clawbackForNavCorrectionAtomically(Long customerId, Long preferredAccountId,
                                                   Long amountFen, String orderNo, String correctionNo,
                                                   String remark, String txnNo, String operator) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        CustomerFundAccountDO acc = preferredAccountId != null
                ? accountMapper.lockById(preferredAccountId) : null;
        if (acc == null) {
            acc = accountMapper.lockPreferredByCustomerId(customerId);
        }
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception("客户无有效资金账户，无法执行净值更正回扣");
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "客户资金账户可用余额（¥" + MoneyUtil.toYuanPlain(available)
                            + "）不足以回扣净值更正差额 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        long newBalance = balance - amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
        insertTxn(acc, txnNo, "NAV_CORRECTION_CLAWBACK", -amountFen, balance, newBalance, frozen, frozen,
                orderNo, correctionNo, remark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyCompletedRechargeAtomically(Long accountId, Long amountFen,
                                                 String gatewayTxnNo, String remark,
                                                 String txnNo, String operator) {
        CustomerFundAccountDO acc = lockAccountForManualOp(accountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long newBalance = balance + amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
        insertTxn(acc, txnNo, "RECHARGE", amountFen, balance, newBalance, frozen, frozen,
                null, gatewayTxnNo, remark);
    }

    @Transactional(rollbackFor = Exception.class)
    public void applyWithdrawOutcomeAtomically(Long accountId, Long amountFen, boolean asyncProcessing,
                                               String gatewayTxnNo, String channelCode,
                                               String remarkText, String txnNo, String operator) {
        CustomerFundAccountDO acc = lockAccountForManualOp(accountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + " 不足以提现 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        if (asyncProcessing) {
            long newFrozen = frozen + amountFen;
            updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
            insertTxn(acc, txnNo, "WITHDRAW_FREEZE", amountFen, balance, balance, frozen, newFrozen,
                    null, gatewayTxnNo, remarkText + "（异步受理在途冻结：" + channelCode + "）");
        } else {
            long newBalance = balance - amountFen;
            updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
            insertTxn(acc, txnNo, "WITHDRAW", amountFen, balance, newBalance, frozen, frozen,
                    null, gatewayTxnNo, remarkText + (StringUtils.hasText(channelCode) ? "（" + channelCode + "）" : ""));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateVerifyResultAtomically(Long accountId, int newStatus, String mobile,
                                             String channelCode, LocalDateTime verifyTime, String operator) {
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, accountId)
                .set(CustomerFundAccountDO::getVerifyStatus, newStatus)
                .set(StringUtils.hasText(mobile), CustomerFundAccountDO::getVerifyMobile, mobile)
                .set(CustomerFundAccountDO::getVerifyChannel, channelCode)
                .set(CustomerFundAccountDO::getVerifyTime, verifyTime)
                .set(CustomerFundAccountDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void settleAsyncCapitalOrderAtomically(String bizType, Long fundAccountId, Long amountFen,
                                                  String gatewayTxnNo, String channelCode,
                                                  boolean success, String failReason,
                                                  String txnNo, String operator) {
        if (fundAccountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        CustomerFundAccountDO acc = accountMapper.lockById(fundAccountId);
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        if ("CUSTOMER_RECHARGE".equals(bizType)) {
            if (success) {
                long newBalance = balance + amountFen;
                updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
                insertTxn(acc, txnNo, "RECHARGE", amountFen, balance, newBalance, frozen, frozen,
                        null, gatewayTxnNo, "异步充值到账确认（" + channelCode + "）");
            }
            return;
        }
        if ("CUSTOMER_WITHDRAW".equals(bizType)) {
            long release = Math.min(frozen, amountFen);
            if (success) {
                if (balance < amountFen) {
                    throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                            "异步提现确认扣划时账户余额不足：¥" + MoneyUtil.toYuanPlain(balance));
                }
                long newBalance = balance - amountFen;
                long newFrozen = frozen - release;
                updateAccountAmounts(acc.getId(), newBalance, newFrozen, operator);
                insertTxn(acc, txnNo, "WITHDRAW", amountFen, balance, newBalance, frozen, newFrozen,
                        null, gatewayTxnNo, "异步提现银行出金成功（" + channelCode + "）");
            } else {
                long newFrozen = frozen - release;
                updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
                insertTxn(acc, txnNo, "WITHDRAW_UNFREEZE", amountFen, balance, balance, frozen, newFrozen,
                        null, gatewayTxnNo, "异步提现退票解冻：" + (StringUtils.hasText(failReason) ? failReason : channelCode));
            }
        }
    }

    private CustomerFundAccountDO lockActiveAccount(Long customerId, Long preferredAccountId) {
        CustomerFundAccountDO acc = null;
        if (preferredAccountId != null) {
            acc = accountMapper.lockById(preferredAccountId);
            if (acc == null || !acc.getCustomerId().equals(customerId) || acc.getStatus() != 0) {
                throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
            }
        } else {
            acc = accountMapper.lockActiveByCustomerId(customerId);
        }
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        return acc;
    }

    private CustomerFundAccountDO lockAccountForManualOp(Long accountId) {
        CustomerFundAccountDO acc = accountMapper.lockById(accountId);
        if (acc == null || acc.getStatus() != 0) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        return acc;
    }

    private void updateAccountAmounts(Long accountId, long newBalance, long newFrozen, String operator) {
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, accountId)
                .set(CustomerFundAccountDO::getBalance, newBalance)
                .set(CustomerFundAccountDO::getFrozenBalance, newFrozen)
                .set(CustomerFundAccountDO::getUpdater, operator));
    }

    private void insertTxn(CustomerFundAccountDO acc, String txnNo, String bizType, Long amount,
                           long beforeBalance, long afterBalance,
                           long beforeFrozen, long afterFrozen,
                           String orderNo, String billNo, String remark) {
        CustomerFundTxnDO txn = new CustomerFundTxnDO();
        txn.setTxnNo(txnNo);
        txn.setAccountId(acc.getId());
        txn.setCustomerId(acc.getCustomerId());
        txn.setBizType(bizType);
        txn.setAmount(amount);
        txn.setBeforeBalance(beforeBalance);
        txn.setAfterBalance(afterBalance);
        txn.setBeforeFrozen(beforeFrozen);
        txn.setAfterFrozen(afterFrozen);
        txn.setOrderNo(orderNo);
        txn.setBillNo(billNo);
        txn.setRemark(remark);
        txnMapper.insert(txn);
    }

    private static long nonNull(Long val) {
        return val == null ? 0L : val;
    }
}
