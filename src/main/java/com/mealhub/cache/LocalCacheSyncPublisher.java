package com.mealhub.cache;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LocalCacheSyncPublisher implements CacheSyncPublisher {
    private final VoucherCacheSyncService voucherCacheSyncService;

    @Async
    @Override
    public void publishVoucherChanged(Long voucherId) {
        voucherCacheSyncService.evictVoucher(voucherId);
    }
}
