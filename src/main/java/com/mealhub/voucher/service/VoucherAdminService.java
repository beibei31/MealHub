package com.mealhub.voucher.service;

import com.mealhub.cache.CacheSyncPublisher;
import com.mealhub.voucher.domain.Voucher;
import com.mealhub.voucher.repository.VoucherRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VoucherAdminService {
    private final VoucherRepository voucherRepository;
    private final CacheSyncPublisher cacheSyncPublisher;

    @Transactional
    public Voucher updateVoucher(Voucher voucher) {
        Voucher saved = voucherRepository.save(voucher);
        cacheSyncPublisher.publishVoucherChanged(saved.getId());
        return saved;
    }
}
