package com.mealhub.cache;

import com.mealhub.mq.MqSendCompensationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "mealhub.mq", name = "enabled", havingValue = "true")
public class RocketMqCacheSyncPublisher implements CacheSyncPublisher {
    private final RocketMQTemplate rocketMQTemplate;
    private final MqSendCompensationService mqSendCompensationService;

    @Override
    public void publishVoucherChanged(Long voucherId) {
        rocketMQTemplate.asyncSend(
                "mealhub-cache-voucher-changed",
                new VoucherChangedEvent(voucherId),
                new SendCallback() {
                    @Override
                    public void onSuccess(SendResult sendResult) {
                    }

                    @Override
                    public void onException(Throwable e) {
                        log.error("[严重] 缓存变更消息发送 MQ 失败, voucherId={}", voucherId, e);
                        mqSendCompensationService.enqueueFailedCacheVoucher(voucherId);
                    }
                });
    }
}
