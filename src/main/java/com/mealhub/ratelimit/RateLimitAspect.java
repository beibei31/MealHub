package com.mealhub.ratelimit;

import com.mealhub.config.props.SeckillRateLimitProperties;
import com.mealhub.metrics.BizMetrics;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {
    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT;

    static {
        RATE_LIMIT_SCRIPT = new DefaultRedisScript<>();
        RATE_LIMIT_SCRIPT.setLocation(new ClassPathResource("lua/rate_limit.lua"));
        RATE_LIMIT_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;
    private final SeckillRateLimitProperties seckillRateLimitProperties;
    private final BizMetrics bizMetrics;

    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        HttpServletRequest request = currentRequest();
        String uri = request.getRequestURI();

        int windowSeconds = rateLimit.windowSeconds();
        int maxRequests = rateLimit.maxRequests();
        if (uri.startsWith("/api/seckill")) {
            windowSeconds = seckillRateLimitProperties.windowSeconds();
            maxRequests = seckillRateLimitProperties.maxRequests();
        }

        String ip = resolveIp(request);
        String userId = resolveUserId(joinPoint.getArgs());

        String key = buildKey(rateLimit.keyType(), ip, userId, uri);
        long now = Instant.now().toEpochMilli();
        String member = now + "-" + Thread.currentThread().getId();
        Long allowed = stringRedisTemplate.execute(
                RATE_LIMIT_SCRIPT,
                List.of(key),
                String.valueOf(now),
                String.valueOf(windowSeconds * 1000L),
                String.valueOf(maxRequests),
                String.valueOf(windowSeconds + 5L),
                member);
        if (allowed == null || allowed == 0L) {
            bizMetrics.incRateLimitBlocked();
            throw new IllegalStateException(rateLimit.message());
        }

        return joinPoint.proceed();
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            throw new IllegalStateException("Request context not found");
        }
        return attrs.getRequest();
    }

    private String buildKey(RateLimitKeyType keyType, String ip, String userId, String uri) {
        return switch (keyType) {
            case IP -> "rl:ip:" + uri + ":" + ip;
            case USER -> "rl:user:" + uri + ":" + userId;
            case IP_USER -> "rl:ipuser:" + uri + ":" + ip + ":" + userId;
        };
    }

    private String resolveIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return Objects.toString(request.getRemoteAddr(), "unknown-ip");
    }

    private String resolveUserId(Object[] args) {
        for (Object arg : args) {
            if (arg == null) {
                continue;
            }
            if (arg instanceof Number n) {
                return String.valueOf(n.longValue());
            }
            try {
                Method m = arg.getClass().getMethod("userId");
                Object value = m.invoke(arg);
                if (value != null) {
                    return String.valueOf(value);
                }
            } catch (Exception ignored) {
            }
            try {
                Method m = arg.getClass().getMethod("getUserId");
                Object value = m.invoke(arg);
                if (value != null) {
                    return String.valueOf(value);
                }
            } catch (Exception ignored) {
            }
        }
        return "anonymous";
    }
}
