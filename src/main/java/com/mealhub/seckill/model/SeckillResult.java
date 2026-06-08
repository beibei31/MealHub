package com.mealhub.seckill.model;

public record SeckillResult(Long orderId, SeckillOrderStatus status) {
    public static SeckillResult pending(Long orderId) {
        return new SeckillResult(orderId, SeckillOrderStatus.PENDING);
    }
}
