package com.mealhub.seckill.service;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.order.domain.VoucherOrder;
import com.mealhub.order.repository.VoucherOrderRepository;
import com.mealhub.seckill.SeckillCircuitBreaker;
import com.mealhub.seckill.model.OrderCreatedEvent;
import com.mealhub.seckill.model.OrderStatusResponse;
import com.mealhub.seckill.model.SeckillOrderStatus;
import com.mealhub.seckill.model.SeckillResult;
import com.mealhub.seckill.publish.OrderEventPublisher;
import com.mealhub.seckill.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class SeckillService {
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;
    private static final String STATUS_KEY_PREFIX = "seckill:order:status:";
    private static final int STATUS_TTL_SECONDS = 300;

    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("lua/seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;
    private final IdGenerator idGenerator;
    private final OrderEventPublisher orderEventPublisher;
    private final VoucherOrderRepository voucherOrderRepository;
    private final SeckillCircuitBreaker circuitBreaker;
    private final BizMetrics bizMetrics;

    public SeckillResult trySeckill(Long voucherId, Long userId) {
        Long result;
        try {
            result = stringRedisTemplate.execute(
                    SECKILL_SCRIPT,
                    List.of(),
                    voucherId.toString(),
                    userId.toString()
            );
        } catch (Exception e) {
            circuitBreaker.recordFailure();
            throw e;
        }
        // Redis 调用成功（不管业务结果如何），记录健康
        circuitBreaker.recordSuccess();

        if (result == null) {
            bizMetrics.incSeckillFail();
            throw new IllegalStateException("Redis script execution returned null");
        }
        if (result == 1L) {
            bizMetrics.incSeckillFail();
            throw new IllegalStateException("Stock not enough");
        }
        if (result == 2L) {
            bizMetrics.incSeckillFail();
            throw new IllegalStateException("Duplicate order is not allowed");
        }

        try {
            long orderId = idGenerator.nextId();
            writePendingStatus(orderId);
            orderEventPublisher.publish(new OrderCreatedEvent(orderId, userId, voucherId));
            orderEventPublisher.publishTimeoutCheck(orderId);
            bizMetrics.incSeckillSuccess();
            return SeckillResult.pending(orderId);
        } catch (IllegalStateException e) {
            bizMetrics.incSeckillFail();
            throw e;
        }
    }

    private void writePendingStatus(Long orderId) {
        try {
            stringRedisTemplate.opsForValue().set(
                    STATUS_KEY_PREFIX + orderId,
                    SeckillOrderStatus.PENDING.name(),
                    STATUS_TTL_SECONDS,
                    TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("Failed to write PENDING status for orderId={}, polling may show UNKNOWN", orderId, e);
        }
    }

    public OrderStatusResponse queryOrderStatus(Long orderId) {
        Optional<VoucherOrder> order = voucherOrderRepository.findById(orderId);
        if (order.isPresent()) {
            return new OrderStatusResponse(orderId, SeckillOrderStatus.SUCCESS, "抢购成功");
        }

        String status = stringRedisTemplate.opsForValue().get(STATUS_KEY_PREFIX + orderId);
        if (SeckillOrderStatus.CANCELLED.name().equals(status)) {
            return new OrderStatusResponse(orderId, SeckillOrderStatus.CANCELLED, "订单已取消");
        }
        if (SeckillOrderStatus.PENDING.name().equals(status)) {
            return new OrderStatusResponse(orderId, SeckillOrderStatus.PENDING, "排队处理中");
        }
        return new OrderStatusResponse(orderId, SeckillOrderStatus.UNKNOWN, "订单不存在");
    }

    public void setStock(Long voucherId, Integer stock) {
        stringRedisTemplate.opsForValue().set(stockKey(voucherId), String.valueOf(stock));
    }

    private String stockKey(Long voucherId) {
        return "seckill:stock:" + voucherId;
    }
}
