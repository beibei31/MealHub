package com.mealhub.seckill.mq;

import com.mealhub.order.service.OrderService;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 下单异步消费。RocketMQ 不保证Exactly-Once：重复投递依赖订单表唯一约束 + {@link com.mealhub.order.service.OrderService#createVoucherOrder}
 * 幂等；多次重试仍失败的毒消息最终会进 DLQ（由 Broker 投递策略决定），应对接监控告警。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
@RocketMQMessageListener(topic = "mealhub-order-create", consumerGroup = "mealhub-order-create-group")
public class OrderCreateConsumer implements RocketMQListener<OrderCreatedEvent> {
    private final OrderService orderService;

    @Override
    public void onMessage(OrderCreatedEvent event) {
        log.info("Consume create order event: {}", event);
        orderService.createVoucherOrder(event);
    }
}
