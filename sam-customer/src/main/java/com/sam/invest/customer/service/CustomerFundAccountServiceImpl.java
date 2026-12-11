package com.sam.invest.customer.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.customer.controller.vo.BankCardVerifyReqVO;
import com.sam.invest.customer.controller.vo.BankCardVerifyRespVO;
import com.sam.invest.customer.controller.vo.FundAccountAdjustReqVO;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundAccountDO;
import com.sam.invest.customer.dal.dataobject.CustomerFundTxnDO;
import com.sam.invest.customer.dal.mysql.CustomerFundAccountMapper;
import com.sam.invest.customer.dal.mysql.CustomerFundTxnMapper;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.enums.ErrorCodeConstants;
import com.sam.invest.customer.port.BankCardVerifyPort;
import com.sam.invest.customer.port.CustomerFundGatewayPort;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

@Service
@RequiredArgsConstructor
public class CustomerFundAccountServiceImpl implements CustomerFundAccountService {

    private final CustomerFundAccountMapper accountMapper;
    private final CustomerFundTxnMapper txnMapper;
    private final CustomerMapper customerMapper;
    private final SerialService serialService;
    private final ObjectProvider<BankCardVerifyPort> verifyPortProvider;
    private final ObjectProvider<CustomerFundGatewayPort> fundGatewayPortProvider;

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
    public void clawbackForNavCorrection(Long customerId, Long preferredAccountId,
                                         Long amountFen, String orderNo, String correctionNo, String remark) {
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
        updateAccountAmounts(acc.getId(), newBalance, frozen);
        insertTxn(acc, "NAV_CORRECTION_CLAWBACK", -amountFen, balance, newBalance, frozen, frozen,
                orderNo, correctionNo, remark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recharge(Long accountId, Long amountFen, String remark) {
        FundAccountAdjustReqVO req = new FundAccountAdjustReqVO();
        req.setAccountId(accountId);
        req.setAmount(amountFen);
        req.setRemark(remark);
        rechargeWithGateway(req);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rechargeWithGateway(FundAccountAdjustReqVO reqVO) {
        CustomerFundAccountDO acc = lockAccountForManualOp(reqVO.getAccountId());
        long amountFen = reqVO.getAmount();
        String remarkText = StringUtils.hasText(reqVO.getRemark()) ? reqVO.getRemark() : "资金账户充值";
        CustomerFundGatewayPort gateway = fundGatewayPortProvider.getIfAvailable();
        if (gateway != null && StringUtils.hasText(reqVO.getClientReqId())) {
            CustomerFundGatewayPort.CapitalTransferResult replay = gateway.findByClientReqId(
                    reqVO.getClientReqId(), "CUSTOMER_RECHARGE", acc.getId(), reqVO.getAmount());
            if (replay != null) {
                return toGatewayMap(replay);
            }
        }

        String status = "COMPLETED";
        String gatewayTxnNo = null;
        String channelCode = StringUtils.hasText(reqVO.getChannelCode()) ? reqVO.getChannelCode().trim() : "mock";
        String providerTxnNo = null;
        String msg = "充值已即时入账";
        boolean idempotentReplay = false;

        if (gateway != null) {
            CustomerDO customer = customerMapper.selectById(acc.getCustomerId());
            CustomerFundGatewayPort.CapitalTransferResult gwRes = gateway.submitCustomerCapital(
                    new CustomerFundGatewayPort.CapitalTransferRequest(
                            "CUSTOMER_RECHARGE",
                            acc.getId(),
                            acc.getAccountNo(),
                            acc.getCustomerId(),
                            customer != null ? customer.getName() : acc.getBankAccountName(),
                            amountFen,
                            acc.getBankName(),
                            acc.getBankAccountNo(),
                            reqVO.getChannelCode(),
                            reqVO.getClientReqId(),
                            remarkText
                    ));
            channelCode = gwRes.channelCode();
            gatewayTxnNo = gwRes.gatewayTxnNo();
            providerTxnNo = gwRes.providerTxnNo();
            msg = gwRes.message();
            idempotentReplay = gwRes.idempotentReplay();
            if (gwRes.asyncProcessing()) {
                status = "PROCESSING";
            }
        }

        if ("COMPLETED".equals(status) && !idempotentReplay) {
            long balance = nonNull(acc.getBalance());
            long frozen = nonNull(acc.getFrozenBalance());
            long newBalance = balance + amountFen;
            updateAccountAmounts(acc.getId(), newBalance, frozen);
            insertTxn(acc, "RECHARGE", amountFen, balance, newBalance, frozen, frozen,
                    null, gatewayTxnNo, remarkText + (StringUtils.hasText(channelCode) ? "（" + channelCode + "）" : ""));
        }

        Map<String, Object> result = new HashMap<>();
        result.put("status", status);
        result.put("channelCode", channelCode);
        result.put("gatewayTxnNo", gatewayTxnNo);
        result.put("providerTxnNo", providerTxnNo);
        result.put("message", msg);
        result.put("idempotent", idempotentReplay);
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(Long accountId, Long amountFen, String remark) {
        FundAccountAdjustReqVO req = new FundAccountAdjustReqVO();
        req.setAccountId(accountId);
        req.setAmount(amountFen);
        req.setRemark(remark);
        withdrawWithGateway(req);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> withdrawWithGateway(FundAccountAdjustReqVO reqVO) {
        CustomerFundAccountDO acc = lockAccountForManualOp(reqVO.getAccountId());
        CustomerFundGatewayPort gateway = fundGatewayPortProvider.getIfAvailable();
        if (gateway != null && StringUtils.hasText(reqVO.getClientReqId())) {
            CustomerFundGatewayPort.CapitalTransferResult replay = gateway.findByClientReqId(
                    reqVO.getClientReqId(), "CUSTOMER_WITHDRAW", acc.getId(), reqVO.getAmount());
            if (replay != null) {
                return toGatewayMap(replay);
            }
        }

        long amountFen = reqVO.getAmount();
        long balance = nonNull(acc.getBalance());
        long frozen = nonNull(acc.getFrozenBalance());
        long available = balance - frozen;
        if (available < amountFen) {
            throw ErrorCodeConstants.FUND_ACCOUNT_BALANCE_INSUFFICIENT.exception(
                    "可用余额 ¥" + MoneyUtil.toYuanPlain(available) + " 不足以提现 ¥" + MoneyUtil.toYuanPlain(amountFen));
        }

        String requestedChannel = StringUtils.hasText(reqVO.getChannelCode()) ? reqVO.getChannelCode().trim() : null;
        if (requestedChannel != null && !"mock".equalsIgnoreCase(requestedChannel)
                && !Integer.valueOf(1).equals(acc.getVerifyStatus())) {
            throw new ServiceException(400, "使用外部/异步银行网关提现前，请先完成银行卡四要素实名认证");
        }

        String remarkText = StringUtils.hasText(reqVO.getRemark()) ? reqVO.getRemark() : "资金账户提现";

        String status = "COMPLETED";
        String gatewayTxnNo = null;
        String channelCode = requestedChannel != null ? requestedChannel : "mock";
        String providerTxnNo = null;
        String msg = "提现已即时出金";
        boolean idempotentReplay = false;

        if (gateway != null) {
            CustomerDO customer = customerMapper.selectById(acc.getCustomerId());
            CustomerFundGatewayPort.CapitalTransferResult gwRes = gateway.submitCustomerCapital(
                    new CustomerFundGatewayPort.CapitalTransferRequest(
                            "CUSTOMER_WITHDRAW",
                            acc.getId(),
                            acc.getAccountNo(),
                            acc.getCustomerId(),
                            customer != null ? customer.getName() : acc.getBankAccountName(),
                            amountFen,
                            acc.getBankName(),
                            acc.getBankAccountNo(),
                            requestedChannel,
                            reqVO.getClientReqId(),
                            remarkText
                    ));
            if (gwRes.asyncProcessing() && !Integer.valueOf(1).equals(acc.getVerifyStatus())) {
                throw new ServiceException(400, "使用异步银行网关提现前，请先完成银行卡四要素实名认证");
            }
            channelCode = gwRes.channelCode();
            gatewayTxnNo = gwRes.gatewayTxnNo();
            providerTxnNo = gwRes.providerTxnNo();
            msg = gwRes.message();
            idempotentReplay = gwRes.idempotentReplay();
            if (gwRes.asyncProcessing()) {
                status = "PROCESSING";
            }
        }

        if (!idempotentReplay) {
            if ("PROCESSING".equals(status)) {
                long newFrozen = frozen + amountFen;
                updateAccountAmounts(acc.getId(), balance, newFrozen);
                insertTxn(acc, "WITHDRAW_FREEZE", amountFen, balance, balance, frozen, newFrozen,
                        null, gatewayTxnNo, remarkText + "（异步受理在途冻结：" + channelCode + "）");
            } else {
                long newBalance = balance - amountFen;
                updateAccountAmounts(acc.getId(), newBalance, frozen);
                insertTxn(acc, "WITHDRAW", amountFen, balance, newBalance, frozen, frozen,
                        null, gatewayTxnNo, remarkText + (StringUtils.hasText(channelCode) ? "（" + channelCode + "）" : ""));
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("status", status);
        result.put("channelCode", channelCode);
        result.put("gatewayTxnNo", gatewayTxnNo);
        result.put("providerTxnNo", providerTxnNo);
        result.put("message", msg);
        result.put("idempotent", idempotentReplay);
        return result;
    }

    private static Map<String, Object> toGatewayMap(CustomerFundGatewayPort.CapitalTransferResult r) {
        Map<String, Object> result = new HashMap<>();
        result.put("status", !r.accepted() ? "FAILED" : (r.asyncProcessing() ? "PROCESSING" : "COMPLETED"));
        result.put("channelCode", r.channelCode());
        result.put("gatewayTxnNo", r.gatewayTxnNo());
        result.put("providerTxnNo", r.providerTxnNo());
        result.put("message", r.message());
        result.put("idempotent", r.idempotentReplay());
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BankCardVerifyRespVO verifyFourFactor(BankCardVerifyReqVO reqVO) {
        CustomerFundAccountDO acc = lockAccountForManualOp(reqVO.getAccountId());
        CustomerDO customer = customerMapper.selectById(acc.getCustomerId());
        String accountName = StringUtils.hasText(reqVO.getAccountName())
                ? reqVO.getAccountName().trim() : acc.getBankAccountName();
        String idNo = StringUtils.hasText(reqVO.getIdNo())
                ? reqVO.getIdNo().trim() : (customer != null ? customer.getCertNo() : null);
        String idType = (customer == null || customer.getCertType() == null || customer.getCertType() == 0)
                ? "ID_CARD"
                : (customer.getCertType() == 1 ? "ORG_CODE" : "PASSPORT");
        String bankAccountNo = StringUtils.hasText(reqVO.getBankAccountNo())
                ? reqVO.getBankAccountNo().trim() : acc.getBankAccountNo();
        String mobile = StringUtils.hasText(reqVO.getMobile())
                ? reqVO.getMobile().trim()
                : (StringUtils.hasText(acc.getVerifyMobile()) ? acc.getVerifyMobile()
                : (customer != null ? customer.getMobile() : null));

        BankCardVerifyPort.VerifyResult res;
        BankCardVerifyPort port = verifyPortProvider.getIfAvailable();
        if (port != null) {
            res = port.verifyFourFactor(new BankCardVerifyPort.VerifyRequest(
                    acc.getCustomerId(),
                    acc.getId(),
                    reqVO.getChannelCode(),
                    accountName,
                    idType,
                    idNo,
                    acc.getBankName(),
                    bankAccountNo,
                    mobile
            ));
        } else {
            boolean ok = StringUtils.hasText(accountName) && StringUtils.hasText(idNo)
                    && StringUtils.hasText(bankAccountNo) && StringUtils.hasText(mobile);
            res = new BankCardVerifyPort.VerifyResult(ok, "local-basic", null,
                    ok ? null : "四要素参数不完整", null);
        }

        LocalDateTime now = LocalDateTime.now();
        int newStatus = res.passed() ? 1 : 2;
        accountMapper.update(null, new LambdaUpdateWrapper<CustomerFundAccountDO>()
                .eq(CustomerFundAccountDO::getId, acc.getId())
                .set(CustomerFundAccountDO::getVerifyStatus, newStatus)
                .set(StringUtils.hasText(mobile), CustomerFundAccountDO::getVerifyMobile, mobile)
                .set(CustomerFundAccountDO::getVerifyChannel, res.channelCode())
                .set(CustomerFundAccountDO::getVerifyTime, now)
                .set(CustomerFundAccountDO::getUpdater, getUsernameOrSystem()));

        BankCardVerifyRespVO resp = new BankCardVerifyRespVO();
        resp.setAccountId(acc.getId());
        resp.setPassed(res.passed());
        resp.setVerifyStatus(newStatus);
        resp.setVerifyNo(res.verifyNo());
        resp.setChannelCode(res.channelCode());
        resp.setTraceNo(res.traceNo());
        resp.setFailReason(res.failReason());
        resp.setVerifyMobile(mobile);
        resp.setVerifyTime(now);
        return resp;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void settleAsyncCapitalOrder(String bizType, Long fundAccountId, Long amountFen,
                                        String gatewayTxnNo, String channelCode,
                                        boolean success, String failReason) {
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
                updateAccountAmounts(acc.getId(), newBalance, frozen);
                insertTxn(acc, "RECHARGE", amountFen, balance, newBalance, frozen, frozen,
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
                updateAccountAmounts(acc.getId(), newBalance, newFrozen);
                insertTxn(acc, "WITHDRAW", amountFen, balance, newBalance, frozen, newFrozen,
                        null, gatewayTxnNo, "异步提现银行出金成功（" + channelCode + "）");
            } else {
                long newFrozen = frozen - release;
                updateAccountAmounts(acc.getId(), balance, newFrozen);
                insertTxn(acc, "WITHDRAW_UNFREEZE", amountFen, balance, balance, frozen, newFrozen,
                        null, gatewayTxnNo, "异步提现退票解冻：" + (StringUtils.hasText(failReason) ? failReason : channelCode));
            }
        }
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
