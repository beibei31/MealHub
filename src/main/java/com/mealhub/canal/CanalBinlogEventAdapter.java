package com.mealhub.canal;

import com.mealhub.cache.VoucherCacheSyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CanalBinlogEventAdapter {
    private final VoucherCacheSyncService voucherCacheSyncService;

    public void onVoucherRowChanged(Long voucherId) {
        voucherCacheSyncService.evictVoucher(voucherId);
    }
}
