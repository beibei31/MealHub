package com.mealhub.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class BizMetrics {
    private final Counter seckillSuccess;
    private final Counter seckillFail;
    private final Counter orderCreated;
    private final Counter orderCancelledTimeout;
    private final Counter rateLimitBlocked;
    private final Counter voucherDbQuery;
    private final Counter mqCompensationDeadLetter;
    private final Counter seckillReconcileMismatch;

    public BizMetrics(MeterRegistry registry) {
        this.seckillSuccess = Counter.builder("mealhub.seckill.success").register(registry);
        this.seckillFail = Counter.builder("mealhub.seckill.fail").register(registry);
        this.orderCreated = Counter.builder("mealhub.order.created").register(registry);
        this.orderCancelledTimeout = Counter.builder("mealhub.order.cancel.timeout").register(registry);
        this.rateLimitBlocked = Counter.builder("mealhub.ratelimit.blocked").register(registry);
        this.voucherDbQuery = Counter.builder("mealhub.voucher.db.query").register(registry);
        this.mqCompensationDeadLetter = Counter.builder("mealhub.mq.compensation.deadletter").register(registry);
        this.seckillReconcileMismatch = Counter.builder("mealhub.seckill.reconcile.mismatch").register(registry);
    }

    public void incSeckillSuccess() { seckillSuccess.increment(); }
    public void incSeckillFail() { seckillFail.increment(); }
    public void incOrderCreated() { orderCreated.increment(); }
    public void incOrderCancelledTimeout() { orderCancelledTimeout.increment(); }
    public void incRateLimitBlocked() { rateLimitBlocked.increment(); }
    public void incVoucherDbQuery() { voucherDbQuery.increment(); }
    public void incMqCompensationDeadLetter() { mqCompensationDeadLetter.increment(); }
    public void incSeckillReconcileMismatch() { seckillReconcileMismatch.increment(); }
}
