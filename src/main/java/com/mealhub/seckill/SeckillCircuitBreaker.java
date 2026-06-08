package com.mealhub.seckill;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 秒杀链路 Redis 熔断器。
 *
 * <h3>状态机</h3>
 * <pre>
 *   CLOSED ──连续失败>=threshold──→ OPEN
 *   OPEN   ──超过 cooldownMs × 2^probeFailures ──→ HALF_OPEN
 *   HALF_OPEN ──探测成功──→ CLOSED（重置 probeFailures）
 *   HALF_OPEN ──探测失败──→ OPEN（probeFailures++，冷却翻倍）
 * </pre>
 *
 * <p>探测冷却指数退避：15s → 30s → 60s → 120s → 120s...（封顶 2 分钟）</p>
 * <p>CLOSED 状态下每次成功会重置失败计数器，避免偶发网络抖动累积触发熔断。</p>
 */
@Slf4j
@Component
public class SeckillCircuitBreaker {

    private static final int DEFAULT_THRESHOLD = 3;
    private static final long DEFAULT_COOLDOWN_MS = 15_000;

    private final int threshold;
    private final long cooldownMs;

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicInteger probeFailures = new AtomicInteger(0);
    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicBoolean probeInFlight = new AtomicBoolean(false);
    private volatile long openedAt = 0;
    private volatile long effectiveCooldownMs;

    public SeckillCircuitBreaker() {
        this(DEFAULT_THRESHOLD, DEFAULT_COOLDOWN_MS);
    }

    public SeckillCircuitBreaker(int threshold, long cooldownMs) {
        this.threshold = threshold;
        this.cooldownMs = cooldownMs;
        this.effectiveCooldownMs = cooldownMs;
    }

    // ──────────────────────────── 状态查询 ────────────────────────────

    public State currentState() {
        State s = state.get();
        if (s == State.OPEN && System.currentTimeMillis() - openedAt >= effectiveCooldownMs) {
            if (state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
                probeInFlight.set(false);
            }
            s = state.get();
        }
        return s;
    }

    public boolean isOpen() {
        return currentState() == State.OPEN;
    }

    // ──────────────────────────── 请求准入 ────────────────────────────

    /**
     * 检查是否允许请求通过。
     * <ul>
     *   <li>CLOSED → 允许</li>
     *   <li>OPEN → 拒绝</li>
     *   <li>HALF_OPEN → 只允许第一个请求（探测），其余拒绝</li>
     * </ul>
     */
    public boolean allowRequest() {
        State s = currentState();
        if (s == State.OPEN) {
            return false;
        }
        if (s == State.HALF_OPEN) {
            return probeInFlight.compareAndSet(false, true);
        }
        return true;
    }

    // ──────────────────────────── 结果上报 ────────────────────────────

    public void recordSuccess() {
        State s = state.get();
        if (s == State.HALF_OPEN && state.compareAndSet(State.HALF_OPEN, State.CLOSED)) {
            consecutiveFailures.set(0);
            probeFailures.set(0);
            effectiveCooldownMs = cooldownMs;
            log.info("Circuit breaker closed (probe succeeded)");
        } else if (s == State.CLOSED) {
            consecutiveFailures.set(0);
        }
    }

    public void recordFailure() {
        State s = state.get();
        if (s == State.HALF_OPEN) {
            state.set(State.OPEN);
            int n = probeFailures.incrementAndGet();
            // 指数退避：15s → 30s → 60s → 120s(封顶)
            effectiveCooldownMs = Math.min(cooldownMs * (1L << Math.min(n, 3)), 120_000L);
            openedAt = System.currentTimeMillis();
            log.warn("Circuit breaker re-opened (probe #{} failed, next cooldown {}s)",
                    n, effectiveCooldownMs / 1000);
            return;
        }

        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= threshold && state.compareAndSet(State.CLOSED, State.OPEN)) {
            openedAt = System.currentTimeMillis();
            log.error("Circuit breaker OPEN — {} consecutive Redis failures, cooldown {}s",
                    failures, effectiveCooldownMs / 1000);
        }
    }

    // ──────────────────────────── 枚举 ────────────────────────────

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }
}
