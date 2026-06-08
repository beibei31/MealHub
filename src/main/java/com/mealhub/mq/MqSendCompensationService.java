package com.mealhub.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * MQ 异步发送失败时的补偿入队：Redis Stream，供 {@link MqSendCompensationScheduler} 定时消费 + ACK。
 * <p>
 * 相比 List：Stream 支持消费者组 ACK 确认，不会因消费中途宕机而丢消息；配合 PEL 可实现消息回溯。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class MqSendCompensationService {

    public static final String STREAM_ORDER_CREATE = "mealhub:mq:stream:order-create";
    public static final String STREAM_ORDER_TIMEOUT = "mealhub:mq:stream:order-timeout";
    public static final String STREAM_CACHE_VOUCHER = "mealhub:mq:stream:cache-voucher";
    public static final String STREAM_DLQ_ORDER_CREATE = "mealhub:mq:stream:dlq:order-create";
    public static final String STREAM_DLQ_ORDER_TIMEOUT = "mealhub:mq:stream:dlq:order-timeout";
    public static final String STREAM_DLQ_CACHE_VOUCHER = "mealhub:mq:stream:dlq:cache-voucher";

    public static final String CG_ORDER_CREATE = "mealhub:mq:cg:order-create";
    public static final String CG_ORDER_TIMEOUT = "mealhub:mq:cg:order-timeout";
    public static final String CG_CACHE_VOUCHER = "mealhub:mq:cg:cache-voucher";

    private static final String MAP_KEY_DATA = "data";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public void enqueueFailedOrderCreate(OrderCreatedEvent event) {
        try {
            String json = toPayload(objectMapper, event, 0);
            stringRedisTemplate.opsForStream().add(
                    StreamRecords.newRecord()
                            .in(STREAM_ORDER_CREATE)
                            .ofMap(Map.of(MAP_KEY_DATA, json)));
        } catch (JsonProcessingException e) {
            log.error("[严重] 异步下单消息补偿入队序列化失败 orderId={}", event.orderId(), e);
        }
    }

    public void enqueueFailedOrderTimeout(Long orderId) {
        stringRedisTemplate.opsForStream().add(
                StreamRecords.newRecord()
                        .in(STREAM_ORDER_TIMEOUT)
                        .ofMap(Map.of(MAP_KEY_DATA, toPayload(orderId, 0))));
    }

    public void enqueueFailedCacheVoucher(Long voucherId) {
        stringRedisTemplate.opsForStream().add(
                StreamRecords.newRecord()
                        .in(STREAM_CACHE_VOUCHER)
                        .ofMap(Map.of(MAP_KEY_DATA, toPayload(voucherId, 0))));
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
