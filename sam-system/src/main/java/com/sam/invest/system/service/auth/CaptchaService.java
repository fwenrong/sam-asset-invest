package com.sam.invest.system.service.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

/**
 * SVG 矢量图形验证码服务（零系统字体依赖，兼容无头 Linux/Windows Docker，答案存 Redis 一次性消费）。
 */
@Service
@RequiredArgsConstructor
public class CaptchaService {

    private static final String KEY_PREFIX = "sam:auth:captcha:";
    private static final char[] CHARS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789".toCharArray();
    private static final String[] PALETTE = {"#1d4ed8", "#0f172a", "#0369a1", "#0f766e", "#b45309"};

    private final StringRedisTemplate stringRedisTemplate;
    private final SecureRandom random = new SecureRandom();

    @Value("${sam.security.login.captcha-ttl-seconds:120}")
    private long ttlSeconds;

    @Value("${sam.security.login.captcha-test-bypass:false}")
    private boolean testBypass;

    @Value("${sam.security.login.captcha-test-code:9999}")
    private String testCode;

    public CaptchaImage generate() {
        String codeStr;
        if (testBypass && StringUtils.hasText(testCode)) {
            codeStr = testCode.trim();
        } else {
            StringBuilder code = new StringBuilder(4);
            for (int i = 0; i < 4; i++) {
                code.append(CHARS[random.nextInt(CHARS.length)]);
            }
            codeStr = code.toString();
        }
        String captchaId = UUID.randomUUID().toString().replace("-", "");
        stringRedisTemplate.opsForValue().set(
                KEY_PREFIX + captchaId,
                codeStr,
                Duration.ofSeconds(Math.max(30L, ttlSeconds)));
        return new CaptchaImage(captchaId, buildSvgDataUri(codeStr), testBypass ? codeStr : null);
    }

    public boolean verifyAndConsume(String captchaId, String inputCode) {
        if (!StringUtils.hasText(inputCode)) {
            return false;
        }
        if (testBypass && StringUtils.hasText(testCode) && testCode.trim().equalsIgnoreCase(inputCode.trim())) {
            if (StringUtils.hasText(captchaId)) {
                stringRedisTemplate.opsForValue().getAndDelete(KEY_PREFIX + captchaId.trim());
            }
            return true;
        }
        if (!StringUtils.hasText(captchaId)) {
            return false;
        }
        String expected = stringRedisTemplate.opsForValue().getAndDelete(KEY_PREFIX + captchaId.trim());
        return expected != null && expected.equalsIgnoreCase(inputCode.trim());
    }

    private String buildSvgDataUri(String code) {
        StringBuilder svg = new StringBuilder();
        svg.append("<svg xmlns='http://www.w3.org/2000/svg' width='128' height='42' viewBox='0 0 128 42'>");
        svg.append("<rect width='128' height='42' rx='6' fill='#f8fafc' stroke='#cbd5e1'/>");
        for (int i = 0; i < 4; i++) {
            int x1 = random.nextInt(30);
            int y1 = random.nextInt(42);
            int x2 = 95 + random.nextInt(33);
            int y2 = random.nextInt(42);
            String c = PALETTE[random.nextInt(PALETTE.length)];
            svg.append("<line x1='").append(x1).append("' y1='").append(y1)
                    .append("' x2='").append(x2).append("' y2='").append(y2)
                    .append("' stroke='").append(c).append("' stroke-opacity='0.28' stroke-width='1.3'/>");
        }
        for (int i = 0; i < 14; i++) {
            int cx = 6 + random.nextInt(116);
            int cy = 5 + random.nextInt(32);
            svg.append("<circle cx='").append(cx).append("' cy='").append(cy)
                    .append("' r='1' fill='#64748b' fill-opacity='0.38'/>");
        }
        for (int i = 0; i < code.length(); i++) {
            int x = 16 + i * 26 + random.nextInt(5);
            int y = 27 + random.nextInt(6) - 3;
            int rot = random.nextInt(28) - 14;
            String color = PALETTE[random.nextInt(PALETTE.length)];
            svg.append("<text x='").append(x).append("' y='").append(y)
                    .append("' fill='").append(color)
                    .append("' font-family='monospace' font-size='22' font-weight='700'")
                    .append(" transform='rotate(").append(rot).append(" ").append(x).append(" ").append(y).append(")'>")
                    .append(code.charAt(i)).append("</text>");
        }
        svg.append("</svg>");
        String b64 = Base64.getEncoder().encodeToString(svg.toString().getBytes(StandardCharsets.UTF_8));
        return "data:image/svg+xml;base64," + b64;
    }

    public record CaptchaImage(String captchaId, String imageBase64, String defaultCode) {
    }
}
