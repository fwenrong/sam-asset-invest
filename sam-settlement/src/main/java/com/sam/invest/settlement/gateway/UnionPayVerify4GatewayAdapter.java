package com.sam.invest.settlement.gateway;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 银联 / 三方实名四要素独立鉴权通道适配器（providerType = UNIONPAY_VERIFY4）。
 * <p>支持敏感要素 AES-256-GCM 加密传输（配置 {@code cipherKey} 时自动加密证件号/卡号/手机号）及 RSA2/HMAC 请求签名。
 */
@Component
@RequiredArgsConstructor
public class UnionPayVerify4GatewayAdapter implements BankGatewayAdapter {

    private final GatewayHttpSupport httpSupport;
    private final JsonMapper jsonMapper;

    @Override
    public String providerType() {
        return "UNIONPAY_VERIFY4";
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
        throw new ServiceException(400, "UNIONPAY_VERIFY4 为专用银行卡四要素实名认证通道，不支持资金划款或代扣");
    }

    @Override
    public FourFactorResult verifyFourFactor(FourFactorRequest req) {
        GatewayHttpSupport.EndpointSpec spec = httpSupport.resolveEndpoint(req.channel());
        boolean encrypted = StringUtils.hasText(spec.cipherKey());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("merId", spec.merchantId());
        body.put("appId", spec.appId());
        body.put("bizType", "000301");
        body.put("encryptMode", encrypted ? "AES_256_GCM" : "PLAIN_TLS");
        body.put("accName", req.accountName());
        body.put("certType", req.idType());
        body.put("certId", encrypted ? GatewayCryptoUtil.aesGcmEncryptBase64(spec.cipherKey(), req.idNo()) : req.idNo());
        body.put("accNo", encrypted ? GatewayCryptoUtil.aesGcmEncryptBase64(spec.cipherKey(), req.bankAccountNo()) : req.bankAccountNo());
        body.put("phoneNo", encrypted ? GatewayCryptoUtil.aesGcmEncryptBase64(spec.cipherKey(), req.mobile()) : req.mobile());
        body.put("factorHash", sha256Hex(req.accountName() + "|" + req.idNo() + "|" + req.bankAccountNo() + "|" + req.mobile()));

        String raw = httpSupport.postSignedPayload(spec, "/unionpay/verify4", "application/json; charset=UTF-8",
                jsonMapper.writeValueAsString(body), null);
        JsonNode resp = jsonMapper.readTree(raw);
        String respCode = resp.path("respCode").asString("");
        boolean passed = "00".equals(respCode) || resp.path("passed").asBoolean(false);
        String traceNo = resp.path("traceNo").asString(resp.path("queryId").asString(""));
        String failReason = resp.path("respMsg").asString(resp.path("failReason").asString(""));
        return new FourFactorResult(passed, traceNo, passed ? null : (StringUtils.hasText(failReason) ? failReason : "银联四要素鉴权未通过"));
    }

    private static String sha256Hex(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return "";
        }
    }
}
