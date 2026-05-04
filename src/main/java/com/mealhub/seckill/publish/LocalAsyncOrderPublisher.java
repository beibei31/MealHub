package com.mealhub.seckill.publish;

import com.mealhub.order.service.OrderService;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "false", matchIfMissing = true)
public class LocalAsyncOrderPublisher implements OrderEventPublisher {
    private final OrderService orderService;

    @Value("${mealhub.order.timeout-ms:600000}")
    private long timeoutMs;

    @Async
    @Override
    public void publish(OrderCreatedEvent event) {
        log.info("Local async order event: {}", event);
        orderService.createVoucherOrder(event);
    }

    @Async
    @Override
    public void publishTimeoutCheck(Long orderId) {
        try {
            Thread.sleep(timeoutMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        orderService.cancelIfUnpaid(orderId);
    }
}
