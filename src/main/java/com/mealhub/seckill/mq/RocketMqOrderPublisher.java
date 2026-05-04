package com.mealhub.seckill.mq;

import com.mealhub.mq.MqSendCompensationService;
import com.mealhub.seckill.model.OrderCreatedEvent;
import com.mealhub.seckill.publish.OrderEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class RocketMqOrderPublisher implements OrderEventPublisher {
    private final RocketMQTemplate rocketMQTemplate;
    private final MqSendCompensationService mqSendCompensationService;

    /** RocketMQ 默认档位表：14≈10min；缩时验证见 {@code mealhub.order.mq-timeout-delay-level} */
    @Value("${mealhub.order.mq-timeout-delay-level:14}")
    private int mqTimeoutDelayLevel;

    @Override
    public void publish(OrderCreatedEvent event) {
        rocketMQTemplate.asyncSend("mealhub-order-create", event, new SendCallback() {
            @Override
            public void onSuccess(SendResult sendResult) {
                // fire-and-forget from HTTP thread; optional: trace log at debug
            }

            @Override
            public void onException(Throwable e) {
                log.error("[严重] 异步下单消息发送 MQ 失败, orderId={}, userId={}, voucherId={}",
                        event.orderId(), event.userId(), event.voucherId(), e);
                mqSendCompensationService.enqueueFailedOrderCreate(event);
            }
        });
    }

    @Override
    public void publishTimeoutCheck(Long orderId) {
        rocketMQTemplate.asyncSend(
                "mealhub-order-timeout",
                MessageBuilder.withPayload(orderId).build(),
                new SendCallback() {
                    @Override
                    public void onSuccess(SendResult sendResult) {
                    }

                    @Override
                    public void onException(Throwable e) {
                        log.error("[严重] 异步超时关单消息发送 MQ 失败, orderId={}", orderId, e);
                        mqSendCompensationService.enqueueFailedOrderTimeout(orderId);
                    }
                },
                3000L,
                mqTimeoutDelayLevel);
    }
}
