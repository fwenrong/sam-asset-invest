package com.sam.invest.settlement.gateway;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 多银行资金网关配置（默认通道、HTTP 超时、Webhook 重放窗口、各银行通道密钥/端点）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "sam.gateway")
public class SamGatewayProperties {

    private String defaultChannel = "mock";
    private boolean allowMock = true;

    private int timeoutSeconds = 10;

    private long webhookMaxSkewSeconds = 300;

    private Map<String, ChannelSecretConfig> channels = new LinkedHashMap<>();

    @Data
    public static class ChannelSecretConfig {
        private String endpointUrl;
        private String merchantId;
        private String appId;
        private String corpNo;
        private String loginName;
        private String signType;
        private String webhookSecret;
        private String privateKeyPem;
        private String publicKeyPem;
        private String cipherKey;
        private String encryptPublicKeyPem;
        private String keyStorePath;
        private String keyStorePassword;
        private String keyStoreType = "PKCS12";
        private String trustStorePath;
        private String trustStorePassword;
        private String trustStoreType = "PKCS12";
        private String statementPath;
        private boolean idempotentSubmit;
    }

    public ChannelSecretConfig getChannelConfig(String channelCode) {
        if (channelCode == null || channels == null) {
            return null;
        }
        return channels.get(channelCode);
    }
}
