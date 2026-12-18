package com.sam.invest.settlement.service.gateway;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.PageResult;
import com.sam.invest.common.realtime.RealtimeEventCmd;
import com.sam.invest.common.sequence.SerialService;
import com.sam.invest.customer.dal.dataobject.CustomerDO;
import com.sam.invest.customer.dal.mysql.CustomerMapper;
import com.sam.invest.customer.port.BankCardVerifyPort;
import com.sam.invest.customer.port.CustomerFundGatewayPort;
import com.sam.invest.settlement.controller.flow.vo.BankReconcileImportReqVO;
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
import com.sam.invest.settlement.service.BankReconcileService;
import com.sam.invest.settlement.service.manager.BankGatewayManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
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
    private final ObjectProvider<BankReconcileService> reconcileServiceProvider;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final BankGatewayManager bankGatewayManager;

    @Override
    public List<BankGatewayChannelDO> listChannels() {
        return channelMapper.selectAllOrdered();
    }

    @Override
    public BankGatewayChannelDO updateChannel(BankGatewayChannelSaveReqVO reqVO) {
        BankGatewayChannelDO exists = channelMapper.selectByChannelCode(reqVO.getChannelCode());
        if (exists == null) {
            throw new ServiceException(404, "网关通道不存在：" + reqVO.getChannelCode());
        }
        return bankGatewayManager.updateChannelAtomically(exists.getId(), reqVO, getUsernameOrSystem());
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
    public GatewaySubmitOutcome submitBillOrder(SettlementBillDO bill, String bizType, String channelCode, String remark) {
        BankGatewayChannelDO channel = resolveChannel(channelCode, bizType, bill.getBankName());
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
        adapter.validateSubmission(channel);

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

        if (adapter.isExternalHttpProtocol()) {
            txn.setStatus("PREPARED");
            bankGatewayManager.insertBillGatewayTxnAtomically(txn);
            return new GatewaySubmitOutcome(channel.getChannelCode(), channel.getChannelName(),
                    txn.getGatewayTxnNo(), null, true, "资金指令已保存，等待通道发送");
        }

        CustomerDO customer = bill.getCustomerId() != null ? customerMapper.selectById(bill.getCustomerId()) : null;
        BankGatewayAdapter.GatewaySubmitResult res = adapter.submitTransfer(
                new BankGatewayAdapter.GatewaySubmitRequest(channel, txn, customer != null ? customer.getCertNo() : null));
        txn.setProviderTxnNo(res.providerTxnNo());
        txn.setRequestPayload(truncate(res.rawPayload(), 1500));

        if (!res.accepted() || "REJECTED".equals(res.resultStatus())) {
            throw new ServiceException(400, "通道受理失败：" + (StringUtils.hasText(res.failReason()) ? res.failReason() : "通道拒绝"));
        }

        boolean async = !"FINAL_SUCCESS".equals(res.resultStatus());
        if (!async) {
            txn.setStatus("SUCCESS");
            txn.setSettledTime(LocalDateTime.now());
        }
        bankGatewayManager.insertBillGatewayTxnAtomically(txn);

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
    public CapitalTransferResult findByClientReqId(String clientReqId, String bizType, Long accountId, Long amountFen) {
        if (!StringUtils.hasText(clientReqId)) {
            return null;
        }
        BankGatewayTxnDO dup = gatewayTxnMapper.selectByClientReqId(clientReqId.trim());
        if (dup == null) {
            return null;
        }
        return replayCapital(dup, bizType, accountId, amountFen);
    }

    private CapitalTransferResult replayCapital(BankGatewayTxnDO txn, String bizType, Long accountId, Long amountFen) {
        if (!Objects.equals(txn.getBizType(), bizType) || !Objects.equals(txn.getFundAccountId(), accountId)
                || !Objects.equals(txn.getAmount(), amountFen)) {
            throw new ServiceException(409, "资金幂等键已用于其他指令");
        }
        boolean isAsync = "PROCESSING".equals(txn.getStatus()) || "PREPARED".equals(txn.getStatus());
        return new CapitalTransferResult(isAsync || "SUCCESS".equals(txn.getStatus()), isAsync, true,
                txn.getChannelCode(), txn.getGatewayTxnNo(), txn.getProviderTxnNo(), txn.getFailReason());
    }

    @Override
    public boolean requiresVerifiedCardForWithdraw(String requestedChannelCode, String bankName) {
        BankGatewayChannelDO channel = resolveChannel(requestedChannelCode, "WITHDRAW", bankName);
        return !"mock".equalsIgnoreCase(channel.getChannelCode()) || Integer.valueOf(1).equals(channel.getAsyncMode());
    }

    @Override
    public CapitalTransferResult submitCustomerCapital(CapitalTransferRequest req) {
        CapitalTransferResult existing = findByClientReqId(req.clientReqId(), req.bizType(), req.fundAccountId(), req.amountFen());
        if (existing != null) {
            return existing;
        }

        String bizTag = "CUSTOMER_RECHARGE".equals(req.bizType()) ? "RECHARGE" : "WITHDRAW";
        BankGatewayChannelDO channel = resolveChannel(req.channelCode(), bizTag, req.bankName());
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
        adapter.validateSubmission(channel);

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

        if (adapter.isExternalHttpProtocol()) {
            if (txn.getClientReqId() == null) {
                throw new ServiceException(400, "外部资金指令必须携带客户端幂等键");
            }
            txn.setStatus("PREPARED");
            BankGatewayTxnDO inserted = bankGatewayManager.safeInsertGatewayTxnAtomically(txn);
            if (inserted != txn) {
                return replayCapital(inserted, req.bizType(), req.fundAccountId(), req.amountFen());
            }
            return new CapitalTransferResult(true, true, false, channel.getChannelCode(),
                    txn.getGatewayTxnNo(), null, "资金指令已保存，等待通道发送");
        }

        CustomerDO customer = req.customerId() != null ? customerMapper.selectById(req.customerId()) : null;
        BankGatewayAdapter.GatewaySubmitResult res = adapter.submitTransfer(
                new BankGatewayAdapter.GatewaySubmitRequest(channel, txn, customer != null ? customer.getCertNo() : null));
        txn.setProviderTxnNo(res.providerTxnNo());
        txn.setRequestPayload(truncate(res.rawPayload(), 1500));

        if (!res.accepted() || "REJECTED".equals(res.resultStatus())) {
            throw new ServiceException(400, "通道受理失败：" + (StringUtils.hasText(res.failReason()) ? res.failReason() : "通道拒绝"));
        }

        boolean async = !"FINAL_SUCCESS".equals(res.resultStatus());
        if (!async) {
            txn.setStatus("SUCCESS");
            txn.setSettledTime(LocalDateTime.now());
        }
        BankGatewayTxnDO inserted = bankGatewayManager.safeInsertGatewayTxnAtomically(txn);
        if (!Objects.equals(inserted.getGatewayTxnNo(), txn.getGatewayTxnNo())) {
            return replayCapital(inserted, req.bizType(), req.fundAccountId(), req.amountFen());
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

    @Scheduled(fixedDelayString = "${sam.gateway.recovery-delay-ms:15000}")
    public void recoverGatewayInstructions() {
        for (BankGatewayTxnDO txn : gatewayTxnMapper.selectPreparedBatch(5)) {
            try {
                BankGatewayChannelDO channel = channelMapper.selectByChannelCode(txn.getChannelCode());
                if (channel == null || !Integer.valueOf(1).equals(channel.getEnabled())
                        || !isExternalHttpProvider(channel.getProviderType())) {
                    log.warn("[gatewayDispatch] txn={} channel unavailable", txn.getGatewayTxnNo());
                    bankGatewayManager.touchPendingAtomically(txn.getId(), "PREPARED");
                    continue;
                }
                BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
                adapter.validateSubmission(channel);
                CustomerDO customer = txn.getCustomerId() == null ? null : customerMapper.selectById(txn.getCustomerId());
                if (bankGatewayManager.claimPreparedAtomically(txn.getId()) == 0) {
                    continue;
                }
                BankGatewayAdapter.GatewaySubmitResult response = adapter.submitTransfer(
                        new BankGatewayAdapter.GatewaySubmitRequest(channel, txn, customer == null ? null : customer.getCertNo()));
                if (!response.accepted() || "REJECTED".equals(response.resultStatus())
                        || "FINAL_SUCCESS".equals(response.resultStatus())) {
                    String terminal = response.accepted() && "FINAL_SUCCESS".equals(response.resultStatus()) ? "SUCCESS" : "FAILED";
                    Map<String, Object> outcome = bankGatewayManager.applyTerminalOutcomeAtomically(
                            txn.getGatewayTxnNo(), response.providerTxnNo(), terminal,
                            response.failReason(), response.rawPayload(), "GATEWAY_SUBMIT");
                    publishOutcomeEventIfFresh(outcome);
                } else if (StringUtils.hasText(response.providerTxnNo())) {
                    bankGatewayManager.updateProviderTxnNoAtomically(txn.getId(), response.providerTxnNo());
                }
            } catch (Exception ex) {
                log.warn("[gatewayDispatch] txn={} needs status check ({})", txn.getGatewayTxnNo(),
                        ex.getClass().getSimpleName());
            }
        }
        pollProcessingTransactions(null, 5);
    }

    @Override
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
        bankGatewayManager.insertVerifyLogAtomically(logRow);

        return new VerifyResult(res.passed(), channel.getChannelCode(), res.traceNo(), res.failReason(), verifyNo);
    }

    @Override
    public Map<String, Object> handleWebhookCallback(String channelCode, String timestamp, String signature,
                                                     String nonce, String rawBody) {
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(channelCode);
        if (channel == null || !Integer.valueOf(1).equals(channel.getEnabled())) {
            throw new ServiceException(404, "未找到已启用的网关通道：" + channelCode);
        }
        String trimmed = rawBody == null ? "" : rawBody.trim();
        ParsedCallback parsed;
        if ("ALIPAY_ENT".equalsIgnoreCase(channel.getProviderType()) && !trimmed.startsWith("{")
                && !trimmed.startsWith("<") && trimmed.contains("=") && !StringUtils.hasText(signature)) {
            Map<String, String> formParams = parseFormParams(trimmed);
            verifyAlipayFormCallback(channel, formParams);
            parsed = extractAlipayFormCallback(formParams);
        } else {
            verifyWebhookSecurity(channel, timestamp, signature, nonce, rawBody);
            parsed = parseWebhookPayload(channel, trimmed);
        }
        Map<String, Object> res = bankGatewayManager.applyTerminalOutcomeAtomically(
                parsed.gatewayTxnNo(), parsed.providerTxnNo(), parsed.status(), parsed.failReason(),
                rawBody, "WEBHOOK:" + channelCode);
        publishOutcomeEventIfFresh(res);
        return res;
    }

    private record ParsedCallback(String gatewayTxnNo, String providerTxnNo, String status, String failReason) {
    }

    private ParsedCallback parseWebhookPayload(BankGatewayChannelDO channel, String trimmed) {
        if (trimmed.startsWith("<")) {
            String gwNo = firstNonEmpty(
                    GatewayCryptoUtil.extractXmlTag(trimmed, "YURREF"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "fSeqno"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "gatewayTxnNo"));
            String provNo = firstNonEmpty(
                    GatewayCryptoUtil.extractXmlTag(trimmed, "REQNBR"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "SerialNo"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "providerTxnNo"));
            String st = firstNonEmpty(
                    GatewayCryptoUtil.extractXmlTag(trimmed, "RTNFLG"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "Result"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "status"));
            if ("S".equalsIgnoreCase(st) || "7".equals(st)) {
                st = "SUCCESS";
            } else if ("B".equalsIgnoreCase(st) || "8".equals(st)) {
                st = "BOUNCED";
            } else if ("F".equalsIgnoreCase(st) || "6".equals(st)) {
                st = "FAILED";
            }
            String err = firstNonEmpty(
                    GatewayCryptoUtil.extractXmlTag(trimmed, "ERRMSG"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "RetMsg"),
                    GatewayCryptoUtil.extractXmlTag(trimmed, "failReason"));
            return new ParsedCallback(gwNo, provNo, st, err);
        }
        JsonNode root;
        try {
            root = jsonMapper.readTree(trimmed);
        } catch (Exception ex) {
            throw new ServiceException(400, "Webhook 请求体格式错误（期望 JSON 或 XML 报文）");
        }
        return new ParsedCallback(
                root.path("gatewayTxnNo").asString(""),
                root.path("providerTxnNo").asString(""),
                root.path("status").asString(""),
                root.path("failReason").asString(""));
    }

    private ParsedCallback extractAlipayFormCallback(Map<String, String> params) {
        String gwNo = firstNonEmpty(params.get("out_biz_no"), params.get("gatewayTxnNo"), "");
        String provNo = firstNonEmpty(params.get("order_id"), params.get("pay_fund_order_id"),
                params.get("providerTxnNo"));
        String rawSt = firstNonEmpty(params.get("status"), params.get("trade_status"), "");
        String st = switch (rawSt.toUpperCase()) {
            case "SUCCESS", "TRADE_SUCCESS", "TRADE_FINISHED" -> "SUCCESS";
            case "REFUND", "BOUNCED", "TRADE_CLOSED" -> "BOUNCED";
            case "FAIL", "FAILED" -> "FAILED";
            default -> rawSt;
        };
        String err = firstNonEmpty(params.get("fail_reason"), params.get("sub_msg"), "");
        return new ParsedCallback(gwNo, provNo, st, err);
    }

    private void verifyAlipayFormCallback(BankGatewayChannelDO channel, Map<String, String> params) {
        String notifyId = params.get("notify_id");
        if (StringUtils.hasText(notifyId)) {
            StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
            if (redis != null) {
                long maxSkew = Math.max(30L, properties.getWebhookMaxSkewSeconds());
                String key = "sam:gw:webhook:nonce:" + channel.getChannelCode() + ":" + notifyId.trim();
                Boolean accepted = redis.opsForValue().setIfAbsent(key, "1", java.time.Duration.ofSeconds(maxSkew));
                if (!Boolean.TRUE.equals(accepted)) {
                    throw new ServiceException(401, "支付宝回调 notify_id 重复，拒绝重放");
                }
            }
        }
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channel.getChannelCode());
        String sign = params.get("sign");
        String pubKey = cfg != null && StringUtils.hasText(cfg.getPublicKeyPem()) ? cfg.getPublicKeyPem().trim() : null;
        if (StringUtils.hasText(pubKey)) {
            if (!GatewayCryptoUtil.verifySortedParamsRsa2(pubKey, params, sign)) {
                throw new ServiceException(401, "支付宝 Form 回调 RSA2 签名校验失败");
            }
            return;
        }
        String secret = cfg != null && StringUtils.hasText(cfg.getWebhookSecret()) ? cfg.getWebhookSecret().trim() : null;
        if (!StringUtils.hasText(secret)) {
            throw new ServiceException(401, "支付宝通道未配置 RSA 公钥或验签密钥，禁止未授权回调");
        }
        String expected = GatewayCryptoUtil.hmacSha256Hex(secret, GatewayCryptoUtil.canonicalSortedQuery(params, false));
        if (!StringUtils.hasText(sign) || !expected.equalsIgnoreCase(sign.trim())) {
            throw new ServiceException(401, "支付宝 Form 回调签名校验失败");
        }
    }

    private static Map<String, String> parseFormParams(String body) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = java.net.URLDecoder.decode(pair.substring(0, eq), java.nio.charset.StandardCharsets.UTF_8);
                String v = java.net.URLDecoder.decode(pair.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                return v.trim();
            }
        }
        return "";
    }

    @Override
    public Map<String, Object> pullChannelStatements(String channelCode, java.time.LocalDate statementDate, String operator) {
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(channelCode);
        if (channel == null || !Integer.valueOf(1).equals(channel.getEnabled())) {
            throw new ServiceException(404, "未找到已启用的网关通道：" + channelCode);
        }
        java.time.LocalDate targetDate = statementDate != null ? statementDate : java.time.LocalDate.now();
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
        adapter.validateSubmission(channel);
        BankGatewayAdapter.StatementFetchResult fetched = adapter.fetchStatements(channel, targetDate);
        if (!fetched.supported()) {
            throw new ServiceException(400, fetched.message());
        }
        if (!StringUtils.hasText(fetched.rawContent())) {
            return Map.of("channelCode", channelCode, "statementDate", targetDate.toString(),
                    "importedRows", 0, "message", "外部通道当日无新增对账明细");
        }
        BankReconcileImportReqVO importReq = new BankReconcileImportReqVO();
        importReq.setStatementDate(targetDate);
        importReq.setCsvContent(fetched.rawContent());
        BankReconcileService reconcileService = reconcileServiceProvider.getObject();
        Map<String, Object> res = new HashMap<>(reconcileService.importAndReconcile(importReq, operator));
        res.put("channelCode", channelCode);
        res.put("source", "GATEWAY_PULL");
        return res;
    }

    @Override
    public Map<String, Object> inspectChannelReadiness(String channelCode) {
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(channelCode);
        if (channel == null) {
            throw new ServiceException(404, "网关通道不存在：" + channelCode);
        }
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channelCode);
        String endpoint = StringUtils.hasText(channel.getEndpointUrl()) ? channel.getEndpointUrl()
                : (cfg != null ? cfg.getEndpointUrl() : null);
        String signType = cfg != null && StringUtils.hasText(cfg.getSignType()) ? cfg.getSignType()
                : (StringUtils.hasText(channel.getSignType()) ? channel.getSignType() : "HMAC_SHA256");
        boolean adapterRegistered = adapters.stream().anyMatch(a -> channel.getProviderType().equalsIgnoreCase(a.providerType()));

        GatewayCryptoUtil.CertInspectResult keyStoreInfo = cfg != null
                ? GatewayCryptoUtil.inspectKeyStore(cfg.getKeyStorePath(), cfg.getKeyStorePassword(), cfg.getKeyStoreType())
                : new GatewayCryptoUtil.CertInspectResult(false, false, null, null, null, null, null);
        GatewayCryptoUtil.CertInspectResult trustStoreInfo = cfg != null
                ? GatewayCryptoUtil.inspectKeyStore(cfg.getTrustStorePath(), cfg.getTrustStorePassword(), cfg.getTrustStoreType())
                : new GatewayCryptoUtil.CertInspectResult(false, false, null, null, null, null, null);

        boolean endpointOk = StringUtils.hasText(endpoint) || !isExternalHttpProvider(channel.getProviderType());
        boolean certOk = (!keyStoreInfo.configured() || keyStoreInfo.valid())
                && (!trustStoreInfo.configured() || trustStoreInfo.valid());

        Map<String, Object> res = new HashMap<>();
        res.put("channelCode", channel.getChannelCode());
        res.put("providerType", channel.getProviderType());
        res.put("adapterRegistered", adapterRegistered);
        res.put("enabled", Integer.valueOf(1).equals(channel.getEnabled()));
        res.put("allowMock", properties.isAllowMock());
        res.put("signType", signType);
        res.put("endpointConfigured", StringUtils.hasText(endpoint));
        res.put("appIdConfigured", cfg != null && StringUtils.hasText(cfg.getAppId()));
        res.put("corpNoConfigured", cfg != null && StringUtils.hasText(cfg.getCorpNo()));
        res.put("hmacSecretConfigured", cfg != null && StringUtils.hasText(cfg.getWebhookSecret()));
        res.put("rsaPrivateKeyConfigured", cfg != null && StringUtils.hasText(cfg.getPrivateKeyPem()));
        res.put("rsaPublicKeyConfigured", cfg != null && StringUtils.hasText(cfg.getPublicKeyPem()));
        res.put("cipherKeyConfigured", cfg != null && StringUtils.hasText(cfg.getCipherKey()));
        res.put("keyStoreConfigured", keyStoreInfo.configured());
        res.put("keyStoreValid", keyStoreInfo.valid());
        res.put("keyStoreSubject", keyStoreInfo.subject());
        res.put("keyStoreExpiresAt", keyStoreInfo.expiresAt());
        res.put("keyStoreDaysRemaining", keyStoreInfo.daysRemaining());
        res.put("keyStoreError", keyStoreInfo.error());
        res.put("trustStoreConfigured", trustStoreInfo.configured());
        res.put("trustStoreValid", trustStoreInfo.valid());
        res.put("trustStoreSubject", trustStoreInfo.subject());
        res.put("trustStoreError", trustStoreInfo.error());
        res.put("protocolReady", adapterRegistered && endpointOk && certOk);
        return res;
    }

    @Override
    public Map<String, Object> probeChannelConnectivity(String channelCode) {
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(channelCode);
        if (channel == null) {
            throw new ServiceException(404, "网关通道不存在：" + channelCode);
        }
        Map<String, Object> readiness = inspectChannelReadiness(channelCode);
        BankGatewayAdapter adapter = resolveAdapter(channel.getProviderType());
        adapter.validateSubmission(channel);
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channelCode);
        boolean sslBuilt = false;
        if (cfg != null && (StringUtils.hasText(cfg.getKeyStorePath()) || StringUtils.hasText(cfg.getTrustStorePath()))) {
            GatewayCryptoUtil.buildSslContext(
                    cfg.getKeyStorePath(), cfg.getKeyStorePassword(), cfg.getKeyStoreType(),
                    cfg.getTrustStorePath(), cfg.getTrustStorePassword(), cfg.getTrustStoreType());
            sslBuilt = true;
        }
        readiness.put("sslContextInitialized", sslBuilt);
        readiness.put("submissionValidated", true);
        readiness.put("probedAt", LocalDateTime.now().toString());
        return readiness;
    }

    @Override
    public Map<String, Object> manualTriggerCallback(String gatewayTxnNo, String targetStatus, String failReason) {
        BankGatewayTxnDO txn = gatewayTxnMapper.selectByGatewayTxnNo(gatewayTxnNo);
        if (txn == null) {
            throw new ServiceException(404, "网关流水不存在：" + gatewayTxnNo);
        }
        BankGatewayChannelDO channel = channelMapper.selectByChannelCode(txn.getChannelCode());
        if (channel != null && isExternalHttpProvider(channel.getProviderType())) {
            throw new ServiceException(400, "外部 HTTP 直联通道不可手工模拟回调，请走真实签名 Webhook 或主动查证");
        }
        String op = getUsernameOrSystem();
        String payload = "{\"manualSimulation\":true,\"operator\":\"" + op + "\",\"status\":\"" + targetStatus + "\"}";
        Map<String, Object> res = bankGatewayManager.applyTerminalOutcomeAtomically(
                gatewayTxnNo, txn.getProviderTxnNo(), targetStatus, failReason, payload, "MANUAL_SIM:" + op);
        publishOutcomeEventIfFresh(res);
        return res;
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
                String st = BankGatewayManager.normalizeTerminalStatus(q.status());
                SamGatewayProperties.ChannelSecretConfig config = properties.getChannelConfig(txn.getChannelCode());
                if ("NOT_FOUND".equals(st) && adapter.isExternalHttpProtocol()
                        && config != null && config.isIdempotentSubmit()) {
                    LocalDateTime cutoff = LocalDateTime.now().minusSeconds(Math.max(30L, properties.getTimeoutSeconds() * 2L));
                    bankGatewayManager.resetStaleProcessingToPreparedAtomically(
                            txn.getId(), txn.getSubmittedTime(), cutoff);
                }
                if (!"SUCCESS".equals(st) && !"BOUNCED".equals(st) && !"FAILED".equals(st)) {
                    stillProcessing++;
                    continue;
                }
                Map<String, Object> outcome = bankGatewayManager.applyTerminalOutcomeAtomically(
                        txn.getGatewayTxnNo(), q.providerTxnNo(), st, q.failReason(), q.rawPayload(), "ACTIVE_POLL");
                publishOutcomeEventIfFresh(outcome);
                if (outcome == null || Boolean.TRUE.equals(outcome.get("idempotent"))) {
                    continue;
                }
                if ("SUCCESS".equals(st)) {
                    settledSuccess++;
                } else {
                    settledBounced++;
                }
            } catch (Exception ex) {
                failed++;
                log.warn("[pollProcessing] txn={} poll error: {}", txn.getGatewayTxnNo(), ex.getClass().getSimpleName());
            } finally {
                bankGatewayManager.touchPendingAtomically(txn.getId(), "PROCESSING");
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
    public long countUnsettledThrough(java.time.LocalDate bizDate) {
        return gatewayTxnMapper.selectCount(new LambdaQueryWrapper<BankGatewayTxnDO>()
                .in(BankGatewayTxnDO::getStatus, "PREPARED", "PROCESSING")
                .lt(BankGatewayTxnDO::getCreateTime, bizDate.plusDays(1).atStartOfDay()));
    }

    @Override
    public boolean settleMatchedBillGatewayTxn(Long billId, String bankTxnNo, String source) {
        if (billId == null) {
            return false;
        }
        return bankGatewayManager.settleMatchedBillGatewayTxnAtomically(billId, bankTxnNo, source);
    }

    @Override
    public boolean tryMatchBankStatementForGatewayTxn(String summaryOrTxnNo, Long bankAmountFen, String bankTxnNo,
                                                       Integer direction, String counterAccountNo) {
        if (!StringUtils.hasText(summaryOrTxnNo) || bankAmountFen == null) {
            return false;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("GW\\d{14,16}(?!\\d)").matcher(summaryOrTxnNo);
        if (!m.find()) {
            return false;
        }
        BankGatewayTxnDO txn = gatewayTxnMapper.selectByGatewayTxnNo(m.group());
        if (txn == null || (!"PROCESSING".equals(txn.getStatus()) && !"SUCCESS".equals(txn.getStatus()))
                || (!"CUSTOMER_RECHARGE".equals(txn.getBizType()) && !"CUSTOMER_WITHDRAW".equals(txn.getBizType()))) {
            return false;
        }
        int expectedDirection = "CUSTOMER_RECHARGE".equals(txn.getBizType()) ? 0 : 1;
        if (!Objects.equals(txn.getAmount(), bankAmountFen) || !Objects.equals(direction, expectedDirection)
                || (StringUtils.hasText(counterAccountNo) && !Objects.equals(txn.getBankAccountNo(), counterAccountNo))) {
            return false;
        }
        Map<String, Object> outcome = bankGatewayManager.applyTerminalOutcomeAtomically(
                txn.getGatewayTxnNo(), bankTxnNo, "SUCCESS", null, null, "BANK_RECONCILE");
        publishOutcomeEventIfFresh(outcome);
        return "SUCCESS".equals(outcome.get("status"));
    }

    private void publishOutcomeEventIfFresh(Map<String, Object> res) {
        if (res == null || Boolean.TRUE.equals(res.get("idempotent"))) {
            return;
        }
        String finalStatus = Objects.toString(res.get("status"), "");
        boolean success = "SUCCESS".equals(finalStatus);
        String gatewayTxnNo = Objects.toString(res.get("gatewayTxnNo"), "");
        String bizType = Objects.toString(res.get("bizType"), "");
        String refNo = Objects.toString(res.get("refNo"), "");
        String finalReason = Objects.toString(res.get("failReason"), "");
        eventPublisher.publishEvent(RealtimeEventCmd.builder()
                .topic(RealtimeEventCmd.TOPIC_SETTLE)
                .eventType("GATEWAY_" + finalStatus)
                .severity(success ? RealtimeEventCmd.SEV_INFO : RealtimeEventCmd.SEV_CRITICAL)
                .bizNo(gatewayTxnNo)
                .orgCode("HQ")
                .title((success ? "银行通道完成：" : "银行通道异常(" + finalStatus + ")：") + gatewayTxnNo)
                .detail(bizType + " / " + refNo + (StringUtils.hasText(finalReason) ? " · " + finalReason : ""))
                .targetPath("/settlement")
                .build());
    }

    private void verifyWebhookSecurity(BankGatewayChannelDO channel, String timestamp, String signature,
                                       String nonce, String rawBody) {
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

        if (!StringUtils.hasText(nonce)) {
            throw new ServiceException(401, "缺少 X-Sam-Nonce 防重放随机串");
        }
        StringRedisTemplate redis = redisTemplateProvider.getIfAvailable();
        if (redis != null) {
            String nonceKey = "sam:gw:webhook:nonce:" + channel.getChannelCode() + ":" + nonce.trim();
            Boolean accepted = redis.opsForValue().setIfAbsent(nonceKey, "1", java.time.Duration.ofSeconds(maxSkew));
            if (!Boolean.TRUE.equals(accepted)) {
                throw new ServiceException(401, "Webhook Nonce 重复，拒绝重放回调");
            }
        }

        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channel.getChannelCode());
        String signType = cfg != null && StringUtils.hasText(cfg.getSignType())
                ? cfg.getSignType().trim().toUpperCase()
                : (StringUtils.hasText(channel.getSignType()) ? channel.getSignType().trim().toUpperCase() : "HMAC_SHA256");

        if ("RSA_SHA256".equals(signType) || "RSA2".equals(signType)) {
            String pubKey = cfg != null && StringUtils.hasText(cfg.getPublicKeyPem()) ? cfg.getPublicKeyPem().trim() : null;
            if (!StringUtils.hasText(pubKey)) {
                throw new ServiceException(401, "外部网关通道未配置 RSA 公钥，禁止未授权回调");
            }
            if (!GatewayCryptoUtil.verifyRsaSha256(pubKey, timestamp, rawBody, signature)) {
                throw new ServiceException(401, "Webhook RSA-SHA256 签名校验失败");
            }
            return;
        }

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
            if (!availableForSubmission(explicit)) {
                throw new ServiceException(400, "资金网关通道已停用：" + explicit.getChannelName());
            }
            return explicit;
        }
        String defaultCode = properties.getDefaultChannel();
        if (StringUtils.hasText(defaultCode)) {
            BankGatewayChannelDO def = channelMapper.selectByChannelCode(defaultCode.trim());
            if (def != null && availableForSubmission(def) && supportsBiz(def, bizTag)) {
                return def;
            }
        }
        List<BankGatewayChannelDO> enabled = channelMapper.selectEnabledOrdered();
        for (BankGatewayChannelDO ch : enabled) {
            if (availableForSubmission(ch) && supportsBiz(ch, bizTag)) {
                return ch;
            }
        }
        throw new ServiceException(400, "未找到可用的资金网关通道（业务类型=" + bizTag + "）");
    }

    private boolean availableForSubmission(BankGatewayChannelDO channel) {
        return Integer.valueOf(1).equals(channel.getEnabled())
                && (properties.isAllowMock() || !"MOCK".equals(channel.getProviderType()));
    }

    private static boolean supportsBiz(BankGatewayChannelDO ch, String bizTag) {
        if (!StringUtils.hasText(ch.getSupportBiz()) || "ALL".equalsIgnoreCase(ch.getSupportBiz())) {
            return true;
        }
        return ch.getSupportBiz().toUpperCase().contains(bizTag.toUpperCase());
    }

    private boolean isExternalHttpProvider(String providerType) {
        if (!StringUtils.hasText(providerType)) {
            return false;
        }
        return adapters.stream()
                .filter(a -> providerType.equalsIgnoreCase(a.providerType()))
                .findFirst()
                .map(BankGatewayAdapter::isExternalHttpProtocol)
                .orElse(false);
    }

    private BankGatewayAdapter resolveAdapter(String providerType) {
        return adapters.stream()
                .filter(a -> providerType.equalsIgnoreCase(a.providerType()))
                .findFirst()
                .orElseThrow(() -> new ServiceException(500, "缺少通道适配器实现：" + providerType));
    }

    private String nextGatewayTxnNo() {
        String key = serialService.dateKey("GW");
        return key + serialService.nextFormatted(key, 8);
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
