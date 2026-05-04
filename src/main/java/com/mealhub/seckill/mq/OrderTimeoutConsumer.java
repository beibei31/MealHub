package com.mealhub.seckill.mq;

import com.mealhub.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
@RocketMQMessageListener(topic = "mealhub-order-timeout", consumerGroup = "mealhub-order-timeout-group")
public class OrderTimeoutConsumer implements RocketMQListener<Long> {
    private final OrderService orderService;

    @Override
    public void onMessage(Long orderId) {
        log.info("Consume order timeout check, orderId={}", orderId);
        orderService.cancelIfUnpaid(orderId);
    }
}
