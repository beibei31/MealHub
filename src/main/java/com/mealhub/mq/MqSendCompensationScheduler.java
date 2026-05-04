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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class MqSendCompensationScheduler {

    private static final int BATCH_PER_TICK = 50;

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

    private void retryOrderCreate() {
        for (int i = 0; i < BATCH_PER_TICK; i++) {
            String raw = stringRedisTemplate.opsForList().leftPop(MqSendCompensationService.QUEUE_ORDER_CREATE);
            if (raw == null) {
                break;
            }
            try {
                OrderCreatedEvent event = readOrderCreate(raw).data();
                rocketMQTemplate.syncSend("mealhub-order-create", event);
                log.info("MQ compensation retry succeeded topic=mealhub-order-create orderId={}", event.orderId());
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-order-create payload={}", raw, ex);
                safeRequeueOrDeadLetter(
                        MqSendCompensationService.QUEUE_ORDER_CREATE,
                        MqSendCompensationService.DLQ_ORDER_CREATE,
                        raw,
                        this::incrementOrderCreateAttempts);
                break;
            }
        }
    }

    private void retryOrderTimeout() {
        for (int i = 0; i < BATCH_PER_TICK; i++) {
            String raw = stringRedisTemplate.opsForList().leftPop(MqSendCompensationService.QUEUE_ORDER_TIMEOUT);
            if (raw == null) {
                break;
            }
            try {
                Long orderId = readLong(raw).data();
                rocketMQTemplate.syncSend(
                        "mealhub-order-timeout",
                        MessageBuilder.withPayload(orderId).build(),
                        3000,
                        mqTimeoutDelayLevel);
                log.info("MQ compensation retry succeeded topic=mealhub-order-timeout orderId={}", orderId);
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-order-timeout payload={}", raw, ex);
                safeRequeueOrDeadLetter(
                        MqSendCompensationService.QUEUE_ORDER_TIMEOUT,
                        MqSendCompensationService.DLQ_ORDER_TIMEOUT,
                        raw,
                        this::incrementLongAttempts);
                break;
            }
        }
    }

    private void retryCacheVoucher() {
        for (int i = 0; i < BATCH_PER_TICK; i++) {
            String raw = stringRedisTemplate.opsForList().leftPop(MqSendCompensationService.QUEUE_CACHE_VOUCHER);
            if (raw == null) {
                break;
            }
            try {
                Long voucherId = readLong(raw).data();
                rocketMQTemplate.syncSend("mealhub-cache-voucher-changed", new VoucherChangedEvent(voucherId));
                log.info("MQ compensation retry succeeded topic=mealhub-cache-voucher-changed voucherId={}", voucherId);
            } catch (Exception ex) {
                log.error("MQ compensation retry failed topic=mealhub-cache-voucher-changed payload={}", raw, ex);
                safeRequeueOrDeadLetter(
                        MqSendCompensationService.QUEUE_CACHE_VOUCHER,
                        MqSendCompensationService.DLQ_CACHE_VOUCHER,
                        raw,
                        this::incrementLongAttempts);
                break;
            }
        }
    }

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

    private void requeueOrDeadLetter(String queue, String dlq, String raw, RetryIncrementer incrementer) throws Exception {
        int attempts = extractAttempts(raw);
        if (attempts + 1 >= maxRetries) {
            stringRedisTemplate.opsForList().rightPush(dlq, raw);
            bizMetrics.incMqCompensationDeadLetter();
            return;
        }
        stringRedisTemplate.opsForList().rightPush(queue, incrementer.increment(raw));
    }

    private void safeRequeueOrDeadLetter(String queue, String dlq, String raw, RetryIncrementer incrementer) {
        try {
            requeueOrDeadLetter(queue, dlq, raw, incrementer);
        } catch (Exception ex) {
            log.error("MQ compensation payload parse failed, move to DLQ queue={} payload={}", dlq, raw, ex);
            stringRedisTemplate.opsForList().rightPush(dlq, raw);
            bizMetrics.incMqCompensationDeadLetter();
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

    private interface RetryIncrementer {
        String increment(String raw) throws Exception;
    }
}
