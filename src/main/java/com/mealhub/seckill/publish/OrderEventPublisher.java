package com.mealhub.seckill.publish;

import com.mealhub.seckill.model.OrderCreatedEvent;

public interface OrderEventPublisher {
    void publish(OrderCreatedEvent event);

    void publishTimeoutCheck(Long orderId);
}
