package com.mealhub.voucher.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.voucher.domain.Voucher;
import com.mealhub.voucher.repository.VoucherRepository;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VoucherQueryServiceTest {
    private final VoucherRepository voucherRepository = mock(VoucherRepository.class);
    private final StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
    private final Cache<String, VoucherQueryService.VoucherCacheValue> localVoucherCache = Caffeine.newBuilder().build();
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final BizMetrics bizMetrics = mock(BizMetrics.class);
    private final RedissonClient redissonClient = mock(RedissonClient.class);
    private final RLock lock = mock(RLock.class);
    private final CapturingExecutor cacheRebuildExecutor = new CapturingExecutor();

    @Test
    void schedulesExpiredVoucherCacheRebuildAndReturnsBeforeDatabaseQuery() throws Exception {
        VoucherQueryService service = service();
        VoucherQueryService.VoucherCacheValue expired =
                new VoucherQueryService.VoucherCacheValue(voucher(1L, "old"), LocalDateTime.now().minusSeconds(1));
        Voucher latest = voucher(1L, "new");

        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:voucher:1")).thenReturn(objectMapper.writeValueAsString(expired));
        when(redissonClient.getLock("lock:cache:rebuild:voucher:1")).thenReturn(lock);
        when(lock.tryLock(0, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(voucherRepository.findById(1L)).thenReturn(Optional.of(latest));

        service.getVoucher(1L);

        verifyNoInteractions(voucherRepository);

        cacheRebuildExecutor.runCapturedTask();

        verify(voucherRepository).findById(1L);
        verify(valueOperations).set(eq("cache:voucher:1"), any(String.class), any(Long.class), eq(TimeUnit.SECONDS));
        verify(lock).unlock();
    }

    @Test
    void skipsExpiredVoucherCacheRebuildWhenRedissonLockIsAlreadyHeld() throws Exception {
        VoucherQueryService service = service();
        VoucherQueryService.VoucherCacheValue expired =
                new VoucherQueryService.VoucherCacheValue(voucher(1L, "old"), LocalDateTime.now().minusSeconds(1));

        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("cache:voucher:1")).thenReturn(objectMapper.writeValueAsString(expired));
        when(redissonClient.getLock("lock:cache:rebuild:voucher:1")).thenReturn(lock);
        when(lock.tryLock(0, 10, TimeUnit.SECONDS)).thenReturn(false);

        service.getVoucher(1L);

        cacheRebuildExecutor.runCapturedTask();

        verifyNoInteractions(voucherRepository);
    }

    private VoucherQueryService service() {
        VoucherQueryService service = new VoucherQueryService(
                voucherRepository,
                stringRedisTemplate,
                localVoucherCache,
                objectMapper,
                bizMetrics,
                redissonClient,
                cacheRebuildExecutor);
        ReflectionTestUtils.setField(service, "cacheTtlSeconds", 120L);
        ReflectionTestUtils.setField(service, "nullCacheTtlSeconds", 30L);
        ReflectionTestUtils.setField(service, "logicalExpireSeconds", 60L);
        ReflectionTestUtils.setField(service, "forceDb", false);
        return service;
    }

    private Voucher voucher(Long id, String title) {
        Voucher voucher = new Voucher();
        voucher.setId(id);
        voucher.setTitle(title);
        voucher.setStock(100);
        voucher.setPrice(2000);
        return voucher;
    }

    private static class CapturingExecutor implements Executor {
        private Runnable capturedTask;

        @Override
        public void execute(Runnable command) {
            this.capturedTask = command;
        }

        void runCapturedTask() {
            capturedTask.run();
        }
    }
}
