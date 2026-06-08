package com.mealhub.order.service;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.order.domain.VoucherOrder;
import com.mealhub.order.repository.VoucherOrderRepository;
import com.mealhub.seckill.model.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {
    private static final DefaultRedisScript<Long> ROLLBACK_SCRIPT;

    static {
        ROLLBACK_SCRIPT = new DefaultRedisScript<>();
        ROLLBACK_SCRIPT.setLocation(new ClassPathResource("lua/rollback.lua"));
        ROLLBACK_SCRIPT.setResultType(Long.class);
    }

    private final VoucherOrderRepository voucherOrderRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final BizMetrics bizMetrics;

    /**
     * 幂等落库：依赖 {@code voucher_order} 上 (user_id, voucher_id) 唯一索引。
     * RocketMQ 可能重复投递，重复插入由数据库拒绝，此处视为消费成功。
     */
    @Transactional
    public void createVoucherOrder(OrderCreatedEvent event) {
        try {
            VoucherOrder order = new VoucherOrder();
            order.setId(event.orderId());
            order.setUserId(event.userId());
            order.setVoucherId(event.voucherId());
            order.setStatus(0);
            order.setCreateTime(LocalDateTime.now());
            voucherOrderRepository.save(order);
            updateSeckillStatus(event.orderId(), "SUCCESS");
            bizMetrics.incOrderCreated();
        } catch (DataIntegrityViolationException ex) {
            log.info("[重复消费] 订单已存在或主键冲突，忽略 orderId={}, userId={}, voucherId={}, cause={}",
                    event.orderId(), event.userId(), event.voucherId(), ex.getMostSpecificCause().getMessage());
        }
    }

    @Transactional
    public void pay(Long orderId) {
        VoucherOrder order = voucherOrderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found"));
        if (order.getStatus() != 0) {
            throw new IllegalStateException("Order status is not pending");
        }
        order.setStatus(1);
        voucherOrderRepository.save(order);
    }

    @Transactional
    public void cancelIfUnpaid(Long orderId) {
        VoucherOrder order = voucherOrderRepository.findById(orderId).orElse(null);
        if (order == null) {
            return;
        }
        if (order.getStatus() != 0) {
            return;
        }
        order.setStatus(2);
        voucherOrderRepository.save(order);
        updateSeckillStatus(orderId, "CANCELLED");

        String stockKey = "seckill:stock:" + order.getVoucherId();
        String orderUserSetKey = "seckill:order:user:" + order.getVoucherId();
        Long rb = stringRedisTemplate.execute(
                ROLLBACK_SCRIPT,
                List.of(stockKey, orderUserSetKey),
                String.valueOf(order.getUserId()));
        if (rb == null) {
            throw new IllegalStateException("rollback.lua returned null");
        }
        bizMetrics.incOrderCancelledTimeout();
        log.info("Cancelled unpaid order and Lua rollback stock+user set, orderId={}", orderId);
    }

    private void updateSeckillStatus(Long orderId, String status) {
        try {
            stringRedisTemplate.opsForValue()
                    .set("seckill:order:status:" + orderId, status, 300, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("Failed to update seckill status for orderId={} status={}", orderId, status, e);
        }
    }
}
