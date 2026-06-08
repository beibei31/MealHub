package com.mealhub.ratelimit;

import com.mealhub.config.props.SeckillRateLimitProperties;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.seckill.SeckillCircuitBreaker;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RateLimitAspectTest {
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private final SeckillRateLimitProperties properties = new SeckillRateLimitProperties(10, 5);
    private final SeckillCircuitBreaker circuitBreaker = mock(SeckillCircuitBreaker.class);
    private final BizMetrics bizMetrics = mock(BizMetrics.class);
    private final RateLimitAspect aspect = new RateLimitAspect(stringRedisTemplate, properties, circuitBreaker, bizMetrics);
    private final ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
    private final RateLimit rateLimit = mock(RateLimit.class);

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void allowsRequestWhenLuaScriptReturnsAllowed() throws Throwable {
        request("/api/seckill/1");
        when(rateLimit.windowSeconds()).thenReturn(10);
        when(rateLimit.maxRequests()).thenReturn(20);
        when(rateLimit.keyType()).thenReturn(RateLimitKeyType.IP_USER);
        when(joinPoint.getArgs()).thenReturn(new Object[]{new RequestBody(1001L)});
        when(joinPoint.proceed()).thenReturn("ok");
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class),
                eq(List.of("rl:ipuser:/api/seckill/1:127.0.0.1:1001")),
                anyString(), eq("10000"), eq("5"), eq("15"), anyString()))
                .thenReturn(1L);

        Object result = aspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("ok");
        verify(joinPoint).proceed();
    }

    @Test
    void blocksRequestWhenLuaScriptReturnsRejected() {
        request("/api/seckill/1");
        when(rateLimit.windowSeconds()).thenReturn(10);
        when(rateLimit.maxRequests()).thenReturn(20);
        when(rateLimit.keyType()).thenReturn(RateLimitKeyType.IP_USER);
        when(rateLimit.message()).thenReturn("too frequent");
        when(joinPoint.getArgs()).thenReturn(new Object[]{new RequestBody(1001L)});
        when(stringRedisTemplate.execute(
                any(DefaultRedisScript.class),
                eq(List.of("rl:ipuser:/api/seckill/1:127.0.0.1:1001")),
                anyString(), eq("10000"), eq("5"), eq("15"), anyString()))
                .thenReturn(0L);

        assertThatThrownBy(() -> aspect.around(joinPoint, rateLimit))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("too frequent");
        verify(bizMetrics).incRateLimitBlocked();
    }

    private void request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(uri);
        request.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private record RequestBody(Long userId) {
    }
}
