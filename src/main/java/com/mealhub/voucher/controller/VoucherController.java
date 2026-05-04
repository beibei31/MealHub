package com.mealhub.voucher.controller;

import com.mealhub.common.ApiResponse;
import com.mealhub.voucher.domain.Voucher;
import com.mealhub.voucher.service.VoucherAdminService;
import com.mealhub.voucher.service.VoucherQueryService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/voucher")
@RequiredArgsConstructor
public class VoucherController {
    private final VoucherQueryService voucherQueryService;
    private final VoucherAdminService voucherAdminService;

    @GetMapping("/{voucherId}")
    public ApiResponse<VoucherQueryService.VoucherCacheValue> query(@PathVariable Long voucherId) {
        return ApiResponse.ok(voucherQueryService.getVoucher(voucherId));
    }

    @PostMapping("/admin/update")
    public ApiResponse<Voucher> update(@RequestBody UpdateVoucherRequest req) {
        Voucher v = new Voucher();
        v.setId(req.id());
        v.setTitle(req.title());
        v.setStock(req.stock());
        v.setPrice(req.price());
        return ApiResponse.ok(voucherAdminService.updateVoucher(v));
    }

    public record UpdateVoucherRequest(@NotNull Long id, @NotBlank String title, @NotNull Integer stock, @NotNull Integer price) {}
}
