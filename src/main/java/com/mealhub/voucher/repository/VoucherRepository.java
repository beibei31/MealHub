package com.mealhub.voucher.repository;

import com.mealhub.voucher.domain.Voucher;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VoucherRepository extends JpaRepository<Voucher, Long> {
}
