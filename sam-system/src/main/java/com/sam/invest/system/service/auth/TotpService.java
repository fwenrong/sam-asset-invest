package com.sam.invest.system.service.auth;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * 标准 RFC 6238 TOTP 双因素认证服务（兼容 Google Authenticator / 微软 Authenticator）：
 * 支持 Base32 密钥生成、QR 二维码矢量渲染、±1 时间窗容差及 Redis 防重放校验。
 */
@Service
@RequiredArgsConstructor
public class TotpService {

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String ISSUER = "SAM-Invest";
    private static final String USED_KEY_PREFIX = "sam:auth:mfa:used:";
    private static final long PERIOD_SECONDS = 30L;

    private final StringRedisTemplate stringRedisTemplate;
    private final SecureRandom random = new SecureRandom();

    public String generateSecret() {
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        return encodeBase32(bytes);
    }

    public String buildOtpAuthUri(String username, String secret) {
        String label = urlEncode(ISSUER + ":" + username);
        return "otpauth://totp/" + label + "?secret=" + secret
                + "&issuer=" + urlEncode(ISSUER)
                + "&digits=6&period=" + PERIOD_SECONDS;
    }

    public String renderQrSvgDataUri(String otpAuthUri) {
        try {
            QRCodeWriter writer = new QRCodeWriter();
            BitMatrix matrix = writer.encode(otpAuthUri, BarcodeFormat.QR_CODE, 180, 180,
                    Map.of(EncodeHintType.MARGIN, 1));
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            StringBuilder path = new StringBuilder();
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if (matrix.get(x, y)) {
                        path.append("M").append(x).append(",").append(y).append("h1v1h-1z");
                    }
                }
            }
            String svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 " + w + " " + h + "' width='180' height='180'>"
                    + "<rect width='100%' height='100%' fill='#ffffff'/>"
                    + "<path d='" + path + "' fill='#0f172a'/></svg>";
            return "data:image/svg+xml;base64,"
                    + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            return "";
        }
    }

    /**
     * 校验 6 位动态口令（允许 ±1 个 30 秒周期时钟偏移，并用 Redis 防重放）。
     */
    public boolean verifyCode(Long userId, String base32Secret, String code) {
        if (!StringUtils.hasText(base32Secret) || !StringUtils.hasText(code)) {
            return false;
        }
        String trimmed = code.trim();
        if (!trimmed.matches("^\\d{6}$")) {
            return false;
        }
        byte[] keyBytes = decodeBase32(base32Secret);
        long currentStep = (System.currentTimeMillis() / 1000L) / PERIOD_SECONDS;
        for (long offset = -1; offset <= 1; offset++) {
            long step = currentStep + offset;
            if (generateTotp(keyBytes, step).equals(trimmed)) {
                if (userId != null) {
                    String replayKey = USED_KEY_PREFIX + userId + ":" + step;
                    Boolean fresh = stringRedisTemplate.opsForValue()
                            .setIfAbsent(replayKey, "1", Duration.ofSeconds(PERIOD_SECONDS * 3));
                    if (!Boolean.TRUE.equals(fresh)) {
                        return false;
                    }
                }
                return true;
            }
        }
        return false;
    }

    private String generateTotp(byte[] secret, long step) {
        try {
            byte[] data = ByteBuffer.allocate(8).putLong(step).array();
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);
            int otp = binary % 1_000_000;
            return String.format("%06d", otp);
        } catch (Exception ex) {
            throw new IllegalStateException("TOTP 计算失败", ex);
        }
    }

    private String encodeBase32(byte[] data) {
        StringBuilder out = new StringBuilder();
        int buffer = 0, bitsLeft = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                out.append(BASE32_ALPHABET.charAt((buffer >> (bitsLeft - 5)) & 0x1F));
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            out.append(BASE32_ALPHABET.charAt((buffer << (5 - bitsLeft)) & 0x1F));
        }
        return out.toString();
    }

    private byte[] decodeBase32(String base32) {
        String clean = base32.replace("=", "").replace(" ", "").toUpperCase();
        byte[] out = new byte[clean.length() * 5 / 8];
        int buffer = 0, bitsLeft = 0, index = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = BASE32_ALPHABET.indexOf(clean.charAt(i));
            if (val < 0) continue;
            buffer = (buffer << 5) | val;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[index++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out;
    }

    private String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
