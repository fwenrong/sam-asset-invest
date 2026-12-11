package com.sam.invest.settlement.gateway;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 生产级多银行/三方支付 HTTP REST 协议适配器（支持招商银行直联/工商银行H2H/支付宝企业网关等）。
 * <p>采用标准 JSON + HMAC-SHA256 请求签名与防重放时间戳，不将密钥落库。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HttpBankGatewayAdapter implements BankGatewayAdapter {

    private final SamGatewayProperties properties;
    private final JsonMapper jsonMapper;

    @Override
    public String providerType() {
        return "HTTP_REST";
    }

    @Override
    public void validateSubmission(BankGatewayChannelDO channel) {
        URI uri;
        try {
            uri = URI.create(resolveEndpoint(channel).baseUrl());
        } catch (IllegalArgumentException ex) {
            throw new ServiceException(400, "外部银行网关地址格式无效");
        }
        if (uri.getHost() == null || (!"http".equalsIgnoreCase(uri.getScheme())
                && !"https".equalsIgnoreCase(uri.getScheme()))) {
            throw new ServiceException(400, "外部银行网关地址须使用 HTTP 或 HTTPS");
        }
    }

    @Override
    public GatewaySubmitResult submitTransfer(GatewaySubmitRequest request) {
        BankGatewayChannelDO ch = request.channel();
        BankGatewayTxnDO txn = request.txn();
        EndpointSpec spec = resolveEndpoint(ch);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("gatewayTxnNo", txn.getGatewayTxnNo());
        body.put("bizType", txn.getBizType());
        body.put("refNo", txn.getRefNo());
        body.put("merchantId", spec.merchantId());
        body.put("bankCode", ch.getBankCode());
        body.put("amountFen", txn.getAmount());
        body.put("customerName", txn.getCustomerName());
        body.put("bankName", txn.getBankName());
        body.put("bankAccountNo", txn.getBankAccountNo());
        body.put("ourAccountNo", txn.getOurAccountNo());
        body.put("remark", txn.getRemark());

        JsonNode resp = postSigned(spec, "/transfer", body);
        boolean accepted = resp.path("accepted").asBoolean(true);
        String st = resp.path("status").asString("PROCESSING").toUpperCase();
        String providerTxnNo = resp.path("providerTxnNo").asString("");
        String failReason = resp.path("failReason").asString("");
        if (!accepted || "FAILED".equals(st) || "REJECTED".equals(st)) {
            return new GatewaySubmitResult(false, "REJECTED", providerTxnNo, resp.toString(),
                    StringUtils.hasText(failReason) ? failReason : "外部银行网关拒绝受理");
        }
        String normalized = ("SUCCESS".equals(st) && !Integer.valueOf(1).equals(ch.getAsyncMode()))
                ? "FINAL_SUCCESS" : "PROCESSING";
        return new GatewaySubmitResult(true, normalized, providerTxnNo, resp.toString(), null);
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        EndpointSpec spec = resolveEndpoint(channel);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("gatewayTxnNo", txn.getGatewayTxnNo());
        body.put("providerTxnNo", txn.getProviderTxnNo());
        body.put("merchantId", spec.merchantId());

        JsonNode resp = postSigned(spec, "/query", body);
        String st = resp.path("status").asString("PROCESSING").toUpperCase();
        String providerTxnNo = resp.path("providerTxnNo").asString(
                txn.getProviderTxnNo() != null ? txn.getProviderTxnNo() : "");
        String failReason = resp.path("failReason").asString("");
        return new GatewayQueryResult(st, providerTxnNo, resp.toString(),
                StringUtils.hasText(failReason) ? failReason : null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        EndpointSpec spec = resolveEndpoint(req.channel());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantId", spec.merchantId());
        body.put("accountName", req.accountName());
        body.put("idType", req.idType());
        body.put("idNo", req.idNo());
        body.put("bankName", req.bankName());
        body.put("bankAccountNo", req.bankAccountNo());
        body.put("mobile", req.mobile());

        JsonNode resp = postSigned(spec, "/verify-4factor", body);
        boolean passed = resp.path("passed").asBoolean(false);
        String traceNo = resp.path("traceNo").asString("");
        String failReason = resp.path("failReason").asString("");
        return new FourFactorResult(passed, traceNo, StringUtils.hasText(failReason) ? failReason : null);
    }

    @Override
    public StatementFetchResult fetchStatements(BankGatewayChannelDO channel, java.time.LocalDate statementDate) {
        EndpointSpec spec = resolveEndpoint(channel);
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(channel.getChannelCode());
        String stmtPath = StringUtils.hasText(channel.getStatementPath()) ? channel.getStatementPath().trim()
                : (cfg != null && StringUtils.hasText(cfg.getStatementPath()) ? cfg.getStatementPath().trim() : "/statements");
        if (!stmtPath.startsWith("/")) {
            stmtPath = "/" + stmtPath;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantId", spec.merchantId());
        body.put("channelCode", channel.getChannelCode());
        body.put("statementDate", statementDate.toString());

        JsonNode resp = postSigned(spec, stmtPath, body);
        String csv = resp.path("csvContent").asString("");
        if (!StringUtils.hasText(csv) && resp.has("rows") && resp.get("rows").isArray()) {
            StringBuilder sb = new StringBuilder();
            sb.append("bankTxnNo,direction,amountFen,ourAccountNo,counterAccountNo,counterAccountName,summary,txnTime\n");
            for (JsonNode row : resp.get("rows")) {
                String rawDir = row.path("direction").asString("0").trim().toUpperCase();
                int dir = "0".equals(rawDir) || "IN".equals(rawDir) ? 0 : ("1".equals(rawDir) || "OUT".equals(rawDir) ? 1 : 0);
                sb.append(row.path("bankTxnNo").asString("")).append(',')
                        .append(dir).append(',')
                        .append(row.path("amountFen").asLong(0L)).append(',')
                        .append(row.path("ourAccountNo").asString("")).append(',')
                        .append(row.path("counterAccountNo").asString("")).append(',')
                        .append(row.path("counterName").asString(row.path("counterAccountName").asString(""))).append(',')
                        .append(row.path("summary").asString("").replace(',', ' ')).append(',')
                        .append(row.path("txnTime").asString(""))
                        .append('\n');
            }
            csv = sb.toString();
        }
        return new StatementFetchResult(true, "CSV", csv, "成功从网关 " + channel.getChannelCode() + " 拉取对账明细");
    }

    private record EndpointSpec(String baseUrl, String merchantId, String signType, String secret, String privateKeyPem) {
    }

    private EndpointSpec resolveEndpoint(BankGatewayChannelDO ch) {
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(ch.getChannelCode());
        String baseUrl = StringUtils.hasText(ch.getEndpointUrl()) ? ch.getEndpointUrl().trim()
                : (cfg != null && StringUtils.hasText(cfg.getEndpointUrl()) ? cfg.getEndpointUrl().trim() : null);
        if (!StringUtils.hasText(baseUrl)) {
            throw new ServiceException(400, "通道 " + ch.getChannelCode() + " 尚未配置外部网关地址（endpointUrl），"
                    + "请在通道配置或环境变量注入真实银企地址，或选用 offline-flow / mock-async 通道");
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String merchantId = StringUtils.hasText(ch.getMerchantId()) ? ch.getMerchantId().trim()
                : (cfg != null && StringUtils.hasText(cfg.getMerchantId()) ? cfg.getMerchantId().trim() : "SAM-MERCHANT");
        String signType = cfg != null && StringUtils.hasText(cfg.getSignType()) ? cfg.getSignType().trim().toUpperCase()
                : (StringUtils.hasText(ch.getSignType()) ? ch.getSignType().trim().toUpperCase() : "HMAC_SHA256");
        String secret = cfg != null && StringUtils.hasText(cfg.getWebhookSecret())
                ? cfg.getWebhookSecret().trim() : "";
        String privateKey = cfg != null && StringUtils.hasText(cfg.getPrivateKeyPem())
                ? cfg.getPrivateKeyPem().trim() : "";
        return new EndpointSpec(baseUrl, merchantId, signType, secret, privateKey);
    }

    private JsonNode postSigned(EndpointSpec spec, String path, Map<String, Object> bodyObj) {
        try {
            String rawBody = jsonMapper.writeValueAsString(bodyObj);
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);
            String canonical = ts + "\n" + rawBody;
            String sigHeader = "";
            if (("RSA_SHA256".equals(spec.signType()) || "RSA2".equals(spec.signType()))
                    && StringUtils.hasText(spec.privateKeyPem())) {
                sigHeader = "rsa2=" + GatewayCryptoUtil.signRsaSha256(spec.privateKeyPem(), canonical);
            } else if (StringUtils.hasText(spec.secret())) {
                sigHeader = "sha256=" + GatewayCryptoUtil.hmacSha256Hex(spec.secret(), canonical);
            }

            int timeout = Math.max(3, properties.getTimeoutSeconds());
            HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(timeout))
                    .build();

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(spec.baseUrl() + path))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("X-Sam-Timestamp", ts)
                    .header("X-Sam-Merchant", spec.merchantId())
                    .header("X-Sam-Sign-Type", spec.signType());
            if (StringUtils.hasText(sigHeader)) {
                reqBuilder.header("X-Sam-Signature", sigHeader);
            }
            if ("/transfer".equals(path)) {
                reqBuilder.header("Idempotency-Key", (String) bodyObj.get("gatewayTxnNo"));
            }
            HttpResponse<String> response = client.send(
                    reqBuilder.POST(HttpRequest.BodyPublishers.ofString(rawBody)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ServiceException(502, "外部银行网关返回异常 HTTP " + response.statusCode());
            }
            return jsonMapper.readTree(response.body());
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[httpGateway] call {}{} failed: {}", spec.baseUrl(), path, ex.getMessage());
            throw new ServiceException(502, "连接外部银行网关失败：" + ex.getMessage());
        }
    }
}
