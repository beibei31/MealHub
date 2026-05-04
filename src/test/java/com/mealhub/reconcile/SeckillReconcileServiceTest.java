package com.mealhub.reconcile;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.order.repository.VoucherOrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SeckillReconcileServiceTest {
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
    private final SetOperations<String, String> setOperations = mock(SetOperations.class);
    private final VoucherOrderRepository voucherOrderRepository = mock(VoucherOrderRepository.class);
    private final BizMetrics bizMetrics = mock(BizMetrics.class);
    private final SeckillReconcileService service =
            new SeckillReconcileService(stringRedisTemplate, voucherOrderRepository, bizMetrics);

    @Test
    void reportsPassWhenRedisConsumedUserSetAndMysqlOrdersMatch() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        when(valueOperations.get("seckill:stock:1")).thenReturn("450");
        when(setOperations.size("seckill:order:user:1")).thenReturn(50L);
        when(voucherOrderRepository.countByVoucherId(1L)).thenReturn(50L);

        SeckillReconcileService.ReconcileResult result = service.reconcile(1L, 500);

        assertThat(result.redisConsumed()).isEqualTo(50);
        assertThat(result.redisUserSetCount()).isEqualTo(50);
        assertThat(result.mysqlOrderCount()).isEqualTo(50);
        assertThat(result.gapSetMinusMysql()).isZero();
        assertThat(result.gapConsumedMinusMysql()).isZero();
        assertThat(result.pass()).isTrue();
    }

    @Test
    void recordsMetricWhenReconcileHasGap() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(stringRedisTemplate.opsForSet()).thenReturn(setOperations);
        when(valueOperations.get("seckill:stock:1")).thenReturn("450");
        when(setOperations.size("seckill:order:user:1")).thenReturn(49L);
        when(voucherOrderRepository.countByVoucherId(1L)).thenReturn(50L);

        SeckillReconcileService.ReconcileResult result = service.reconcile(1L, 500);

        assertThat(result.pass()).isFalse();
        verify(bizMetrics).incSeckillReconcileMismatch();
    }
}
