package com.mealhub.seckill.model;

public record OrderStatusResponse(Long orderId, SeckillOrderStatus status, String message) {
}
