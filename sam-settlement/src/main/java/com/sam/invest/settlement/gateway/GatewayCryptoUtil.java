package com.sam.invest.settlement.gateway;

import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资金网关密码学签名、银行卡 Luhn 校验、身份证校验码与脱敏工具。
 */
public final class GatewayCryptoUtil {

    private static final Pattern MOBILE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern ID18_PATTERN = Pattern.compile("^\\d{17}[\\dXx]$");
    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] ID_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};

    private GatewayCryptoUtil() {
    }

    /** HMAC-SHA256 签名（小写 Hex） */
    public static String hmacSha256Hex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 sign error", ex);
        }
    }

    /** 恒定时间验签，防止时序侧信道 */
    public static boolean verifyHmacSha256(String secret, String timestamp, String rawBody, String providedSig) {
        if (!StringUtils.hasText(secret) || !StringUtils.hasText(providedSig)) {
            return false;
        }
        String sigClean = providedSig.trim().toLowerCase();
        if (sigClean.startsWith("sha256=")) {
            sigClean = sigClean.substring(7);
        }
        String canonical = (timestamp == null ? "" : timestamp.trim()) + "\n" + (rawBody == null ? "" : rawBody);
        String expected = hmacSha256Hex(secret, canonical);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sigClean.getBytes(StandardCharsets.UTF_8));
    }

    /** RSA-SHA256 私钥加签（PKCS#8 Base64/PEM → Base64 签名） */
    public static String signRsaSha256(String privateKeyPem, String payload) {
        try {
            byte[] der = decodePemOrBase64(privateKeyPem);
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(key);
            sig.update(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception ex) {
            throw new IllegalStateException("RSA-SHA256 sign error: " + ex.getMessage(), ex);
        }
    }

    /** RSA-SHA256 公钥验签（X.509 Base64/PEM） */
    public static boolean verifyRsaSha256(String publicKeyPem, String timestamp, String rawBody, String providedSig) {
        if (!StringUtils.hasText(publicKeyPem) || !StringUtils.hasText(providedSig)) {
            return false;
        }
        try {
            String sigClean = providedSig.trim();
            if (sigClean.regionMatches(true, 0, "rsa2=", 0, 5)) {
                sigClean = sigClean.substring(5);
            } else if (sigClean.regionMatches(true, 0, "rsa=", 0, 4)) {
                sigClean = sigClean.substring(4);
            }
            byte[] der = decodePemOrBase64(publicKeyPem);
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            String canonical = (timestamp == null ? "" : timestamp.trim()) + "\n" + (rawBody == null ? "" : rawBody);
            verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(sigClean));
        } catch (Exception ex) {
            return false;
        }
    }

    private static byte[] decodePemOrBase64(String pem) {
        String clean = pem
                .replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(clean);
    }

    /** 银行卡号 Luhn 算法校验（支持 12~19 位数字，对演示 6222 等固定前缀按规则容错或严格校验） */
    public static boolean isValidBankCardLuhn(String cardNo) {
        if (!StringUtils.hasText(cardNo)) {
            return false;
        }
        String clean = cardNo.replaceAll("\\s+", "");
        if (!clean.matches("\\d{12,19}")) {
            return false;
        }
        int sum = 0;
        boolean doubleDigit = false;
        for (int i = clean.length() - 1; i >= 0; i--) {
            int digit = clean.charAt(i) - '0';
            if (doubleDigit) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            sum += digit;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }

    /** 18 位中国居民身份证号（含 ISO 7064:1983.MOD 11-2 校验位）或 9-18 位企业信用代码/护照基础校验 */
    public static boolean isValidCertNo(String idType, String idNo) {
        if (!StringUtils.hasText(idNo)) {
            return false;
        }
        String clean = idNo.trim().toUpperCase();
        if (!StringUtils.hasText(idType) || "ID_CARD".equalsIgnoreCase(idType) || "身份证".equals(idType)) {
            if (!ID18_PATTERN.matcher(clean).matches()) {
                return false;
            }
            int sum = 0;
            for (int i = 0; i < 17; i++) {
                sum += (clean.charAt(i) - '0') * ID_WEIGHTS[i];
            }
            char expected = ID_CODES[sum % 11];
            return clean.charAt(17) == expected;
        }
        return clean.length() >= 8 && clean.length() <= 24;
    }

    public static boolean isValidMobile(String mobile) {
        return StringUtils.hasText(mobile) && MOBILE_PATTERN.matcher(mobile.trim()).matches();
    }

    public static String maskIdNo(String idNo) {
        if (!StringUtils.hasText(idNo) || idNo.length() < 8) {
            return "***";
        }
        return idNo.substring(0, 4) + "*".repeat(Math.max(4, idNo.length() - 8))
                + idNo.substring(idNo.length() - 4);
    }

    public static String maskBankCard(String cardNo) {
        if (!StringUtils.hasText(cardNo) || cardNo.length() < 8) {
            return "***";
        }
        String clean = cardNo.replaceAll("\\s+", "");
        if (clean.length() <= 8) {
            return clean;
        }
        return clean.substring(0, 4) + "*".repeat(clean.length() - 8) + clean.substring(clean.length() - 4);
    }

    public static String maskMobile(String mobile) {
        if (!StringUtils.hasText(mobile) || mobile.length() < 7) {
            return "***";
        }
        String m = mobile.trim();
        return m.substring(0, 3) + "****" + m.substring(m.length() - 4);
    }

    /** ASCII 字典序拼接开放平台/支付宝请求参数串（排除空值与 sign/sign_type） */
    public static String canonicalSortedQuery(Map<String, String> params, boolean includeSignType) {
        TreeMap<String, String> sorted = new TreeMap<>();
        if (params != null) {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                if (!StringUtils.hasText(k) || !StringUtils.hasText(v)) {
                    continue;
                }
                if ("sign".equalsIgnoreCase(k) || (!includeSignType && "sign_type".equalsIgnoreCase(k))) {
                    continue;
                }
                sorted.put(k, v);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** 支付宝 / 银联 OpenAPI 标准 RSA2 参数字典序加签 */
    public static String signSortedParamsRsa2(String privateKeyPem, Map<String, String> params) {
        return signRsaSha256(privateKeyPem, canonicalSortedQuery(params, true));
    }

    /** 支付宝 / 银联 OpenAPI 异步回调 RSA2 参数字典序验签（不含 sign 与 sign_type） */
    public static boolean verifySortedParamsRsa2(String publicKeyPem, Map<String, String> params, String providedSign) {
        if (!StringUtils.hasText(publicKeyPem) || !StringUtils.hasText(providedSign)) {
            return false;
        }
        try {
            byte[] der = decodePemOrBase64(publicKeyPem);
            PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            verifier.update(canonicalSortedQuery(params, false).getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(providedSign.trim()));
        } catch (Exception ex) {
            return false;
        }
    }

    /** AES-256-GCM 敏感字段加密（返回 Base64(12B IV + cipherText+tag)） */
    public static String aesGcmEncryptBase64(String keyMaterial, String plaintext) {
        if (!StringUtils.hasText(keyMaterial) || plaintext == null) {
            return plaintext;
        }
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256").digest(keyMaterial.getBytes(StandardCharsets.UTF_8));
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw new IllegalStateException("AES-GCM encrypt error: " + ex.getMessage(), ex);
        }
    }

    public static String aesGcmDecryptBase64(String keyMaterial, String cipherBase64) {
        if (!StringUtils.hasText(keyMaterial) || !StringUtils.hasText(cipherBase64)) {
            return cipherBase64;
        }
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256").digest(keyMaterial.getBytes(StandardCharsets.UTF_8));
            byte[] combined = Base64.getDecoder().decode(cipherBase64.trim());
            byte[] iv = new byte[12];
            System.arraycopy(combined, 0, iv, 0, 12);
            byte[] enc = new byte[combined.length - 12];
            System.arraycopy(combined, 12, enc, 0, enc.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(enc), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("AES-GCM decrypt error: " + ex.getMessage(), ex);
        }
    }

    public record CertInspectResult(boolean configured, boolean valid, String alias,
                                    String subject, String expiresAt, Long daysRemaining, String error) {
    }

    public static CertInspectResult inspectKeyStore(String location, String password, String storeType) {
        if (!StringUtils.hasText(location)) {
            return new CertInspectResult(false, false, null, null, null, null, null);
        }
        try (InputStream in = openResource(location.trim())) {
            String type = StringUtils.hasText(storeType) ? storeType.trim() : "PKCS12";
            KeyStore ks = KeyStore.getInstance(type);
            char[] pwd = StringUtils.hasText(password) ? password.toCharArray() : new char[0];
            ks.load(in, pwd);
            Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                Certificate cert = ks.getCertificate(alias);
                if (cert instanceof X509Certificate x509) {
                    Instant notAfter = x509.getNotAfter().toInstant();
                    long days = ChronoUnit.DAYS.between(Instant.now(), notAfter);
                    return new CertInspectResult(true, days >= 0, alias,
                            x509.getSubjectX500Principal().getName(),
                            notAfter.toString(), days, days < 0 ? "证书已过期" : null);
                }
            }
            return new CertInspectResult(true, true, null, "KeyStore loaded", null, null, null);
        } catch (Exception ex) {
            return new CertInspectResult(true, false, null, null, null, null, ex.getMessage());
        }
    }

    public static SSLContext buildSslContext(String keyStorePath, String keyStorePassword, String keyStoreType,
                                             String trustStorePath, String trustStorePassword, String trustStoreType) {
        if (!StringUtils.hasText(keyStorePath) && !StringUtils.hasText(trustStorePath)) {
            return null;
        }
        try {
            javax.net.ssl.KeyManager[] keyManagers = null;
            if (StringUtils.hasText(keyStorePath)) {
                KeyStore ks = KeyStore.getInstance(StringUtils.hasText(keyStoreType) ? keyStoreType.trim() : "PKCS12");
                char[] pwd = StringUtils.hasText(keyStorePassword) ? keyStorePassword.toCharArray() : new char[0];
                try (InputStream in = openResource(keyStorePath.trim())) {
                    ks.load(in, pwd);
                }
                KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                kmf.init(ks, pwd);
                keyManagers = kmf.getKeyManagers();
            }

            javax.net.ssl.TrustManager[] trustManagers = null;
            if (StringUtils.hasText(trustStorePath)) {
                KeyStore ts = KeyStore.getInstance(StringUtils.hasText(trustStoreType) ? trustStoreType.trim() : "PKCS12");
                char[] pwd = StringUtils.hasText(trustStorePassword) ? trustStorePassword.toCharArray() : new char[0];
                try (InputStream in = openResource(trustStorePath.trim())) {
                    ts.load(in, pwd);
                }
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                tmf.init(ts);
                trustManagers = tmf.getTrustManagers();
            }
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(keyManagers, trustManagers, new SecureRandom());
            return ctx;
        } catch (Exception ex) {
            throw new IllegalStateException("初始化银行 mTLS 证书上下文失败: " + ex.getMessage(), ex);
        }
    }

    private static InputStream openResource(String location) throws Exception {
        if (location.startsWith("classpath:")) {
            String cp = location.substring("classpath:".length());
            if (cp.startsWith("/")) {
                cp = cp.substring(1);
            }
            InputStream stream = GatewayCryptoUtil.class.getClassLoader().getResourceAsStream(cp);
            if (stream == null) {
                throw new IllegalArgumentException("Classpath certificate not found: " + location);
            }
            return stream;
        }
        return Files.newInputStream(Path.of(location));
    }

    public static String escapeXml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    public static String extractXmlTag(String xml, String tag) {
        if (!StringUtils.hasText(xml) || !StringUtils.hasText(tag)) {
            return "";
        }
        Pattern p = Pattern.compile("<" + Pattern.quote(tag) + ">([\\s\\S]*?)</" + Pattern.quote(tag) + ">");
        Matcher m = p.matcher(xml);
        while (m.find()) {
            String val = m.group(1).trim();
            if (!val.isEmpty()) {
                return val;
            }
        }
        return "";
    }
}
