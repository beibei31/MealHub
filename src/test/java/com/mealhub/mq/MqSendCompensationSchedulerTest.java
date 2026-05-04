package com.mealhub.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.seckill.model.OrderCreatedEvent;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MqSendCompensationSchedulerTest {
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private final ListOperations<String, String> listOperations = mock(ListOperations.class);
    private final RocketMQTemplate rocketMQTemplate = mock(RocketMQTemplate.class);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final BizMetrics bizMetrics = mock(BizMetrics.class);

    @Test
    void requeuesFailedMessageWithIncrementedAttemptBeforeMaxRetries() throws Exception {
        MqSendCompensationScheduler scheduler = scheduler(3);
        OrderCreatedEvent event = new OrderCreatedEvent(1L, 1001L, 10L);
        String raw = MqSendCompensationService.toPayload(objectMapper, event, 0);

        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_ORDER_CREATE)).thenReturn(raw, (String) null);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_ORDER_TIMEOUT)).thenReturn(null);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_CACHE_VOUCHER)).thenReturn(null);
        when(rocketMQTemplate.syncSend(eq("mealhub-order-create"), any(OrderCreatedEvent.class)))
                .thenThrow(new RuntimeException("broker down"));

        scheduler.retryCompensationQueues();

        verify(listOperations).rightPush(
                eq(MqSendCompensationService.QUEUE_ORDER_CREATE),
                eq(MqSendCompensationService.toPayload(objectMapper, event, 1)));
        verify(listOperations, never()).rightPush(eq(MqSendCompensationService.DLQ_ORDER_CREATE), any());
    }

    @Test
    void movesFailedMessageToDeadLetterQueueAfterMaxRetries() throws Exception {
        MqSendCompensationScheduler scheduler = scheduler(3);
        OrderCreatedEvent event = new OrderCreatedEvent(1L, 1001L, 10L);
        String raw = MqSendCompensationService.toPayload(objectMapper, event, 2);

        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_ORDER_CREATE)).thenReturn(raw, (String) null);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_ORDER_TIMEOUT)).thenReturn(null);
        when(listOperations.leftPop(MqSendCompensationService.QUEUE_CACHE_VOUCHER)).thenReturn(null);
        when(rocketMQTemplate.syncSend(eq("mealhub-order-create"), any(OrderCreatedEvent.class)))
                .thenThrow(new RuntimeException("broker down"));

        scheduler.retryCompensationQueues();

        verify(listOperations).rightPush(eq(MqSendCompensationService.DLQ_ORDER_CREATE), eq(raw));
        verify(bizMetrics).incMqCompensationDeadLetter();
    }

    private MqSendCompensationScheduler scheduler(int maxRetries) {
        MqSendCompensationScheduler scheduler = new MqSendCompensationScheduler(
                stringRedisTemplate,
                rocketMQTemplate,
                objectMapper,
                bizMetrics);
        ReflectionTestUtils.setField(scheduler, "maxRetries", maxRetries);
        ReflectionTestUtils.setField(scheduler, "mqTimeoutDelayLevel", 14);
        return scheduler;
    }
}
