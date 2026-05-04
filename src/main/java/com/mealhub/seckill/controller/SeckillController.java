package com.mealhub.seckill.controller;

import com.mealhub.common.ApiResponse;
import com.mealhub.ratelimit.RateLimit;
import com.mealhub.ratelimit.RateLimitKeyType;
import com.mealhub.seckill.service.SeckillService;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class SeckillController {
    private final SeckillService seckillService;

    @RateLimit(windowSeconds = 10, maxRequests = 30, keyType = RateLimitKeyType.IP_USER, message = "Seckill too frequent")
    @PostMapping("/seckill/{voucherId}")
    public ApiResponse<Long> seckill(@PathVariable Long voucherId, @RequestBody SeckillRequest request) {
        Long orderId = seckillService.trySeckill(voucherId, request.userId());
        return ApiResponse.ok(orderId);
    }

    @PostMapping("/admin/voucher/{voucherId}/stock/{stock}")
    public ApiResponse<String> setStock(@PathVariable Long voucherId, @PathVariable Integer stock) {
        seckillService.setStock(voucherId, stock);
        return ApiResponse.ok("stock set");
    }

    public record SeckillRequest(@NotNull Long userId) {
    }
}
