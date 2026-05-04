package com.mealhub.voucher.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.mealhub.metrics.BizMetrics;
import com.mealhub.voucher.domain.Voucher;
import com.mealhub.voucher.repository.VoucherRepository;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class VoucherQueryService {
    private final VoucherRepository voucherRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final Cache<String, VoucherCacheValue> localVoucherCache;
    private final ObjectMapper objectMapper;
    private final BizMetrics bizMetrics;
    private final RedissonClient redissonClient;
    @Qualifier("cacheRebuildExecutor")
    private final Executor cacheRebuildExecutor;
    private final Random random = new Random();

    @Value("${mealhub.cache.voucher-ttl-seconds:120}")
    private long cacheTtlSeconds;

    @Value("${mealhub.cache.null-ttl-seconds:30}")
    private long nullCacheTtlSeconds;

    @Value("${mealhub.cache.logical-expire-seconds:60}")
    private long logicalExpireSeconds;

    @Value("${mealhub.cache.force-db:false}")
    private boolean forceDb;

    public VoucherCacheValue getVoucher(Long voucherId) {
        if (forceDb) {
            Voucher voucher = findVoucherFromDb(voucherId);
            return new VoucherCacheValue(voucher, LocalDateTime.now().plusSeconds(logicalExpireSeconds));
        }

        String key = buildKey(voucherId);
        VoucherCacheValue local = localVoucherCache.getIfPresent(key);
        if (local != null && !local.isExpired()) {
            return local;
        }

        String raw = stringRedisTemplate.opsForValue().get(key);
        if (raw != null) {
            VoucherCacheValue redisValue = read(raw);
            if (redisValue == null) {
                return null;
            }
            localVoucherCache.put(key, redisValue);
            if (redisValue.isExpired() && redisValue.voucher() != null) {
                cacheRebuildExecutor.execute(() -> rebuildCache(voucherId));
            }
            return redisValue;
        }

        Voucher voucher = findVoucherFromDb(voucherId);
        if (voucher == null) {
            VoucherCacheValue empty = new VoucherCacheValue(null, LocalDateTime.now().plusSeconds(nullCacheTtlSeconds));
            stringRedisTemplate.opsForValue().set(key, write(empty), nullCacheTtlSeconds, TimeUnit.SECONDS);
            localVoucherCache.put(key, empty);
            return empty;
        }

        long ttl = cacheTtlSeconds + random.nextInt(30);
        VoucherCacheValue value = new VoucherCacheValue(voucher, LocalDateTime.now().plusSeconds(logicalExpireSeconds));
        stringRedisTemplate.opsForValue().set(key, write(value), ttl, TimeUnit.SECONDS);
        localVoucherCache.put(key, value);
        return value;
    }

    private void rebuildCache(Long voucherId) {
        RLock lock = redissonClient.getLock("lock:cache:rebuild:voucher:" + voucherId);
        boolean acquired;
        try {
            acquired = lock.tryLock(0, 10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!acquired) {
            return;
        }

        try {
            Voucher latest = findVoucherFromDb(voucherId);
            if (latest == null) {
                return;
            }
            String key = buildKey(voucherId);
            VoucherCacheValue value = new VoucherCacheValue(latest, LocalDateTime.now().plusSeconds(logicalExpireSeconds));
            long ttl = cacheTtlSeconds + random.nextInt(30);
            stringRedisTemplate.opsForValue().set(key, write(value), ttl, TimeUnit.SECONDS);
            localVoucherCache.put(key, value);
        } finally {
            lock.unlock();
        }
    }

    private Voucher findVoucherFromDb(Long voucherId) {
        bizMetrics.incVoucherDbQuery();
        return voucherRepository.findById(voucherId).orElse(null);
    }

    private String write(VoucherCacheValue value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Serialize cache value failed", e);
        }
    }

    private VoucherCacheValue read(String raw) {
        try {
            return objectMapper.readValue(raw, VoucherCacheValue.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String buildKey(Long voucherId) {
        return "cache:voucher:" + voucherId;
    }

    public record VoucherCacheValue(Voucher voucher, LocalDateTime logicalExpireTime) {
        @JsonIgnore
        public boolean isExpired() {
            return logicalExpireTime != null && logicalExpireTime.isBefore(LocalDateTime.now());
        }
    }
}
