package com.sam.invest.customer.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
import com.sam.invest.customer.service.manager.CustomerManager;
import com.sam.invest.system.service.DataScopeService;
import com.sam.invest.system.service.scope.DataScopeInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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
    private final DataScopeService dataScopeService;
    private final CustomerManager customerManager;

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
    public Long freezeForPurchase(Long customerId, Long preferredAccountId, Long amountFen, String orderNo) {
        return customerManager.freezeForPurchaseAtomically(
                customerId, preferredAccountId, amountFen, orderNo, nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void unfreezeForPurchase(Long accountId, Long amountFen, String orderNo, String remark) {
        if (accountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.unfreezeForPurchaseAtomically(
                accountId, amountFen, orderNo, remark, nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void deductFrozenForPurchase(Long accountId, Long amountFen, String orderNo, String billNo) {
        if (accountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.deductFrozenForPurchaseAtomically(
                accountId, amountFen, orderNo, billNo, nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void creditInflow(Long customerId, Long preferredAccountId, String bizType,
                             Long amountFen, String orderNo, String billNo, String remark) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.creditInflowAtomically(
                customerId, preferredAccountId, bizType, amountFen, orderNo, billNo, remark,
                nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void clawbackForNavCorrection(Long customerId, Long preferredAccountId,
                                         Long amountFen, String orderNo, String correctionNo, String remark) {
        if (amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.clawbackForNavCorrectionAtomically(
                customerId, preferredAccountId, amountFen, orderNo, correctionNo, remark,
                nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public BounceReversalResult reversePayoutInflow(Long customerId, Long preferredAccountId,
                                                    String orderNo, String billNo, String reversalNo, String reason) {
        if (!StringUtils.hasText(billNo)) {
            return new BounceReversalResult(false, true, null, "无单据号，无需回冲");
        }
        return customerManager.reversePayoutInflowAtomically(
                customerId, preferredAccountId, orderNo, billNo.trim(), reversalNo, reason,
                nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void refundWithdrawBounce(Long fundAccountId, Long amountFen, String gatewayTxnNo,
                                     String channelCode, String reason) {
        if (fundAccountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.refundWithdrawBounceAtomically(
                fundAccountId, amountFen, gatewayTxnNo, channelCode, reason, nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public void recharge(Long accountId, Long amountFen, String remark) {
        FundAccountAdjustReqVO req = new FundAccountAdjustReqVO();
        req.setAccountId(accountId);
        req.setAmount(amountFen);
        req.setRemark(remark);
        rechargeWithGateway(req);
    }

    @Override
    public Map<String, Object> rechargeWithGateway(FundAccountAdjustReqVO reqVO) {
        CustomerFundAccountDO acc = requireActiveAccountForManualOp(reqVO.getAccountId());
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
            String remark = remarkText + (StringUtils.hasText(channelCode) ? "（" + channelCode + "）" : "");
            customerManager.applyCompletedRechargeAtomically(
                    acc.getId(), amountFen, gatewayTxnNo, remark, nextTxnNo(), getUsernameOrSystem());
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
    public void withdraw(Long accountId, Long amountFen, String remark) {
        FundAccountAdjustReqVO req = new FundAccountAdjustReqVO();
        req.setAccountId(accountId);
        req.setAmount(amountFen);
        req.setRemark(remark);
        withdrawWithGateway(req);
    }

    @Override
    public Map<String, Object> withdrawWithGateway(FundAccountAdjustReqVO reqVO) {
        CustomerFundAccountDO acc = requireActiveAccountForManualOp(reqVO.getAccountId());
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
        boolean needVerified = (requestedChannel != null && !"mock".equalsIgnoreCase(requestedChannel))
                || (gateway != null && gateway.requiresVerifiedCardForWithdraw(requestedChannel, acc.getBankName()));
        if (needVerified && !Integer.valueOf(1).equals(acc.getVerifyStatus())) {
            throw new ServiceException(400, "使用外部/异步银行网关提现前，请先完成银行卡四要素实名认证");
        }

        String remarkText = StringUtils.hasText(reqVO.getRemark()) ? reqVO.getRemark() : "资金账户提现";

        String status = "COMPLETED";
        String gatewayTxnNo = null;
        String channelCode = requestedChannel != null ? requestedChannel : "mock";
        String providerTxnNo = null;
        String msg = "提现已即时出金";
        boolean idempotentReplay = false;

        String operator = getUsernameOrSystem();
        if (gateway != null) {
            // 先在行锁内预冻结在途资金再调用外部网关，杜绝并发提现超额透支
            Long freezeTxnId = customerManager.reserveForWithdrawAtomically(
                    acc.getId(), amountFen, remarkText, nextTxnNo(), operator);
            CustomerDO customer = customerMapper.selectById(acc.getCustomerId());
            CustomerFundGatewayPort.CapitalTransferResult gwRes;
            try {
                gwRes = gateway.submitCustomerCapital(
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
            } catch (RuntimeException ex) {
                customerManager.finalizeWithdrawOutcomeAtomically(
                        acc.getId(), freezeTxnId, amountFen, false, false,
                        null, channelCode, remarkText, nextTxnNo(), operator);
                throw ex;
            }
            channelCode = gwRes.channelCode();
            gatewayTxnNo = gwRes.gatewayTxnNo();
            providerTxnNo = gwRes.providerTxnNo();
            msg = gwRes.message();
            idempotentReplay = gwRes.idempotentReplay();
            if (gwRes.asyncProcessing()) {
                status = "PROCESSING";
            } else if (!gwRes.accepted()) {
                status = "FAILED";
            }
            boolean finalizeAccepted = !idempotentReplay && gwRes.accepted();
            customerManager.finalizeWithdrawOutcomeAtomically(
                    acc.getId(), freezeTxnId, amountFen, finalizeAccepted, gwRes.asyncProcessing(),
                    gatewayTxnNo, channelCode, remarkText, nextTxnNo(), operator);
        } else {
            customerManager.applyWithdrawOutcomeAtomically(
                    acc.getId(), amountFen, false,
                    gatewayTxnNo, channelCode, remarkText, nextTxnNo(), operator);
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
    public BankCardVerifyRespVO verifyFourFactor(BankCardVerifyReqVO reqVO) {
        CustomerFundAccountDO acc = requireActiveAccountForManualOp(reqVO.getAccountId());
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
        customerManager.updateVerifyResultAtomically(
                acc.getId(), newStatus, mobile, res.channelCode(), now, getUsernameOrSystem());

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
    public void settleAsyncCapitalOrder(String bizType, Long fundAccountId, Long amountFen,
                                        String gatewayTxnNo, String channelCode,
                                        boolean success, String failReason) {
        if (fundAccountId == null || amountFen == null || amountFen <= 0) {
            return;
        }
        customerManager.settleAsyncCapitalOrderAtomically(
                bizType, fundAccountId, amountFen, gatewayTxnNo, channelCode, success, failReason,
                nextTxnNo(), getUsernameOrSystem());
    }

    @Override
    public PageResult<CustomerFundTxnDO> getFundTxnPage(Long customerId, Long accountId, int pageNo, int pageSize) {
        if (customerId != null) {
            CustomerDO c = customerMapper.selectById(customerId);
            if (c != null) {
                dataScopeService.checkOrgAndOwner(c.getOrgCode(), c.getOwnerUserId());
            }
        }
        if (accountId != null) {
            CustomerFundAccountDO acc = accountMapper.selectById(accountId);
            if (acc != null) {
                checkAccountScope(acc);
            }
        }
        DataScopeInfo scope = dataScopeService.getCurrentUserScope();
        if (scope.isAllOrg() && !scope.isBookRestricted()) {
            Page<CustomerFundTxnDO> page = txnMapper.selectPage(customerId, accountId, pageNo, pageSize);
            return PageResult.of(page.getTotal(), page.getRecords());
        }
        LambdaQueryWrapper<CustomerFundTxnDO> qw = new LambdaQueryWrapper<CustomerFundTxnDO>()
                .eq(customerId != null, CustomerFundTxnDO::getCustomerId, customerId)
                .eq(accountId != null, CustomerFundTxnDO::getAccountId, accountId)
                .orderByDesc(CustomerFundTxnDO::getId);
        if (!scope.isAllOrg()) {
            String safeOrg = scope.getOrgCode().replace("'", "");
            String ownerCond = scope.isSelfOnly() && scope.getUserId() != null
                    ? " AND owner_user_id = " + scope.getUserId() : "";
            qw.inSql(CustomerFundTxnDO::getCustomerId,
                    "SELECT id FROM customer WHERE deleted = 0 AND org_code = '" + safeOrg + "'" + ownerCond);
        }
        if (scope.isBookRestricted()) {
            String books = scope.getAllowedBookCodes().stream()
                    .map(b -> "'" + b.replace("'", "") + "'").collect(Collectors.joining(","));
            qw.inSql(CustomerFundTxnDO::getAccountId,
                    "SELECT id FROM customer_fund_account WHERE deleted = 0 AND book_code IN (" + books + ")");
        }
        Page<CustomerFundTxnDO> page = txnMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public void updateAccountStatus(Long accountId, Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new ServiceException(400, "资金账户状态只能为 0（正常）或 1（冻结）");
        }
        CustomerFundAccountDO acc = accountMapper.selectById(accountId);
        if (acc == null) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception("资金账户不存在");
        }
        CustomerDO customer = checkAccountScope(acc);
        if (status == 0) {
            if (customer == null) {
                throw ErrorCodeConstants.CUSTOMER_NOT_EXISTS.exception();
            }
            if (Integer.valueOf(1).equals(customer.getStatus())) {
                throw ErrorCodeConstants.CUSTOMER_FROZEN.exception("客户仍处于冻结状态，请先解冻客户");
            }
        }
        customerManager.updateFundAccountStatusAtomically(accountId, status, getUsernameOrSystem());
    }

    private CustomerFundAccountDO requireActiveAccountForManualOp(Long accountId) {
        CustomerFundAccountDO acc = accountMapper.selectById(accountId);
        if (acc == null || acc.getStatus() != 0) {
            throw ErrorCodeConstants.FUND_ACCOUNT_NOT_EXISTS.exception();
        }
        checkAccountScope(acc);
        return acc;
    }

    private CustomerDO checkAccountScope(CustomerFundAccountDO acc) {
        CustomerDO customer = customerMapper.selectById(acc.getCustomerId());
        if (customer != null) {
            dataScopeService.checkOrgAndOwner(customer.getOrgCode(), customer.getOwnerUserId());
        }
        if (StringUtils.hasText(acc.getBookCode())) {
            dataScopeService.checkBook(acc.getBookCode());
        }
        return customer;
    }

    private String nextTxnNo() {
        String key = serialService.dateKey("FT");
        return key + serialService.nextFormatted(key, 8);
    }

    private static long nonNull(Long val) {
        return val == null ? 0L : val;
    }
}
