package com.mealhub.seckill.service;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.seckill.model.OrderCreatedEvent;
import com.mealhub.seckill.publish.OrderEventPublisher;
import com.mealhub.seckill.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class SeckillService {
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;

    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("lua/seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate stringRedisTemplate;
    private final IdGenerator idGenerator;
    private final OrderEventPublisher orderEventPublisher;
    private final BizMetrics bizMetrics;

    public Long trySeckill(Long voucherId, Long userId) {
        try {
            Long result = stringRedisTemplate.execute(
                    SECKILL_SCRIPT,
                    List.of(),
                    voucherId.toString(),
                    userId.toString()
            );

            if (result == null) {
                throw new IllegalStateException("Redis script execution returned null");
            }
            if (result == 1L) {
                throw new IllegalStateException("Stock not enough");
            }
            if (result == 2L) {
                throw new IllegalStateException("Duplicate order is not allowed");
            }

            long orderId = idGenerator.nextId();
            orderEventPublisher.publish(new OrderCreatedEvent(orderId, userId, voucherId));
            orderEventPublisher.publishTimeoutCheck(orderId);
            bizMetrics.incSeckillSuccess();
            return orderId;
        } catch (IllegalStateException e) {
            bizMetrics.incSeckillFail();
            throw e;
        }
    }

    public void setStock(Long voucherId, Integer stock) {
        stringRedisTemplate.opsForValue().set(stockKey(voucherId), String.valueOf(stock));
    }

    private String stockKey(Long voucherId) {
        return "seckill:stock:" + voucherId;
    }
}
