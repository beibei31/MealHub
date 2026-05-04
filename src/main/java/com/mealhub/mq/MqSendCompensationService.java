package com.mealhub.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * MQ 异步发送失败时的补偿入队：Redis List，供 {@link MqSendCompensationScheduler} 定时重试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class MqSendCompensationService {

    public static final String QUEUE_ORDER_CREATE = "mealhub:mq:compensate:order-create";
    public static final String QUEUE_ORDER_TIMEOUT = "mealhub:mq:compensate:order-timeout";
    public static final String QUEUE_CACHE_VOUCHER = "mealhub:mq:compensate:cache-voucher";
    public static final String DLQ_ORDER_CREATE = "mealhub:mq:dlq:order-create";
    public static final String DLQ_ORDER_TIMEOUT = "mealhub:mq:dlq:order-timeout";
    public static final String DLQ_CACHE_VOUCHER = "mealhub:mq:dlq:cache-voucher";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public void enqueueFailedOrderCreate(OrderCreatedEvent event) {
        try {
            String json = toPayload(objectMapper, event, 0);
            stringRedisTemplate.opsForList().rightPush(QUEUE_ORDER_CREATE, json);
        } catch (JsonProcessingException e) {
            log.error("[严重] 异步下单消息补偿入队序列化失败 orderId={}", event.orderId(), e);
        }
    }

    public void enqueueFailedOrderTimeout(Long orderId) {
        stringRedisTemplate.opsForList().rightPush(QUEUE_ORDER_TIMEOUT, toPayload(orderId, 0));
    }

    public void enqueueFailedCacheVoucher(Long voucherId) {
        stringRedisTemplate.opsForList().rightPush(QUEUE_CACHE_VOUCHER, toPayload(voucherId, 0));
    }

    static String toPayload(ObjectMapper objectMapper, OrderCreatedEvent event, int attempts) throws JsonProcessingException {
        return objectMapper.writeValueAsString(new RetryPayload<>(event, attempts));
    }

    static String toPayload(Long id, int attempts) {
        return "{\"data\":" + id + ",\"attempts\":" + attempts + "}";
    }

    public record RetryPayload<T>(T data, int attempts) {
    }
}
