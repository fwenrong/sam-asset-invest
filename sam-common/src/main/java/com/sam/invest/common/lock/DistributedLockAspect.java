package com.sam.invest.common.lock;

import com.sam.invest.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.Order;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;

/**
 * 分布式并发锁切面：@Order(1) 确保锁在 Spring 事务（默认最低优先级）外层获取和释放。
 */
@Aspect
@Component
@Order(1)
@RequiredArgsConstructor
public class DistributedLockAspect {

    private final DistributedLockService lockService;
    private final ExpressionParser parser = new SpelExpressionParser();
    private final ParameterNameDiscoverer nameDiscoverer = new DefaultParameterNameDiscoverer();

    @Around("@annotation(distributedLock)")
    public Object around(ProceedingJoinPoint joinPoint, DistributedLock distributedLock) throws Throwable {
        String resolvedKey = resolveKey(joinPoint, distributedLock.key());
        String fullKey = distributedLock.prefix() + resolvedKey;
        String token = lockService.tryLock(fullKey, distributedLock.waitMs(), distributedLock.leaseMs());
        if (token == null) {
            throw new ServiceException(409, distributedLock.message());
        }
        try {
            return joinPoint.proceed();
        } finally {
            lockService.unlock(fullKey, token);
        }
    }

    private String resolveKey(ProceedingJoinPoint joinPoint, String keyExpr) {
        if (!StringUtils.hasText(keyExpr)) {
            return joinPoint.getSignature().toShortString();
        }
        if (!keyExpr.contains("#") && !keyExpr.contains("'")) {
            return keyExpr;
        }
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        String[] paramNames = nameDiscoverer.getParameterNames(method);
        Object[] args = joinPoint.getArgs();
        EvaluationContext ctx = new StandardEvaluationContext();
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length && i < args.length; i++) {
                ctx.setVariable(paramNames[i], args[i]);
            }
        }
        Object value = parser.parseExpression(keyExpr).getValue(ctx);
        return value == null ? "null" : String.valueOf(value);
    }
}
