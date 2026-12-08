package com.sam.invest.settlement.gateway;

import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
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
}
