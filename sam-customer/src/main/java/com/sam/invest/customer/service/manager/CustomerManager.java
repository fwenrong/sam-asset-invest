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
import com.sam.invest.customer.service.CustomerFundAccountService.BounceReversalResult;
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
        // 定向更新客户档案字段，禁止 updateById 覆盖并发修改的 status / taAccountNo / taAccountStatus
        customerMapper.update(null, new LambdaUpdateWrapper<CustomerDO>()
                .eq(CustomerDO::getId, customer.getId())
                .set(CustomerDO::getName, customer.getName())
                .set(CustomerDO::getType, customer.getType())
                .set(CustomerDO::getCertType, customer.getCertType())
                .set(CustomerDO::getCertNo, customer.getCertNo())
                .set(CustomerDO::getMobile, customer.getMobile())
                .set(CustomerDO::getEmail, customer.getEmail())
                .set(CustomerDO::getRiskLevel, customer.getRiskLevel())
                .set(CustomerDO::getRiskExpireDate, customer.getRiskExpireDate())
                .set(CustomerDO::getRiskAssessTime, customer.getRiskAssessTime())
                .set(CustomerDO::getProfessionalInvestor, customer.getProfessionalInvestor())
                .set(StringUtils.hasText(customer.getOrgCode()), CustomerDO::getOrgCode, customer.getOrgCode())
                .set(customer.getOwnerUserId() != null, CustomerDO::getOwnerUserId, customer.getOwnerUserId())
                .set(CustomerDO::getRemark, customer.getRemark())
                .set(StringUtils.hasText(customer.getUpdater()), CustomerDO::getUpdater, customer.getUpdater()));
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
        if (Integer.valueOf(0).equals(status) || Integer.valueOf(1).equals(status)) {
            accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                    .eq(CustomerFundAccountDO::getCustomerId, customerId)
                    .set(CustomerFundAccountDO::getStatus, status)
                    .set(CustomerFundAccountDO::getUpdater, operator));
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateFundAccountStatusAtomically(Long accountId, Integer status, String operator) {
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, accountId)
                .set(CustomerFundAccountDO::getStatus, status)
                .set(CustomerFundAccountDO::getUpdater, operator));
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateTaAccountStateAtomically(Long customerId, String taAccountNo,
                                               String taAccountStatus, String operator) {
        LambdaUpdateWrapper<CustomerDO> wrapper = new LambdaUpdateWrapper<CustomerDO>()
                .eq(CustomerDO::getId, customerId)
                .set(StringUtils.hasText(taAccountStatus), CustomerDO::getTaAccountStatus, taAccountStatus)
                .set(CustomerDO::getUpdater, operator);
        if (taAccountNo != null) {
            wrapper.set(CustomerDO::getTaAccountNo, taAccountNo);
        }
        customerMapper.update(null, wrapper);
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
    public BounceReversalResult reversePayoutInflowAtomically(Long customerId, Long preferredAccountId,
                                                              String orderNo, String billNo, String reversalNo,
                                                              String reason, String txnNo, String operator) {
        java.util.List<CustomerFundTxnDO> entries = txnMapper.selectPayoutEntriesByBillNo(billNo);
        if (entries.isEmpty()) {
            return new BounceReversalResult(false, true, null, "单据尚未贷记客户资金账户");
        }
        long netCredited = 0L;
        Long accountIdFromEntry = null;
        for (CustomerFundTxnDO e : entries) {
            if (e.getAmount() != null) {
                netCredited += e.getAmount();
            }
            if (accountIdFromEntry == null && e.getAccountId() != null) {
                accountIdFromEntry = e.getAccountId();
            }
        }
        if (netCredited <= 0L) {
            return new BounceReversalResult(false, true, null, "该单据资金已回冲清零，无需重复扣回");
        }
        Long targetAccId = accountIdFromEntry != null ? accountIdFromEntry : preferredAccountId;
        CustomerFundAccountDO acc = targetAccId != null ? accountMapper.lockById(targetAccId) : null;
        if (acc == null && customerId != null && customerId > 0) {
            acc = accountMapper.lockPreferredByCustomerId(customerId);
        }
        if (acc == null) {
            return new BounceReversalResult(true, false, null, "未找到客户资金账户，需人工追回 ¥" + MoneyUtil.toYuanPlain(netCredited));
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < netCredited) {
            return new BounceReversalResult(true, false, null,
                    "客户资金账户可用余额（¥" + MoneyUtil.toYuanPlain(available)
                            + "）不足以全额回冲 ¥" + MoneyUtil.toYuanPlain(netCredited) + "，已挂起待追回");
        }
        long newBalance = balance - netCredited;
        updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
        String remark = "跨日退票资金回冲 [" + reversalNo + "]：" + (StringUtils.hasText(reason) ? reason : "银行退票");
        insertTxn(acc, txnNo, "PAYOUT_BOUNCE_REVERSAL", -netCredited, balance, newBalance, frozen, frozen,
                orderNo, billNo, remark.length() > 240 ? remark.substring(0, 240) : remark);
        return new BounceReversalResult(true, true, txnNo, "已自动回冲客户资金账户 ¥" + MoneyUtil.toYuanPlain(netCredited));
    }

    @Transactional(rollbackFor = Exception.class)
    public void refundWithdrawBounceAtomically(Long fundAccountId, Long amountFen, String gatewayTxnNo,
                                               String channelCode, String reason, String txnNo, String operator) {
        CustomerFundAccountDO acc = accountMapper.lockById(fundAccountId);
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long newBalance = balance + amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen, operator);
        insertTxn(acc, txnNo, "WITHDRAW_BOUNCE_REFUND", amountFen, balance, newBalance, frozen, frozen,
                null, gatewayTxnNo, "跨日提现退票退回账户（" + (StringUtils.hasText(reason) ? reason : channelCode) + "）");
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

    /** 提现外呼网关前在行锁内预先核验可用余额并冻结在途资金，返回冻结流水主键 */
    @Transactional(rollbackFor = Exception.class)
    public Long reserveForWithdrawAtomically(Long accountId, Long amountFen, String remarkText,
                                             String txnNo, String operator) {
        CustomerFundAccountDO acc = lockAccountForManualOp(accountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + " 不足以提现 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        long newFrozen = frozen + amountFen;
        updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
        CustomerFundTxnDO entry = new CustomerFundTxnDO();
        entry.setTxnNo(txnNo);
        entry.setAccountId(acc.getId());
        entry.setCustomerId(acc.getCustomerId());
        entry.setBizType("WITHDRAW_FREEZE");
        entry.setAmount(amountFen);
        entry.setBeforeBalance(balance);
        entry.setAfterBalance(balance);
        entry.setBeforeFrozen(frozen);
        entry.setAfterFrozen(newFrozen);
        entry.setRemark(remarkText + "（提现预冻结）");
        txnMapper.insert(entry);
        return entry.getId();
    }

    /** 提现网关返回后落地结果：异步仅回填通道流水号，同步实扣余额并解冻，失败或重放释放预冻结 */
    @Transactional(rollbackFor = Exception.class)
    public void finalizeWithdrawOutcomeAtomically(Long accountId, Long freezeTxnId, Long amountFen,
                                                  boolean accepted, boolean asyncProcessing,
                                                  String gatewayTxnNo, String channelCode,
                                                  String remarkText, String txnNo, String operator) {
        if (accepted && asyncProcessing) {
            if (freezeTxnId != null) {
                txnMapper.update(null, new LambdaUpdateWrapper<CustomerFundTxnDO>()
                        .eq(CustomerFundTxnDO::getId, freezeTxnId)
                        .set(StringUtils.hasText(gatewayTxnNo), CustomerFundTxnDO::getBillNo, gatewayTxnNo)
                        .set(CustomerFundTxnDO::getRemark, remarkText + "（异步受理在途冻结：" + channelCode + "）"));
            }
            return;
        }
        CustomerFundAccountDO acc = accountMapper.lockById(accountId);
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long release = Math.min(frozen, amountFen);
        if (accepted) {
            long newBalance = balance - amountFen;
            long newFrozen = frozen - release;
            updateAccountAmounts(acc.getId(), newBalance, newFrozen, operator);
            insertTxn(acc, txnNo, "WITHDRAW", amountFen, balance, newBalance, frozen, newFrozen,
                    null, gatewayTxnNo, remarkText + (StringUtils.hasText(channelCode) ? "（" + channelCode + "）" : ""));
        } else {
            long newFrozen = frozen - release;
            updateAccountAmounts(acc.getId(), balance, newFrozen, operator);
            insertTxn(acc, txnNo, "WITHDRAW_UNFREEZE", amountFen, balance, balance, frozen, newFrozen,
                    null, gatewayTxnNo, remarkText + "（提现未受理/异常释放预冻结）");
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
        txn.setBookCode(StringUtils.hasText(acc.getBookCode()) ? acc.getBookCode() : "BOOK-HQ");
        txn.setRemark(remark);
        txnMapper.insert(txn);
    }

    private static long nonNull(Long val) {
        return val == null ? 0L : val;
    }
}
