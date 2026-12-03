package com.sam.invest.customer.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.enums.ErrorCodeConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class CustomerFundAccountServiceImpl implements CustomerFundAccountService {

    private final CustomerFundAccountMapper accountMapper;
    private final CustomerFundTxnMapper txnMapper;
    private final SerialService serialService;

    @Override
    public CustomerFundAccountDO getPrimaryActiveAccount(Long customerId, Long preferredAccountId) {
        if (preferredAccountId != null) {
            CustomerFundAccountDO acc = accountMapper.selectById(preferredAccountId);
            if (acc != null && acc.getCustomerId().equals(customerId) && acc.getStatus() == 0) {
                return acc;
            }
        }
        List<CustomerFundAccountDO> list = accountMapper.selectListByCustomerId(customerId);
        return list.stream().filter(a -> a.getStatus() == 0).findFirst().orElse(null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long freezeForPurchase(Long customerId, Long preferredAccountId, Long amountFen, String orderNo) {
        CustomerFundAccountDO acc = lockActiveAccount(customerId, preferredAccountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + "，需要 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        long newFrozen = frozen + amountFen;
        updateAccountAmounts(acc.getId(), balance, newFrozen);
        insertTxn(acc, "PURCHASE_FREEZE", amountFen, balance, balance, frozen, newFrozen,
                orderNo, null, "申购下单冻结资金");
        return acc.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unfreezeForPurchase(Long accountId, Long amountFen, String orderNo, String remark) {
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
        updateAccountAmounts(acc.getId(), balance, newFrozen);
        insertTxn(acc, "PURCHASE_UNFREEZE", amountFen, balance, balance, frozen, newFrozen,
                orderNo, null, StringUtils.hasText(remark) ? remark : "申购撤单解冻资金");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deductFrozenForPurchase(Long accountId, Long amountFen, String orderNo, String billNo) {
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
        updateAccountAmounts(acc.getId(), newBalance, newFrozen);
        insertTxn(acc, "PURCHASE_DEDUCT", amountFen, balance, newBalance, frozen, newFrozen,
                orderNo, billNo, "申购缴款到账实扣资金");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void creditInflow(Long customerId, Long preferredAccountId, String bizType,
                             Long amountFen, String orderNo, String billNo, String remark) {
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
        updateAccountAmounts(acc.getId(), newBalance, frozen);
        insertTxn(acc, bizType, amountFen, balance, newBalance, frozen, frozen,
                orderNo, billNo, remark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recharge(Long accountId, Long amountFen, String remark) {
        CustomerFundAccountDO acc = lockAccountForManualOp(accountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long newBalance = balance + amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen);
        insertTxn(acc, "RECHARGE", amountFen, balance, newBalance, frozen, frozen,
                null, null, StringUtils.hasText(remark) ? remark : "人工充值入账");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(Long accountId, Long amountFen, String remark) {
        CustomerFundAccountDO acc = lockAccountForManualOp(accountId);
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + " 不足以提现 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }
        long newBalance = balance - amountFen;
        updateAccountAmounts(acc.getId(), newBalance, frozen);
        insertTxn(acc, "WITHDRAW", amountFen, balance, newBalance, frozen, frozen,
                null, null, StringUtils.hasText(remark) ? remark : "人工提现出金");
    }

    @Override
    public PageResult<CustomerFundTxnDO> getFundTxnPage(Long customerId, Long accountId, int pageNo, int pageSize) {
        Page<CustomerFundTxnDO> page = txnMapper.selectPage(customerId, accountId, pageNo, pageSize);
        return PageResult.of(page.getTotal(), page.getRecords());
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

    private void updateAccountAmounts(Long accountId, long newBalance, long newFrozen) {
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, accountId)
                .set(CustomerFundAccountDO::getBalance, newBalance)
                .set(CustomerFundAccountDO::getFrozenBalance, newFrozen)
                .set(CustomerFundAccountDO::getUpdater, getUsernameOrSystem()));
    }

    private void insertTxn(CustomerFundAccountDO acc, String bizType, Long amount,
                           long beforeBalance, long afterBalance,
                           long beforeFrozen, long afterFrozen,
                           String orderNo, String billNo, String remark) {
        CustomerFundTxnDO txn = new CustomerFundTxnDO();
        String key = serialService.dateKey("FT");
        txn.setTxnNo(key + serialService.nextFormatted(key, 8));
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
