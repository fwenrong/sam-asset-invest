package com.sam.invest.settlement.gateway;

import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 通用 HTTP REST + JSON + HMAC/RSA2 + 可选 mTLS 生产网关适配器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HttpBankGatewayAdapter implements BankGatewayAdapter {

    private final GatewayHttpSupport httpSupport;
    private final JsonMapper jsonMapper;

    @Override
    public String providerType() {
        return "HTTP_REST";
    }

    @Override
    public boolean isExternalHttpProtocol() {
        return true;
    }

    @Override
    public void validateSubmission(BankGatewayChannelDO channel) {
        httpSupport.validateHttpUrl(channel);
    }

    @Override
    public GatewaySubmitResult submitTransfer(GatewaySubmitRequest request) {
        BankGatewayChannelDO ch = request.channel();
        BankGatewayTxnDO txn = request.txn();
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(ch);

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

        JsonNode resp = postJson(spec, "/transfer", body, txn.getGatewayTxnNo());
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
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("gatewayTxnNo", txn.getGatewayTxnNo());
        body.put("providerTxnNo", txn.getProviderTxnNo());
        body.put("merchantId", spec.merchantId());

        JsonNode resp = postJson(spec, "/query", body, null);
        String st = resp.path("status").asString("PROCESSING").toUpperCase();
        String providerTxnNo = resp.path("providerTxnNo").asString(
                txn.getProviderTxnNo() != null ? txn.getProviderTxnNo() : "");
        String failReason = resp.path("failReason").asString("");
        return new GatewayQueryResult(st, providerTxnNo, resp.toString(),
                StringUtils.hasText(failReason) ? failReason : null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(req.channel());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantId", spec.merchantId());
        body.put("accountName", req.accountName());
        body.put("idType", req.idType());
        body.put("idNo", req.idNo());
        body.put("bankName", req.bankName());
        body.put("bankAccountNo", req.bankAccountNo());
        body.put("mobile", req.mobile());

        JsonNode resp = postJson(spec, "/verify-4factor", body, null);
        boolean passed = resp.path("passed").asBoolean(false);
        String traceNo = resp.path("traceNo").asString("");
        String failReason = resp.path("failReason").asString("");
        return new FourFactorResult(passed, traceNo, StringUtils.hasText(failReason) ? failReason : null);
    }

    @Override
    public StatementFetchResult fetchStatements(BankGatewayChannelDO channel, java.time.LocalDate statementDate) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merchantId", spec.merchantId());
        body.put("channelCode", channel.getChannelCode());
        body.put("statementDate", statementDate.toString());

        JsonNode resp = postJson(spec, spec.statementPath(), body, null);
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

    private JsonNode postJson(GatewayHttpSupport.EndpointSpec spec, String path,
                              Map<String, Object> bodyObj, String idempotencyKey) {
        String raw = httpSupport.postSignedPayload(spec, path, "application/json; charset=UTF-8",
                jsonMapper.writeValueAsString(bodyObj), idempotencyKey);
        return jsonMapper.readTree(raw);
    }
}
