package com.mealhub.seckill.model;

public record OrderCreatedEvent(Long orderId, Long userId, Long voucherId) {
}
