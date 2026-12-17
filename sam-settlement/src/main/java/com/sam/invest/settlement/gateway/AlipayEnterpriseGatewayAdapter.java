package com.sam.invest.settlement.gateway;

import com.sam.invest.common.util.MoneyUtil;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import com.sam.invest.settlement.dal.dataobject.BankGatewayTxnDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 支付宝企业资金网关 OpenAPI 协议适配器（providerType = ALIPAY_ENT）。
 * <p>按照支付宝开放平台规范构造 Form 参数与 {@code biz_content} JSON，按 ASCII 字典序进行 RSA2 签名与异步通知验签。
 */
@Component
@RequiredArgsConstructor
public class AlipayEnterpriseGatewayAdapter implements BankGatewayAdapter {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final GatewayHttpSupport httpSupport;
    private final JsonMapper jsonMapper;

    @Override
    public String providerType() {
        return "ALIPAY_ENT";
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

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_biz_no", txn.getGatewayTxnNo());
        biz.put("trans_amount", MoneyUtil.toYuanPlain(txn.getAmount()));
        biz.put("product_code", "TRANS_ACCOUNT_NO_PWD");
        biz.put("biz_scene", "DIRECT_TRANSFER");
        biz.put("order_title", StringUtils.hasText(txn.getRemark()) ? txn.getRemark() : txn.getRefNo());
        biz.put("payee_info", Map.of(
                "identity", txn.getBankAccountNo() != null ? txn.getBankAccountNo() : "",
                "identity_type", "BANKCARD_NO",
                "name", txn.getCustomerName() != null ? txn.getCustomerName() : ""
        ));

        JsonNode root = postOpenApi(spec, "alipay.fund.trans.uni.transfer", biz, txn.getGatewayTxnNo());
        JsonNode node = root.path("alipay_fund_trans_uni_transfer_response");
        if (node.isMissingNode()) {
            node = root;
        }
        String code = node.path("code").asString("10000");
        String status = node.path("status").asString("DEALING").toUpperCase();
        String orderId = node.path("order_id").asString(node.path("pay_fund_order_id").asString(""));
        String subMsg = node.path("sub_msg").asString(node.path("msg").asString(""));

        if (!"10000".equals(code) || "FAIL".equals(status) || "REFUND".equals(status)) {
            return new GatewaySubmitResult(false, "REJECTED", orderId, root.toString(),
                    StringUtils.hasText(subMsg) ? subMsg : "支付宝网关拒绝受理 code=" + code);
        }
        boolean syncFinal = !Integer.valueOf(1).equals(ch.getAsyncMode()) && "SUCCESS".equals(status);
        return new GatewaySubmitResult(true, syncFinal ? "FINAL_SUCCESS" : "PROCESSING", orderId, root.toString(), null);
    }

    @Override
    public GatewayQueryResult queryStatus(BankGatewayChannelDO channel, BankGatewayTxnDO txn) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_biz_no", txn.getGatewayTxnNo());
        if (StringUtils.hasText(txn.getProviderTxnNo())) {
            biz.put("order_id", txn.getProviderTxnNo());
        }
        JsonNode root = postOpenApi(spec, "alipay.fund.trans.common.query", biz, null);
        JsonNode node = root.path("alipay_fund_trans_common_query_response");
        if (node.isMissingNode()) {
            node = root;
        }
        String code = node.path("code").asString("10000");
        if ("40004".equals(code) && "ACQ.TRADE_NOT_EXIST".equalsIgnoreCase(node.path("sub_code").asString(""))) {
            return new GatewayQueryResult("NOT_FOUND", "", root.toString(), "支付宝单据不存在");
        }
        String st = node.path("status").asString("DEALING").toUpperCase();
        String orderId = node.path("order_id").asString(txn.getProviderTxnNo() == null ? "" : txn.getProviderTxnNo());
        String subMsg = node.path("sub_msg").asString("");
        String normalized = switch (st) {
            case "SUCCESS" -> "SUCCESS";
            case "REFUND", "BOUNCED" -> "BOUNCED";
            case "FAIL", "FAILED" -> "FAILED";
            default -> "PROCESSING";
        };
        return new GatewayQueryResult(normalized, orderId, root.toString(), StringUtils.hasText(subMsg) ? subMsg : null);
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(req.channel());
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("cert_name", req.accountName());
        biz.put("cert_type", req.idType());
        biz.put("cert_no", req.idNo());
        biz.put("bank_card_no", req.bankAccountNo());
        biz.put("mobile", req.mobile());
        JsonNode root = postOpenApi(spec, "alipay.user.certify.fourfactor.verify", biz, null);
        JsonNode node = root.path("alipay_user_certify_fourfactor_verify_response");
        if (node.isMissingNode()) {
            node = root;
        }
        boolean passed = "10000".equals(node.path("code").asString("")) && node.path("passed").asBoolean(true);
        String traceNo = node.path("certify_id").asString(node.path("traceNo").asString(""));
        String failReason = node.path("sub_msg").asString(node.path("failReason").asString(""));
        return new FourFactorResult(passed, traceNo, passed ? null : failReason);
    }

    @Override
    public StatementFetchResult fetchStatements(BankGatewayChannelDO channel, LocalDate statementDate) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(channel);
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("bill_type", "signcustomer");
        biz.put("bill_date", statementDate.toString());
        JsonNode root = postOpenApi(spec, "alipay.data.dataservice.bill.downloadurl.query", biz, null);
        String csv = root.path("csvContent").asString(
                root.path("alipay_data_dataservice_bill_downloadurl_query_response").path("csvContent").asString(""));
        return new StatementFetchResult(true, "CSV", csv, "支付宝开放平台对账单拉取完成");
    }

    public Map<String, String> buildOpenApiParams(GatewayHttpSupport.EndpointSpec spec, String method,
                                                  Map<String, Object> bizContent) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", spec.appId());
        params.put("method", method);
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", StringUtils.hasText(spec.privateKeyPem()) ? "RSA2" : spec.signType());
        params.put("timestamp", LocalDateTime.now().format(TS_FMT));
        params.put("version", "1.0");
        params.put("biz_content", jsonMapper.writeValueAsString(bizContent));
        if (StringUtils.hasText(spec.privateKeyPem())) {
            params.put("sign", GatewayCryptoUtil.signSortedParamsRsa2(spec.privateKeyPem(), params));
        } else if (StringUtils.hasText(spec.secret())) {
            params.put("sign", GatewayCryptoUtil.hmacSha256Hex(spec.secret(),
                    GatewayCryptoUtil.canonicalSortedQuery(params, true)));
        }
        return params;
    }

    private JsonNode postOpenApi(GatewayHttpSupport.EndpointSpec spec, String method,
                                 Map<String, Object> bizContent, String idempotencyKey) {
        Map<String, String> params = buildOpenApiParams(spec, method, bizContent);
        String formBody = GatewayHttpSupport.encodeForm(params);
        String path = "/gateway.do".equals(spec.statementPath()) ? "/gateway.do" : "/alipay/gateway";
        String raw = httpSupport.postSignedPayload(spec, path, "application/x-www-form-urlencoded; charset=UTF-8",
                formBody, idempotencyKey);
        return jsonMapper.readTree(raw);
    }
}
