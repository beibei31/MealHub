package com.mealhub.order.repository;

import com.mealhub.order.domain.VoucherOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VoucherOrderRepository extends JpaRepository<VoucherOrder, Long> {
    long countByVoucherId(Long voucherId);
}
