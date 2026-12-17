package com.sam.invest.settlement.gateway;

import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.settlement.dal.dataobject.BankGatewayChannelDO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 生产银行/三方网关公共 HTTP 传输与证书管理支持类：
 * <ul>
 *   <li>统一解析通道数据库配置与环境变量安全配置</li>
 *   <li>支持双向 mTLS（PKCS12/JKS KeyStore + TrustStore）连接</li>
 *   <li>支持 JSON、XML、Form URL-Encoded 多格式报文发送</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GatewayHttpSupport {

    private final SamGatewayProperties properties;

    public record EndpointSpec(
            String channelCode,
            String baseUrl,
            String merchantId,
            String appId,
            String corpNo,
            String loginName,
            String signType,
            String secret,
            String privateKeyPem,
            String publicKeyPem,
            String cipherKey,
            String statementPath,
            SamGatewayProperties.ChannelSecretConfig secretConfig
    ) {
    }

    public EndpointSpec resolveEndpoint(BankGatewayChannelDO ch) {
        SamGatewayProperties.ChannelSecretConfig cfg = properties.getChannelConfig(ch.getChannelCode());
        String baseUrl = StringUtils.hasText(ch.getEndpointUrl()) ? ch.getEndpointUrl().trim()
                : (cfg != null && StringUtils.hasText(cfg.getEndpointUrl()) ? cfg.getEndpointUrl().trim() : null);
        if (!StringUtils.hasText(baseUrl)) {
            throw new ServiceException(400, "通道 " + ch.getChannelCode() + " 尚未配置外部网关地址（endpointUrl），"
                    + "请在通道配置或环境变量注入真实银企地址，或选用 offline-flow / mock 通道");
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String merchantId = StringUtils.hasText(ch.getMerchantId()) ? ch.getMerchantId().trim()
                : (cfg != null && StringUtils.hasText(cfg.getMerchantId()) ? cfg.getMerchantId().trim() : "SAM-MERCHANT");
        String signType = cfg != null && StringUtils.hasText(cfg.getSignType()) ? cfg.getSignType().trim().toUpperCase()
                : (StringUtils.hasText(ch.getSignType()) ? ch.getSignType().trim().toUpperCase() : "HMAC_SHA256");
        String stmtPath = StringUtils.hasText(ch.getStatementPath()) ? ch.getStatementPath().trim()
                : (cfg != null && StringUtils.hasText(cfg.getStatementPath()) ? cfg.getStatementPath().trim() : "/statements");
        if (!stmtPath.startsWith("/")) {
            stmtPath = "/" + stmtPath;
        }
        return new EndpointSpec(
                ch.getChannelCode(),
                baseUrl,
                merchantId,
                cfg != null && StringUtils.hasText(cfg.getAppId()) ? cfg.getAppId().trim() : merchantId,
                cfg != null && StringUtils.hasText(cfg.getCorpNo()) ? cfg.getCorpNo().trim() : "",
                cfg != null && StringUtils.hasText(cfg.getLoginName()) ? cfg.getLoginName().trim() : "SAM_OP",
                signType,
                cfg != null && StringUtils.hasText(cfg.getWebhookSecret()) ? cfg.getWebhookSecret().trim() : "",
                cfg != null && StringUtils.hasText(cfg.getPrivateKeyPem()) ? cfg.getPrivateKeyPem().trim() : "",
                cfg != null && StringUtils.hasText(cfg.getPublicKeyPem()) ? cfg.getPublicKeyPem().trim() : "",
                cfg != null && StringUtils.hasText(cfg.getCipherKey()) ? cfg.getCipherKey().trim() : "",
                stmtPath,
                cfg
        );
    }

    public void validateHttpUrl(BankGatewayChannelDO channel) {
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

    public String postSignedPayload(EndpointSpec spec, String path, String contentType,
                                    String rawBody, String idempotencyKey) {
        try {
            String ts = String.valueOf(System.currentTimeMillis() / 1000L);
            String canonical = ts + "\n" + rawBody;
            String sigHeader = signCanonical(spec, canonical);

            int timeout = Math.max(3, properties.getTimeoutSeconds());
            HttpClient.Builder clientBuilder = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(timeout));

            SamGatewayProperties.ChannelSecretConfig cfg = spec.secretConfig();
            if (cfg != null && (StringUtils.hasText(cfg.getKeyStorePath()) || StringUtils.hasText(cfg.getTrustStorePath()))) {
                SSLContext ssl = GatewayCryptoUtil.buildSslContext(
                        cfg.getKeyStorePath(), cfg.getKeyStorePassword(), cfg.getKeyStoreType(),
                        cfg.getTrustStorePath(), cfg.getTrustStorePassword(), cfg.getTrustStoreType());
                if (ssl != null) {
                    clientBuilder.sslContext(ssl);
                }
            }

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(spec.baseUrl() + (path.startsWith("/") ? path : "/" + path)))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", contentType)
                    .header("X-Sam-Timestamp", ts)
                    .header("X-Sam-Merchant", spec.merchantId())
                    .header("X-Sam-Sign-Type", spec.signType());
            if (StringUtils.hasText(sigHeader)) {
                reqBuilder.header("X-Sam-Signature", sigHeader);
            }
            if (StringUtils.hasText(idempotencyKey)) {
                reqBuilder.header("Idempotency-Key", idempotencyKey);
            }
            HttpResponse<String> response = clientBuilder.build().send(
                    reqBuilder.POST(HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ServiceException(502, "外部银行网关返回异常 HTTP " + response.statusCode());
            }
            return response.body();
        } catch (ServiceException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("[gatewayHttp] call {}{} failed: {}", spec.baseUrl(), path, ex.getMessage());
            throw new ServiceException(502, "连接外部银行网关失败：" + ex.getMessage());
        }
    }

    public static String signCanonical(EndpointSpec spec, String canonical) {
        if (("RSA_SHA256".equals(spec.signType()) || "RSA2".equals(spec.signType()))
                && StringUtils.hasText(spec.privateKeyPem())) {
            return "rsa2=" + GatewayCryptoUtil.signRsaSha256(spec.privateKeyPem(), canonical);
        }
        if (StringUtils.hasText(spec.secret())) {
            return "sha256=" + GatewayCryptoUtil.hmacSha256Hex(spec.secret(), canonical);
        }
        return "";
    }

    public static String encodeForm(Map<String, String> params) {
        return params.entrySet().stream()
                .filter(e -> StringUtils.hasText(e.getKey()) && e.getValue() != null)
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
