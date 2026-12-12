package com.sam.invest.common.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 不可篡改 SHA-256 校验摘要与 Excel 兼容 CSV 导出工具。
 */
public final class CryptoHashUtil {

    private static final byte[] UTF8_BOM = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private CryptoHashUtil() {
    }

    public static String sha256Hex(String text) {
        byte[] input = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        return sha256Hex(input);
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public static String csvCell(Object raw) {
        if (raw == null) {
            return "";
        }
        String s = String.valueOf(raw);
        if (s.isEmpty()) {
            return "";
        }
        // 防 CSV 公式注入：前置单引号包裹以 '='、'+'、'-'、'@' 开头（负数金额/份额保留纯数字）
        boolean numeric = s.matches("^-?\\d+(\\.\\d+)?$");
        if (!numeric && (s.startsWith("=") || s.startsWith("+") || s.startsWith("-") || s.startsWith("@"))) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    public static String toCsvLine(List<?> cols) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(csvCell(cols.get(i)));
        }
        sb.append('\n');
        return sb.toString();
    }

    public static byte[] toUtf8BomBytes(String content) {
        byte[] body = content == null ? new byte[0] : content.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[UTF8_BOM.length + body.length];
        System.arraycopy(UTF8_BOM, 0, out, 0, UTF8_BOM.length);
        System.arraycopy(body, 0, out, UTF8_BOM.length, body.length);
        return out;
    }

    public static String hmacSha256Hex(String secret, String data) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            javax.crypto.spec.SecretKeySpec keySpec = new javax.crypto.spec.SecretKeySpec(
                    secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(keySpec);
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("HmacSHA256 failed", ex);
        }
    }
}
