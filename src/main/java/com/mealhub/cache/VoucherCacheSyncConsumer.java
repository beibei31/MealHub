package com.mealhub.cache;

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
@RocketMQMessageListener(topic = "mealhub-cache-voucher-changed", consumerGroup = "mealhub-cache-sync-group")
public class VoucherCacheSyncConsumer implements RocketMQListener<VoucherChangedEvent> {
    private final VoucherCacheSyncService voucherCacheSyncService;

    @Override
    public void onMessage(VoucherChangedEvent event) {
        log.info("Consume cache sync event: {}", event);
        voucherCacheSyncService.evictVoucher(event.voucherId());
    }
}
