package com.mealhub.seckill.service;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.order.domain.VoucherOrder;
import com.mealhub.order.repository.VoucherOrderRepository;
import com.mealhub.seckill.SeckillCircuitBreaker;
import com.mealhub.seckill.model.OrderStatusResponse;
import com.mealhub.seckill.model.SeckillOrderStatus;
import com.mealhub.seckill.model.SeckillResult;
import com.mealhub.seckill.publish.OrderEventPublisher;
import com.mealhub.seckill.util.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SeckillServiceTest {
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
    private final IdGenerator idGenerator = mock(IdGenerator.class);
    private final OrderEventPublisher orderEventPublisher = mock(OrderEventPublisher.class);
    private final VoucherOrderRepository voucherOrderRepository = mock(VoucherOrderRepository.class);
    private final SeckillCircuitBreaker circuitBreaker = mock(SeckillCircuitBreaker.class);
    private final BizMetrics bizMetrics = mock(BizMetrics.class);
    private SeckillService seckillService;

    @BeforeEach
    void setUp() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(idGenerator.nextId()).thenReturn(1700000000001L);
        seckillService = new SeckillService(
                stringRedisTemplate, idGenerator, orderEventPublisher,
                voucherOrderRepository, circuitBreaker, bizMetrics);
    }

    @Test
    void trySeckillSuccessReturnsPendingAndWritesStatusKey() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(),
                eq("1"), eq("1001"))).thenReturn(0L);

        SeckillResult result = seckillService.trySeckill(1L, 1001L);

        assertThat(result.orderId()).isEqualTo(1700000000001L);
        assertThat(result.status()).isEqualTo(SeckillOrderStatus.PENDING);
        verify(valueOperations).set(
                "seckill:order:status:1700000000001",
                "PENDING",
                300,
                TimeUnit.SECONDS);
        verify(orderEventPublisher).publish(any());
        verify(orderEventPublisher).publishTimeoutCheck(eq(1700000000001L));
        verify(bizMetrics).incSeckillSuccess();
    }

    @Test
    void trySeckillStockNotEnoughThrows() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(),
                eq("1"), eq("1001"))).thenReturn(1L);

        assertThatThrownBy(() -> seckillService.trySeckill(1L, 1001L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Stock not enough");
        verify(bizMetrics).incSeckillFail();
    }

    @Test
    void trySeckillDuplicateThrows() {
        when(stringRedisTemplate.execute(any(DefaultRedisScript.class), anyList(),
                eq("1"), eq("1001"))).thenReturn(2L);

        assertThatThrownBy(() -> seckillService.trySeckill(1L, 1001L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate");
        verify(bizMetrics).incSeckillFail();
    }

    @Test
    void queryOrderStatusFoundInMysqlReturnsSuccess() {
        VoucherOrder order = new VoucherOrder();
        order.setId(1700000000001L);
        when(voucherOrderRepository.findById(1700000000001L)).thenReturn(Optional.of(order));

        OrderStatusResponse resp = seckillService.queryOrderStatus(1700000000001L);

        assertThat(resp.orderId()).isEqualTo(1700000000001L);
        assertThat(resp.status()).isEqualTo(SeckillOrderStatus.SUCCESS);
        assertThat(resp.message()).isEqualTo("抢购成功");
    }

    @Test
    void queryOrderStatusNotFoundInMysqlButPendingInRedisReturnsPending() {
        when(voucherOrderRepository.findById(1700000000001L)).thenReturn(Optional.empty());
        when(valueOperations.get("seckill:order:status:1700000000001")).thenReturn("PENDING");

        OrderStatusResponse resp = seckillService.queryOrderStatus(1700000000001L);

        assertThat(resp.status()).isEqualTo(SeckillOrderStatus.PENDING);
        assertThat(resp.message()).isEqualTo("排队处理中");
    }

    @Test
    void queryOrderStatusNotFoundInMysqlButCancelledInRedisReturnsCancelled() {
        when(voucherOrderRepository.findById(1700000000001L)).thenReturn(Optional.empty());
        when(valueOperations.get("seckill:order:status:1700000000001")).thenReturn("CANCELLED");

        OrderStatusResponse resp = seckillService.queryOrderStatus(1700000000001L);

        assertThat(resp.status()).isEqualTo(SeckillOrderStatus.CANCELLED);
        assertThat(resp.message()).isEqualTo("订单已取消");
    }

    @Test
    void queryOrderStatusNotFoundInBothReturnsUnknown() {
        when(voucherOrderRepository.findById(1700000000001L)).thenReturn(Optional.empty());
        when(valueOperations.get("seckill:order:status:1700000000001")).thenReturn(null);

        OrderStatusResponse resp = seckillService.queryOrderStatus(1700000000001L);

        assertThat(resp.status()).isEqualTo(SeckillOrderStatus.UNKNOWN);
        assertThat(resp.message()).isEqualTo("订单不存在");
    }
}
