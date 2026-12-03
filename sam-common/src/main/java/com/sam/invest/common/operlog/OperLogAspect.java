package com.sam.invest.common.operlog;

import cn.dev33.satoken.stp.StpUtil;
import com.sam.invest.common.exception.ServiceException;
import com.sam.invest.common.pojo.CommonResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 操作审计日志切面：记录成功与异常操作，自动脱敏敏感凭据。
 */
@Slf4j
@Aspect
@Component
@Order(2)
@RequiredArgsConstructor
public class OperLogAspect {

    private static final int MAX_PARAMS_LEN = 2000;
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "oldpassword", "newpassword", "confirmpassword",
            "mfasecret", "secret", "token", "tokenvalue", "accesstoken"
    );

    private final ObjectProvider<OperLogWriter> operLogWriterProvider;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Around("@annotation(operLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperLog operLog) throws Throwable {
        OperLogWriter writer = operLogWriterProvider.getIfAvailable();
        if (writer == null) {
            return joinPoint.proceed();
        }
        long startNs = System.nanoTime();
        Long preUserId = safeCurrentUserId();
        String fallbackUsername = extractUsernameFromArgs(joinPoint.getArgs());
        String ip = resolveClientIp();
        String methodName = joinPoint.getSignature().getDeclaringType().getSimpleName()
                + "." + joinPoint.getSignature().getName();
        String paramsJson = operLog.recordParams() ? serializeMaskedParams(joinPoint.getArgs()) : null;

        int resultCode = 0;
        Object result = null;
        try {
            result = joinPoint.proceed();
            if (result instanceof CommonResult<?> cr && cr.getCode() != null) {
                resultCode = cr.getCode();
            }
            return result;
        } catch (ServiceException ex) {
            resultCode = ex.getCode();
            throw ex;
        } catch (Throwable ex) {
            resultCode = 500;
            throw ex;
        } finally {
            try {
                // 登录接口在 proceed 之后才建立会话，登出接口则在 proceed 之前有会话
                Long postUserId = safeCurrentUserId();
                Long finalUserId = postUserId != null ? postUserId : preUserId;
                int durationMs = (int) ((System.nanoTime() - startNs) / 1_000_000L);
                writer.write(new OperLogRecord(
                        finalUserId,
                        fallbackUsername,
                        operLog.module(),
                        operLog.operation(),
                        truncate(methodName, 190),
                        paramsJson,
                        resultCode,
                        ip,
                        durationMs,
                        LocalDateTime.now()));
            } catch (Exception logEx) {
                log.warn("[OperLogAspect] 写入操作日志失败: {}", logEx.getMessage());
            }
        }
    }

    private Long safeCurrentUserId() {
        try {
            Object id = StpUtil.getLoginIdDefaultNull();
            if (id == null) {
                return null;
            }
            return Long.parseLong(String.valueOf(id));
        } catch (Exception ex) {
            return null;
        }
    }

    private String extractUsernameFromArgs(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg == null || isIgnoredType(arg)) {
                continue;
            }
            try {
                Method m = arg.getClass().getMethod("getUsername");
                Object val = m.invoke(arg);
                if (val != null && StringUtils.hasText(String.valueOf(val))) {
                    return String.valueOf(val);
                }
            } catch (Exception ignored) {
                // 非含 username 的参数跳过
            }
        }
        return null;
    }

    private String serializeMaskedParams(Object[] args) {
        if (args == null || args.length == 0) {
            return null;
        }
        List<Object> printable = new ArrayList<>();
        for (Object arg : args) {
            if (arg != null && !isIgnoredType(arg)) {
                printable.add(arg);
            }
        }
        if (printable.isEmpty()) {
            return null;
        }
        try {
            Object raw = printable.size() == 1 ? printable.get(0) : printable;
            JsonNode tree = jsonMapper.valueToTree(raw);
            maskNode(tree);
            return truncate(jsonMapper.writeValueAsString(tree), MAX_PARAMS_LEN);
        } catch (Exception ex) {
            return null;
        }
    }

    private void maskNode(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node instanceof ObjectNode obj) {
            List<String> keys = new ArrayList<>();
            obj.propertyNames().forEach(keys::add);
            for (String key : keys) {
                String lower = key.toLowerCase(Locale.ROOT);
                if (SENSITIVE_KEYS.contains(lower)
                        || lower.contains("password")
                        || lower.contains("secret")) {
                    obj.put(key, "******");
                } else {
                    maskNode(obj.get(key));
                }
            }
        } else if (node instanceof ArrayNode arr) {
            for (JsonNode child : arr) {
                maskNode(child);
            }
        }
    }

    private boolean isIgnoredType(Object obj) {
        return obj instanceof HttpServletRequest
                || obj instanceof HttpServletResponse
                || obj instanceof MultipartFile
                || obj instanceof BindingResult;
    }

    private String resolveClientIp() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return null;
            }
            HttpServletRequest req = attrs.getRequest();
            String xff = req.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(xff)) {
                return truncate(xff.split(",")[0].trim(), 48);
            }
            String xri = req.getHeader("X-Real-IP");
            if (StringUtils.hasText(xri)) {
                return truncate(xri.trim(), 48);
            }
            return truncate(req.getRemoteAddr(), 48);
        } catch (Exception ex) {
            return null;
        }
    }

    private String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return s.substring(0, max);
    }
}
