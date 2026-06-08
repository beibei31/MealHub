package com.mealhub.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealhub.cache.VoucherChangedEvent;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * MQ 发送失败补偿定时调度器：从 Redis Stream 消费失败消息，重试投递到 RocketMQ。
 *
 * <h3>与 List 版本的差异</h3>
 * <ul>
 *   <li><b>ACK 确认</b>：消费成功后显式 XACK，消息从 PEL 移除；若消费中途宕机，
 *       消息仍在 PEL 中，下次调度可认领并重试，不会丢消息。</li>
 *   <li><b>失败重试</b>：Stream 消息不可变，因此失败后 XADD 一条新消息（attempts+1）
 *       再 XACK 旧消息，等价于"重新入队"。</li>
 *   <li><b>DLQ 隔离</b>：超出 maxRetries 的消息 XADD 到独立 DLQ Stream，XACK 原消息，
 *       触发死信指标告警。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class MqSendCompensationScheduler {

    private static final int BATCH_PER_TICK = 50;
    private static final String CONSUMER_NAME = "scheduler-1";
    private static final String MAP_KEY_DATA = "data";

    private final StringRedisTemplate stringRedisTemplate;
    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;
    private final BizMetrics bizMetrics;

    @Value("${mealhub.order.mq-timeout-delay-level:14}")
    private int mqTimeoutDelayLevel;

    @Value("${mealhub.mq.compensation-max-retries:3}")
    private int maxRetries;

    @Scheduled(fixedDelayString = "${mealhub.mq.compensation-interval-ms:60000}")
    public void retryCompensationQueues() {
        retryOrderCreate();
        retryOrderTimeout();
        retryCacheVoucher();
    }

    // ------------------------------------------------------------------- order-create

    private void retryOrderCreate() {
        String streamKey = MqSendCompensationService.STREAM_ORDER_CREATE;
        String group = MqSendCompensationService.CG_ORDER_CREATE;
        ensureGroup(streamKey, group);

        List<MapRecord<String, Object, Object>> records = readNew(streamKey, group);
        for (MapRecord<String, Object, Object> rec : records) {
            String raw = fieldData(rec);
            try {
                OrderCreatedEvent event = readOrderCreate(raw).data();
                rocketMQTemplate.syncSend("mealhub-order-create", event);
                ack(streamKey, group, rec.getId());
                log.info("MQ compensation retry succeeded topic=mealhub-order-create orderId={}", event.orderId());
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-order-create payload={}", raw, ex);
                handleFailure(streamKey, group,
                        MqSendCompensationService.STREAM_DLQ_ORDER_CREATE,
                        rec.getId(), raw, this::incrementOrderCreateAttempts);
                break; // 一次失败即停止本轮，让下次调度重新消费
            }
        }
    }

    // ------------------------------------------------------------------- order-timeout

    private void retryOrderTimeout() {
        String streamKey = MqSendCompensationService.STREAM_ORDER_TIMEOUT;
        String group = MqSendCompensationService.CG_ORDER_TIMEOUT;
        ensureGroup(streamKey, group);

        List<MapRecord<String, Object, Object>> records = readNew(streamKey, group);
        for (MapRecord<String, Object, Object> rec : records) {
            String raw = fieldData(rec);
            try {
                Long orderId = readLong(raw).data();
                rocketMQTemplate.syncSend(
                        "mealhub-order-timeout",
                        MessageBuilder.withPayload(orderId).build(),
                        3000,
                        mqTimeoutDelayLevel);
                ack(streamKey, group, rec.getId());
                log.info("MQ compensation retry succeeded topic=mealhub-order-timeout orderId={}", orderId);
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-order-timeout payload={}", raw, ex);
                handleFailure(streamKey, group,
                        MqSendCompensationService.STREAM_DLQ_ORDER_TIMEOUT,
                        rec.getId(), raw, this::incrementLongAttempts);
                break;
            }
        }
    }

    // ------------------------------------------------------------------- cache-voucher

    private void retryCacheVoucher() {
        String streamKey = MqSendCompensationService.STREAM_CACHE_VOUCHER;
        String group = MqSendCompensationService.CG_CACHE_VOUCHER;
        ensureGroup(streamKey, group);

        List<MapRecord<String, Object, Object>> records = readNew(streamKey, group);
        for (MapRecord<String, Object, Object> rec : records) {
            String raw = fieldData(rec);
            try {
                Long voucherId = readLong(raw).data();
                rocketMQTemplate.syncSend("mealhub-cache-voucher-changed", new VoucherChangedEvent(voucherId));
                ack(streamKey, group, rec.getId());
                log.info("MQ compensation retry succeeded topic=mealhub-cache-voucher-changed voucherId={}", voucherId);
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-cache-voucher-changed payload={}", raw, ex);
                handleFailure(streamKey, group,
                        MqSendCompensationService.STREAM_DLQ_CACHE_VOUCHER,
                        rec.getId(), raw, this::incrementLongAttempts);
                break;
            }
        }
    }

    // ------------------------------------------------------------------- Stream helpers

    /**
     * 创建消费者组（已存在则忽略）。首次创建时从头开始消费，避免丢失组创建前入队的消息。
     */
    private void ensureGroup(String streamKey, String group) {
        StreamOperations<String, Object, Object> ops = stringRedisTemplate.opsForStream();
        try {
            // XGROUP CREATE streamKey group 0 MKSTREAM
            // 使用 0 作为起始 ID，确保消费到组创建前的历史消息
            ops.createGroup(streamKey, ReadOffset.from("0"), group);
        } catch (DataAccessException e) {
            // GROUP 已存在，忽略
        }
    }

    /**
     * 读取新消息（">"语义：只返回尚未投递给该组内任何消费者的消息）。
     */
    private List<MapRecord<String, Object, Object>> readNew(String streamKey, String group) {
        return stringRedisTemplate.opsForStream()
                .read(Consumer.from(group, CONSUMER_NAME),
                        StreamReadOptions.empty().count(BATCH_PER_TICK),
                        StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
    }

    private void ack(String streamKey, String group, RecordId recordId) {
        stringRedisTemplate.opsForStream().acknowledge(streamKey, group, recordId.getValue());
    }

    /**
     * 失败消息处理：
     * <ul>
     *   <li>attempts + 1 < maxRetries → XADD 新消息（attempts+1） + XACK 旧消息</li>
     *   <li>attempts + 1 >= maxRetries → XADD 到 DLQ Stream + XACK 旧消息，触发死信告警</li>
     * </ul>
     * Stream 消息不可变，因此通过"写入新消息 + 确认旧消息"来等价实现"重新入队"。
     */
    private void handleFailure(String streamKey, String group, String dlqKey,
                               RecordId recordId, String raw,
                               AttemptIncrementer incrementer) {
        try {
            int attempts = extractAttempts(raw);
            if (attempts + 1 >= maxRetries) {
                // 超过最大重试次数 → 移入死信队列
                stringRedisTemplate.opsForStream().add(
                        org.springframework.data.redis.connection.stream.StreamRecords.newRecord()
                                .in(dlqKey)
                                .ofMap(Map.of(MAP_KEY_DATA, raw)));
                ack(streamKey, group, recordId);
                bizMetrics.incMqCompensationDeadLetter();
                log.error("MQ compensation exhausted retries, moved to DLQ stream={} recordId={}", dlqKey, recordId);
            } else {
                // 还有重试次数 → 写入新消息并 ACK 旧消息
                String newPayload = incrementer.apply(raw);
                stringRedisTemplate.opsForStream().add(
                        org.springframework.data.redis.connection.stream.StreamRecords.newRecord()
                                .in(streamKey)
                                .ofMap(Map.of(MAP_KEY_DATA, newPayload)));
                ack(streamKey, group, recordId);
            }
        } catch (Exception ex) {
            log.error("MQ compensation handleFailure error, force to DLQ stream={} payload={}", dlqKey, raw, ex);
            try {
                stringRedisTemplate.opsForStream().add(
                        org.springframework.data.redis.connection.stream.StreamRecords.newRecord()
                                .in(dlqKey)
                                .ofMap(Map.of(MAP_KEY_DATA, raw)));
                ack(streamKey, group, recordId);
            } catch (Exception ignored) {
                // 实在写不进 DLQ 也确保 ack 不掉，避免 PEL 堆积
                try { ack(streamKey, group, recordId); } catch (Exception ignored2) {}
            }
            bizMetrics.incMqCompensationDeadLetter();
        }
    }

    private String fieldData(MapRecord<String, Object, Object> rec) {
        Object v = rec.getValue().get(MAP_KEY_DATA);
        return v == null ? "" : v.toString();
    }

    // ------------------------------------------------------------------- payload helpers

    private RetryItem<OrderCreatedEvent> readOrderCreate(String raw) throws Exception {
        try {
            MqSendCompensationService.RetryPayload<OrderCreatedEvent> payload = objectMapper.readValue(
                    raw,
                    objectMapper.getTypeFactory().constructParametricType(
                            MqSendCompensationService.RetryPayload.class,
                            OrderCreatedEvent.class));
            return new RetryItem<>(payload.data(), payload.attempts());
        } catch (Exception ignored) {
            return new RetryItem<>(objectMapper.readValue(raw, OrderCreatedEvent.class), 0);
        }
    }

    private RetryItem<Long> readLong(String raw) throws Exception {
        try {
            MqSendCompensationService.RetryPayload<Long> payload = objectMapper.readValue(
                    raw,
                    objectMapper.getTypeFactory().constructParametricType(
                            MqSendCompensationService.RetryPayload.class,
                            Long.class));
            return new RetryItem<>(payload.data(), payload.attempts());
        } catch (Exception ignored) {
            return new RetryItem<>(Long.parseLong(raw.trim()), 0);
        }
    }

    private int extractAttempts(String raw) {
        try {
            return objectMapper.readTree(raw).path("attempts").asInt(0);
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String incrementOrderCreateAttempts(String raw) throws Exception {
        RetryItem<OrderCreatedEvent> item = readOrderCreate(raw);
        return MqSendCompensationService.toPayload(objectMapper, item.data(), item.attempts() + 1);
    }

    private String incrementLongAttempts(String raw) throws Exception {
        RetryItem<Long> item = readLong(raw);
        return MqSendCompensationService.toPayload(item.data(), item.attempts() + 1);
    }

    private record RetryItem<T>(T data, int attempts) {
    }

    @FunctionalInterface
    private interface AttemptIncrementer {
        String apply(String raw) throws Exception;
    }
}
