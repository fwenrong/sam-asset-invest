package com.sam.invest.settlement.service.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.port.BankCardVerifyPort;
import com.sam.invest.customer.port.CustomerFundGatewayPort;
import com.sam.invest.customer.service.CustomerFundAccountService;
import com.sam.invest.settlement.controller.gateway.vo.BankGatewayChannelSaveReqVO;
import com.sam.invest.settlement.dal.dataobject.BankCardVerifyLogDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import com.sam.invest.settlement.dal.dataobject.SettlementBillDO;
import com.sam.invest.settlement.dal.mysql.BankCardVerifyLogMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayChannelMapper;
import com.sam.invest.settlement.dal.mysql.BankGatewayTxnMapper;
import com.sam.invest.settlement.gateway.BankGatewayAdapter;
import com.sam.invest.settlement.gateway.GatewayCryptoUtil;
import com.sam.invest.settlement.gateway.SamGatewayProperties;
import com.sam.invest.settlement.service.SettlementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.sam.invest.system.util.SecurityUtils.getUsernameOrSystem;

/**
 * 多银行资金网关核心实现：
 * <ul>
 *   <li>支持按显式指定通道或银行路由选择（MOCK / OFFLINE_FLOW / HTTP_REST 招行/工行/支付宝）</li>
 *   <li>二阶段状态机（PROCESSING -> HMAC验签Webhook/主动查证/流水对账核销 -> COMPLETED 或 BOUNCED 退票回退）</li>
 *   <li>客户银行卡四要素实名认证审计与外部充提网关联动</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankGatewayServiceImpl implements BankGatewayService, BankCardVerifyPort, CustomerFundGatewayPort {

    private static final String SANDBOX_MOCK_HMAC_KEY = "SAM-MOCK-WEBHOOK-SECRET";

    private final BankGatewayChannelMapper channelMapper;
    private final BankGatewayTxnMapper gatewayTxnMapper;
    private final BankCardVerifyLogMapper verifyLogMapper;
    private final CustomerMapper customerMapper;
    private final SerialService serialService;
    private final SamGatewayProperties properties;
    private final List<BankGatewayAdapter> adapters;
    private final JsonMapper jsonMapper;
    private final ObjectProvider<SettlementService> settlementServiceProvider;
    private final ObjectProvider<CustomerFundAccountService> fundAccountServiceProvider;

    @Override
    public List<BankGatewayChannelDO> listChannels() {
        return channelMapper.selectAllOrdered();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BankGatewayChannelDO updateChannel(BankGatewayChannelSaveReqVO reqVO) {
        BankGatewayChannelDO exists = channelMapper.selectByChannelCode(reqVO.getChannelCode());
        if (exists == null) {
            throw new ServiceException(404, "网关通道不存在：" + reqVO.getChannelCode());
        }
        String op = getUsernameOrSystem();
        channelMapper.update(null, new LambdaUpdateWrapper<BankGatewayChannelDO>()
                .eq(BankGatewayChannelDO::getId, exists.getId())
                .set(reqVO.getEnabled() != null, BankGatewayChannelDO::getEnabled, reqVO.getEnabled())
                .set(reqVO.getAsyncMode() != null, BankGatewayChannelDO::getAsyncMode, reqVO.getAsyncMode())
                .set(reqVO.getPriority() != null, BankGatewayChannelDO::getPriority, reqVO.getPriority())
                .set(reqVO.getEndpointUrl() != null, BankGatewayChannelDO::getEndpointUrl, reqVO.getEndpointUrl().trim())
                .set(reqVO.getMerchantId() != null, BankGatewayChannelDO::getMerchantId, reqVO.getMerchantId().trim())
                .set(reqVO.getRemark() != null, BankGatewayChannelDO::getRemark, reqVO.getRemark().trim())
                .set(BankGatewayChannelDO::getUpdater, op));
        return channelMapper.selectById(exists.getId());
    }

    @Override
    public PageResult<BankGatewayTxnDO> getTxnPage(String bizType, String status, String channelCode,
                                                   String keyword, int pageNo, int pageSize) {
        Page<BankGatewayTxnDO> page = gatewayTxnMapper.selectPage(new Page<>(pageNo, pageSize),
                new LambdaQueryWrapper<BankGatewayTxnDO>()
                        .eq(StringUtils.hasText(bizType), BankGatewayTxnDO::getBizType, bizType)
                        .eq(StringUtils.hasText(status), BankGatewayTxnDO::getStatus, status)
                        .eq(StringUtils.hasText(channelCode), BankGatewayTxnDO::getChannelCode, channelCode)
                        .and(StringUtils.hasText(keyword), w -> w
                                .like(BankGatewayTxnDO::getGatewayTxnNo, keyword)
                                .or().like(BankGatewayTxnDO::getRefNo, keyword)
                                .or().like(BankGatewayTxnDO::getProviderTxnNo, keyword)
                                .or().like(BankGatewayTxnDO::getCustomerName, keyword))
                        .orderByDesc(BankGatewayTxnDO::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    @Override
    public List<BankCardVerifyLogDO> listVerifyLogs(Long fundAccountId, int limit) {
        return verifyLogMapper.selectRecentByAccountId(fundAccountId, limit);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public GatewaySubmitOutcome submitBillOrder(SettlementBillDO bill, String bizType, String channelCode, String remark) {
        BankGatewayChannelDO channel = resolveChannel(channelCode, bizType, bill.getBankName());
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());

        BankGatewayTxnDO txn = new BankGatewayTxnDO();
        txn.setGatewayTxnNo(nextGatewayTxnNo());
        txn.setBizType(bizType);
        txn.setRefId(bill.getId());
        txn.setRefNo(bill.getBillNo());
        txn.setCustomerId(bill.getCustomerId());
        txn.setCustomerName(bill.getCustomerName());
        txn.setChannelCode(channel.getChannelCode());
        txn.setAmount(bill.getAmount());
        txn.setBankName(bill.getBankName());
        txn.setBankAccountNo(bill.getBankAccountNo());
        txn.setOurAccountNo(bill.getChannelAccountNo());
        txn.setStatus("PROCESSING");
        txn.setNotifyCount(0);
        txn.setSubmittedTime(LocalDateTime.now());
        txn.setRemark(remark);
        txn.setCreator(getUsernameOrSystem());
        txn.setUpdater(getUsernameOrSystem());

        CustomerDO customer = bill.getCustomerId() != null ? customerMapper.selectById(bill.getCustomerId()) : null;
        BankGatewayAdapter.GatewaySubmitResult res = adapter.submitTransfer(
                new BankGatewayAdapter.GatewaySubmitRequest(channel, txn, customer != null ? customer.getCertNo() : null));
        txn.setProviderTxnNo(res.providerTxnNo());
        txn.setRequestPayload(truncate(res.rawPayload(), 1500));

        if (!res.accepted() || "REJECTED".equals(res.resultStatus())) {
            txn.setStatus("FAILED");
            txn.setFailReason(res.failReason());
            txn.setSettledTime(LocalDateTime.now());
            gatewayTxnMapper.insert(txn);
            throw new ServiceException(400, "通道受理失败：" + (StringUtils.hasText(res.failReason()) ? res.failReason() : "通道拒绝"));
        }

        boolean async = !"FINAL_SUCCESS".equals(res.resultStatus());
        if (!async) {
            txn.setStatus("SUCCESS");
            txn.setSettledTime(LocalDateTime.now());
        }
        gatewayTxnMapper.insert(txn);

        return new GatewaySubmitOutcome(
                channel.getChannelCode(),
                channel.getChannelName(),
                txn.getGatewayTxnNo(),
                txn.getProviderTxnNo(),
                async,
                async ? "已提交资金网关受理中（" + channel.getChannelName() + "），等待异步回调或流水核销" : "通道即时划款成功"
        );
    }

    @Override
    public CapitalTransferResult findByClientReqId(String clientReqId) {
        if (!StringUtils.hasText(clientReqId)) {
            return null;
        }
        BankGatewayTxnDO dup = gatewayTxnMapper.selectByClientReqId(clientReqId.trim());
        if (dup == null) {
            return null;
        }
        boolean isAsync = "PROCESSING".equals(dup.getStatus());
        return new CapitalTransferResult(true, isAsync, true, dup.getChannelCode(),
                dup.getGatewayTxnNo(), dup.getProviderTxnNo(), "幂等重放既有资金网关请求");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CapitalTransferResult submitCustomerCapital(CapitalTransferRequest req) {
        CapitalTransferResult existing = findByClientReqId(req.clientReqId());
        if (existing != null) {
            return existing;
        }

        String bizTag = "CUSTOMER_RECHARGE".equals(req.bizType()) ? "RECHARGE" : "WITHDRAW";
        BankGatewayChannelDO channel = resolveChannel(req.channelCode(), bizTag, req.bankName());
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());

        BankGatewayTxnDO txn = new BankGatewayTxnDO();
        txn.setGatewayTxnNo(nextGatewayTxnNo());
        txn.setClientReqId(StringUtils.hasText(req.clientReqId()) ? req.clientReqId().trim() : null);
        txn.setBizType(req.bizType());
        txn.setRefId(req.fundAccountId());
        txn.setRefNo(req.accountNo());
        txn.setCustomerId(req.customerId());
        txn.setCustomerName(req.customerName());
        txn.setFundAccountId(req.fundAccountId());
        txn.setChannelCode(channel.getChannelCode());
        txn.setAmount(req.amountFen());
        txn.setBankName(req.bankName());
        txn.setBankAccountNo(req.bankAccountNo());
        txn.setStatus("PROCESSING");
        txn.setNotifyCount(0);
        txn.setSubmittedTime(LocalDateTime.now());
        txn.setRemark(req.remark());
        txn.setCreator(getUsernameOrSystem());
        txn.setUpdater(getUsernameOrSystem());

        CustomerDO customer = req.customerId() != null ? customerMapper.selectById(req.customerId()) : null;
        BankGatewayAdapter.GatewaySubmitResult res = adapter.submitTransfer(
                new BankGatewayAdapter.GatewaySubmitRequest(channel, txn, customer != null ? customer.getCertNo() : null));
        txn.setProviderTxnNo(res.providerTxnNo());
        txn.setRequestPayload(truncate(res.rawPayload(), 1500));

        if (!res.accepted() || "REJECTED".equals(res.resultStatus())) {
            txn.setStatus("FAILED");
            txn.setFailReason(res.failReason());
            txn.setSettledTime(LocalDateTime.now());
            safeInsertGatewayTxn(txn);
            throw new ServiceException(400, "通道受理失败：" + (StringUtils.hasText(res.failReason()) ? res.failReason() : "通道拒绝"));
        }

        boolean async = !"FINAL_SUCCESS".equals(res.resultStatus());
        if (!async) {
            txn.setStatus("SUCCESS");
            txn.setSettledTime(LocalDateTime.now());
        }
        BankGatewayTxnDO inserted = safeInsertGatewayTxn(txn);
        if (!Objects.equals(inserted.getGatewayTxnNo(), txn.getGatewayTxnNo())) {
            boolean dupAsync = "PROCESSING".equals(inserted.getStatus());
            return new CapitalTransferResult(true, dupAsync, true, inserted.getChannelCode(),
                    inserted.getGatewayTxnNo(), inserted.getProviderTxnNo(), "并发幂等返回");
        }
        return new CapitalTransferResult(
                true,
                async,
                false,
                channel.getChannelCode(),
                txn.getGatewayTxnNo(),
                txn.getProviderTxnNo(),
                async ? "已提交资金网关异步受理中（" + channel.getChannelName() + "）" : "通道即时确认完成"
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VerifyResult verifyFourFactor(VerifyRequest req) {
        BankGatewayChannelDO channel = resolveChannel(req.channelCode(), "VERIFY4", req.bankName());
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());

        BankGatewayAdapter.FourFactorResult res = adapter.verifyFourFactor(new BankGatewayAdapter.FourFactorRequest(
                channel, req.accountName(), req.idType(), req.idNo(),
                req.bankName(), req.bankAccountNo(), req.mobile()
        ));

        String yzKey = serialService.dateKey("YZ");
        String verifyNo = yzKey + serialService.nextFormatted(yzKey, 8);

        BankCardVerifyLogDO logRow = new BankCardVerifyLogDO();
        logRow.setVerifyNo(verifyNo);
        logRow.setCustomerId(req.customerId());
        logRow.setFundAccountId(req.fundAccountId());
        logRow.setChannelCode(channel.getChannelCode());
        logRow.setAccountName(StringUtils.hasText(req.accountName()) ? req.accountName() : "");
        logRow.setIdNoMasked(GatewayCryptoUtil.maskIdNo(req.idNo()));
        logRow.setBankAccountMasked(GatewayCryptoUtil.maskBankCard(req.bankAccountNo()));
        logRow.setMobileMasked(GatewayCryptoUtil.maskMobile(req.mobile()));
        logRow.setStatus(res.passed() ? 1 : 2);
        logRow.setFailReason(res.failReason());
        logRow.setProviderTraceNo(res.traceNo());
        logRow.setVerifyTime(LocalDateTime.now());
        logRow.setCreator(getUsernameOrSystem());
        logRow.setUpdater(getUsernameOrSystem());
        verifyLogMapper.insert(logRow);

        return new VerifyResult(res.passed(), channel.getChannelCode(), res.traceNo(), res.failReason(), verifyNo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> handleWebhookCallback(String channelCode, String timestamp, String signature, String rawBody) {
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(channelCode);
        if (channel == null || !Integer.valueOf(1).equals(channel.getEnabled())) {
            throw new ServiceException(404, "未找到已启用的网关通道：" + channelCode);
        }
        verifyWebhookSecurity(channel, timestamp, signature, rawBody);

        JsonNode root;
        try {
            root = jsonMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new ServiceException(400, "Webhook 请求体 JSON 格式错误");
        }
        String gatewayTxnNo = root.path("gatewayTxnNo").asString("");
        String providerTxnNo = root.path("providerTxnNo").asString("");
        String status = root.path("status").asString("");
        String failReason = root.path("failReason").asString("");
        return applyTerminalOutcome(gatewayTxnNo, providerTxnNo, status, failReason, rawBody, "WEBHOOK:" + channelCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> manualTriggerCallback(String gatewayTxnNo, String targetStatus, String failReason) {
        BankGatewayTxnDO txn = gatewayTxnMapper.selectByGatewayTxnNo(gatewayTxnNo);
        if (txn == null) {
            throw new ServiceException(404, "网关流水不存在：" + gatewayTxnNo);
        }
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(txn.getChannelCode());
        if (channel != null && "HTTP_REST".equals(channel.getProviderType())) {
            throw new ServiceException(400, "外部 HTTP 直联通道不可手工模拟回调，请走真实签名 Webhook 或主动查证");
        }
        String op = getUsernameOrSystem();
        String payload = "{\"manualSimulation\":true,\"operator\":\"" + op + "\",\"status\":\"" + targetStatus + "\"}";
        return applyTerminalOutcome(gatewayTxnNo, txn.getProviderTxnNo(), targetStatus, failReason, payload, "MANUAL_SIM:" + op);
    }

    @Override
    public Map<String, Object> pollProcessingTransactions(String channelCode, int limit) {
        List<BankGatewayTxnDO> list = gatewayTxnMapper.selectProcessingBatch(channelCode, limit <= 0 ? 50 : limit);
        int polled = 0;
        int settledSuccess = 0;
        int settledBounced = 0;
        int stillProcessing = 0;
        int failed = 0;

        for (BankGatewayTxnDO txn : list) {
            polled++;
            try {
                BankGatewayChannelDO channel = channelMapper.selectByChannelCode(txn.getChannelCode());
                if (channel == null || !Integer.valueOf(1).equals(channel.getEnabled())) {
                    stillProcessing++;
                    continue;
                }
                BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
                BankGatewayAdapter.GatewayQueryResult q = adapter.queryStatus(channel, txn);
                String st = normalizeTerminalStatus(q.status());
                if ("PROCESSING".equals(st) || "UNKNOWN".equals(st)) {
                    stillProcessing++;
                    continue;
                }
                applyTerminalOutcome(txn.getGatewayTxnNo(), q.providerTxnNo(), st, q.failReason(),
                        q.rawPayload(), "ACTIVE_POLL");
                if ("SUCCESS".equals(st)) {
                    settledSuccess++;
                } else {
                    settledBounced++;
                }
            } catch (Exception ex) {
                failed++;
                log.warn("[pollProcessing] txn={} poll error: {}", txn.getGatewayTxnNo(), ex.getMessage());
            }
        }
        Map<String, Object> res = new HashMap<>();
        res.put("polled", polled);
        res.put("settledSuccess", settledSuccess);
        res.put("settledBounced", settledBounced);
        res.put("stillProcessing", stillProcessing);
        res.put("failed", failed);
        return res;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean settleMatchedBillGatewayTxn(Long billId, String bankTxnNo, String source) {
        if (billId == null) {
            return false;
        }
        BankGatewayTxnDO openTxn = gatewayTxnMapper.selectOne(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getRefId, billId)
                .in(BankGatewayTxnDO::getBizType, "BILL_PAYOUT", "BILL_WITHHOLD")
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .orderByDesc(BankGatewayTxnDO::getId)
                .last("LIMIT 1"));
        if (openTxn == null) {
            return false;
        }
        int updated = gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, openTxn.getId())
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .set(BankGatewayTxnDO::getStatus, "SUCCESS")
                .set(StringUtils.hasText(bankTxnNo), BankGatewayTxnDO::getProviderTxnNo, bankTxnNo)
                .set(BankGatewayTxnDO::getCallbackPayload, "{\"matchedByBankFlow\":\"" + source + "\"}")
                .set(BankGatewayTxnDO::getSettledTime, LocalDateTime.now())
                .set(BankGatewayTxnDO::getUpdater, source));
        return updated > 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean tryMatchBankStatementForGatewayTxn(String summaryOrTxnNo, Long bankAmountFen, String bankTxnNo) {
        if (!StringUtils.hasText(summaryOrTxnNo) || bankAmountFen == null) {
            return false;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("GW\\d{14}").matcher(summaryOrTxnNo);
        if (!m.find()) {
            return false;
        }
        BankGatewayTxnDO txn = gatewayTxnMapper.selectByGatewayTxnNo(m.group());
        if (txn == null || !"PROCESSING".equals(txn.getStatus())
                || (!"CUSTOMER_RECHARGE".equals(txn.getBizType()) && !"CUSTOMER_WITHDRAW".equals(txn.getBizType()))) {
            return false;
        }
        if (!Objects.equals(txn.getAmount(), bankAmountFen)) {
            return false;
        }
        applyTerminalOutcome(txn.getGatewayTxnNo(), bankTxnNo, "SUCCESS", null,
                "{\"matchedByReconcileCsv\":\"" + bankTxnNo + "\"}", "BANK_RECONCILE");
        return true;
    }

    private Map<String, Object> applyTerminalOutcome(String gatewayTxnNo, String providerTxnNo, String targetStatus,
                                                     String failReason, String payload, String source) {
        BankGatewayTxnDO txn = StringUtils.hasText(gatewayTxnNo)
                ? gatewayTxnMapper.selectByGatewayTxnNo(gatewayTxnNo.trim())
                : (StringUtils.hasText(providerTxnNo) ? gatewayTxnMapper.selectByProviderTxnNo(providerTxnNo.trim()) : null);
        if (txn == null) {
            throw new ServiceException(404, "未找到匹配的网关流水：" + (gatewayTxnNo != null ? gatewayTxnNo : providerTxnNo));
        }
        if (!"PROCESSING".equals(txn.getStatus())) {
            gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                    .eq(BankGatewayTxnDO::getId, txn.getId())
                    .set(BankGatewayTxnDO::getNotifyCount, (txn.getNotifyCount() == null ? 0 : txn.getNotifyCount()) + 1));
            Map<String, Object> idem = new HashMap<>();
            idem.put("idempotent", true);
            idem.put("gatewayTxnNo", txn.getGatewayTxnNo());
            idem.put("status", txn.getStatus());
            idem.put("bizType", txn.getBizType());
            return idem;
        }

        String finalStatus = normalizeTerminalStatus(targetStatus);
        if (!"SUCCESS".equals(finalStatus) && !"BOUNCED".equals(finalStatus) && !"FAILED".equals(finalStatus)) {
            throw new ServiceException(400, "非法回调状态：" + targetStatus);
        }

        String finalReason = "SUCCESS".equals(finalStatus) ? null
                : (StringUtils.hasText(failReason) ? failReason.trim() : "银行通道退票或交易失败");
        LocalDateTime now = LocalDateTime.now();

        int updated = gatewayTxnMapper.update(null, new LambdaUpdateWrapper<BankGatewayTxnDO>()
                .eq(BankGatewayTxnDO::getId, txn.getId())
                .eq(BankGatewayTxnDO::getStatus, "PROCESSING")
                .set(BankGatewayTxnDO::getStatus, finalStatus)
                .set(StringUtils.hasText(providerTxnNo), BankGatewayTxnDO::getProviderTxnNo, providerTxnNo)
                .set(BankGatewayTxnDO::getFailReason, finalReason)
                .set(BankGatewayTxnDO::getCallbackPayload, truncate(payload, 2000))
                .set(BankGatewayTxnDO::getNotifyCount, (txn.getNotifyCount() == null ? 0 : txn.getNotifyCount()) + 1)
                .set(BankGatewayTxnDO::getSettledTime, now)
                .set(BankGatewayTxnDO::getUpdater, source));
        if (updated == 0) {
            throw new ServiceException(409, "网关流水状态并发变更，请刷新重试");
        }

        boolean success = "SUCCESS".equals(finalStatus);
        if ("BILL_PAYOUT".equals(txn.getBizType()) || "BILL_WITHHOLD".equals(txn.getBizType())) {
            SettlementService settleSvc = settlementServiceProvider.getObject();
            if (success) {
                String pNo = StringUtils.hasText(providerTxnNo) ? providerTxnNo : txn.getGatewayTxnNo();
                settleSvc.completeBillFromGateway(txn.getRefId(), pNo, source);
            } else {
                settleSvc.bounceBillFromGateway(txn.getRefId(), finalReason);
            }
        } else if ("CUSTOMER_RECHARGE".equals(txn.getBizType()) || "CUSTOMER_WITHDRAW".equals(txn.getBizType())) {
            fundAccountServiceProvider.getObject().settleAsyncCapitalOrder(
                    txn.getBizType(),
                    txn.getFundAccountId(),
                    txn.getAmount(),
                    txn.getGatewayTxnNo(),
                    txn.getChannelCode(),
                    success,
                    finalReason
            );
        }

        Map<String, Object> result = new HashMap<>();
        result.put("idempotent", false);
        result.put("gatewayTxnNo", txn.getGatewayTxnNo());
        result.put("status", finalStatus);
        result.put("bizType", txn.getBizType());
        result.put("refNo", txn.getRefNo());
        result.put("failReason", finalReason);
        return result;
    }

    private void verifyWebhookSecurity(BankGatewayChannelDO channel, String timestamp, String signature, String rawBody) {
        long maxSkew = Math.max(30L, properties.getWebhookMaxSkewSeconds());
        long tsEpoch;
        try {
            tsEpoch = Long.parseLong(timestamp != null ? timestamp.trim() : "");
        } catch (Exception ex) {
            throw new ServiceException(401, "缺少或非法的 X-Sam-Timestamp 回调时间戳");
        }
        long nowEpoch = Instant.now().getEpochSecond();
        if (Math.abs(nowEpoch - tsEpoch) > maxSkew) {
            throw new ServiceException(401, "Webhook 时间戳超出防重放窗口");
        }

        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channel.getChannelCode());
        String secret = cfg != null && StringUtils.hasText(cfg.getWebhookSecret()) ? cfg.getWebhookSecret().trim() : null;
        if (!StringUtils.hasText(secret)) {
            if ("MOCK".equals(channel.getProviderType()) || "OFFLINE_FLOW".equals(channel.getProviderType())) {
                secret = SANDBOX_MOCK_HMAC_KEY;
            } else {
                throw new ServiceException(401, "外部网关通道未配置验签密钥，禁止未授权回调");
            }
        }
        if (!GatewayCryptoUtil.verifyHmacSha256(secret, timestamp, rawBody, signature)) {
            throw new ServiceException(401, "Webhook HMAC-SHA256 签名校验失败");
        }
    }

    private BankGatewayChannelDO resolveChannel(String requestedCode, String bizTag, String bankName) {
        if (StringUtils.hasText(requestedCode)) {
            BankGatewayChannelDO explicit = channelMapper.selectByChannelCode(requestedCode.trim());
            if (explicit == null) {
                throw new ServiceException(404, "指定的资金网关通道不存在：" + requestedCode);
            }
            if (!Integer.valueOf(1).equals(explicit.getEnabled())) {
                throw new ServiceException(400, "资金网关通道已停用：" + explicit.getChannelName());
            }
            return explicit;
        }
        String defaultCode = properties.getDefaultChannel();
        if (StringUtils.hasText(defaultCode)) {
            BankGatewayChannelDO def = channelMapper.selectByChannelCode(defaultCode.trim());
            if (def != null && Integer.valueOf(1).equals(def.getEnabled()) && supportsBiz(def, bizTag)) {
                return def;
            }
        }
        List<BankGatewayChannelDO> enabled = channelMapper.selectEnabledOrdered();
        for (BankGatewayChannelDO ch : enabled) {
            if (supportsBiz(ch, bizTag)) {
                return ch;
            }
        }
        throw new ServiceException(400, "未找到可用的资金网关通道（业务类型=" + bizTag + "）");
    }

    private static boolean supportsBiz(BankGatewayChannelDO ch, String bizTag) {
        if (!StringUtils.hasText(ch.getSupportBiz()) || "ALL".equalsIgnoreCase(ch.getSupportBiz())) {
            return true;
        }
        return ch.getSupportBiz().toUpperCase().contains(bizTag.toUpperCase());
    }

    private BankGatewayAdapter resolveAdapter(String providerType) {
        return adapters.stream()
                .filter(a -> providerType.equalsIgnoreCase(a.providerType()))
                .findFirst()
                .orElseThrow(() -> new ServiceException(500, "缺少通道适配器实现：" + providerType));
    }

    private BankGatewayTxnDO safeInsertGatewayTxn(BankGatewayTxnDO txn) {
        try {
            gatewayTxnMapper.insert(txn);
            return txn;
        } catch (DuplicateKeyException ex) {
            if (StringUtils.hasText(txn.getClientReqId())) {
                BankGatewayTxnDO existing = gatewayTxnMapper.selectByClientReqId(txn.getClientReqId());
                if (existing != null) {
                    return existing;
                }
            }
            throw ex;
        }
    }

    private String nextGatewayTxnNo() {
        String key = serialService.dateKey("GW");
        return key + serialService.nextFormatted(key, 8);
    }

    private static String normalizeTerminalStatus(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "PROCESSING";
        }
        return switch (raw.trim().toUpperCase()) {
            case "SUCCESS", "ARRIVED", "COMPLETED", "OK" -> "SUCCESS";
            case "BOUNCED", "RETURNED", "REFUND", "REFUNDED" -> "BOUNCED";
            case "FAILED", "FAIL", "REJECTED", "ERROR" -> "FAILED";
            case "PROCESSING", "PENDING", "ACCEPTED" -> "PROCESSING";
            default -> raw.trim().toUpperCase();
        };
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
