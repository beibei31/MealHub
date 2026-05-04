package com.mealhub.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.mealhub.voucher.service.VoucherQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VoucherCacheSyncService {
    private final StringRedisTemplate stringRedisTemplate;
    private final Cache<String, VoucherQueryService.VoucherCacheValue> localVoucherCache;

    public void evictVoucher(Long voucherId) {
        String key = "cache:voucher:" + voucherId;
        localVoucherCache.invalidate(key);
        stringRedisTemplate.delete(key);
    }
}
