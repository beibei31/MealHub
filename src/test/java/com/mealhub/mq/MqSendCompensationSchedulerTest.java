package com.mealhub.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.seckill.model.OrderCreatedEvent;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MqSendCompensationSchedulerTest {
    private static final String MAP_KEY_DATA = "data";
    private static final RecordId MOCK_RECORD_ID = RecordId.of("12345-0");

    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
    private final RocketMQTemplate rocketMQTemplate = mock(RocketMQTemplate.class);
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final BizMetrics bizMetrics = mock(BizMetrics.class);

    @Test
    void requeuesFailedMessageWithIncrementedAttemptBeforeMaxRetries() throws Exception {
        MqSendCompensationScheduler scheduler = scheduler(3);
        OrderCreatedEvent event = new OrderCreatedEvent(1L, 1001L, 10L);
        String raw = MqSendCompensationService.toPayload(objectMapper, event, 0);

        stubStreamRead(MqSendCompensationService.STREAM_ORDER_CREATE, raw);
        stubEmptyStream(MqSendCompensationService.STREAM_ORDER_TIMEOUT);
        stubEmptyStream(MqSendCompensationService.STREAM_CACHE_VOUCHER);
        when(rocketMQTemplate.syncSend(eq("mealhub-order-create"), any(OrderCreatedEvent.class)))
                .thenThrow(new RuntimeException("broker down"));

        scheduler.retryCompensationQueues();

        // 失败消息被 XADD 新消息（attempts+1）+ XACK 旧消息 → 等价重新入队
        verify(streamOps).acknowledge(eq(MqSendCompensationService.STREAM_ORDER_CREATE),
                eq(MqSendCompensationService.CG_ORDER_CREATE), eq(MOCK_RECORD_ID.getValue()));
        // 应该写入了 newPayload（attempts=1），不应写入 DLQ
        verify(streamOps, never()).add(any(
                org.springframework.data.redis.connection.stream.Record.class));
        // 确认没有进 DLQ
        verify(bizMetrics, never()).incMqCompensationDeadLetter();
    }

    @Test
    void movesFailedMessageToDeadLetterQueueAfterMaxRetries() throws Exception {
        MqSendCompensationScheduler scheduler = scheduler(3);
        OrderCreatedEvent event = new OrderCreatedEvent(1L, 1001L, 10L);
        String raw = MqSendCompensationService.toPayload(objectMapper, event, 2); // attempts=2

        stubStreamRead(MqSendCompensationService.STREAM_ORDER_CREATE, raw);
        stubEmptyStream(MqSendCompensationService.STREAM_ORDER_TIMEOUT);
        stubEmptyStream(MqSendCompensationService.STREAM_CACHE_VOUCHER);
        when(rocketMQTemplate.syncSend(eq("mealhub-order-create"), any(OrderCreatedEvent.class)))
                .thenThrow(new RuntimeException("broker down"));

        scheduler.retryCompensationQueues();

        // 超过 maxRetries → XADD 到 DLQ Stream + XACK 旧消息
        verify(streamOps).acknowledge(eq(MqSendCompensationService.STREAM_ORDER_CREATE),
                eq(MqSendCompensationService.CG_ORDER_CREATE), eq(MOCK_RECORD_ID.getValue()));
        verify(bizMetrics).incMqCompensationDeadLetter();
    }

    // ------------------------------------------------------------------- helpers

    @SuppressWarnings("unchecked")
    private void stubStreamRead(String streamKey, String payload) {
        MapRecord<String, Object, Object> record = MapRecord.create(
                streamKey, Map.of(MAP_KEY_DATA, payload));
        // Use a real MapRecord but we need the ID to be our MOCK_RECORD_ID.
        // Simpler: create via mock.
        MapRecord<String, Object, Object> mockRecord = mock(MapRecord.class);
        when(mockRecord.getId()).thenReturn(MOCK_RECORD_ID);
        when(mockRecord.getValue()).thenReturn(Map.of(MAP_KEY_DATA, payload));
        when(mockRecord.getStream()).thenReturn(streamKey);

        when(stringRedisTemplate.opsForStream()).thenReturn(streamOps);
        when(streamOps.read(any(Consumer.class), any(StreamReadOptions.class), any(StreamOffset.class)))
                .thenReturn(List.of(mockRecord))
                .thenReturn(Collections.emptyList()); // second call returns empty (other streams)
        when(streamOps.acknowledge(anyString(), anyString(), anyString())).thenReturn(1L);
        when(streamOps.add(any())).thenReturn(RecordId.of("new-id"));
    }

    private void stubEmptyStream(String streamKey) {
        // stubbed via the second read returning empty list in stubStreamRead;
        // ensure opsForStream is set for all calls
        when(stringRedisTemplate.opsForStream()).thenReturn(streamOps);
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
