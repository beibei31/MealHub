package com.mealhub.canal;

import com.mealhub.cache.VoucherCacheSyncService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Canal binlog 事件适配器，将 binlog 变更映射为缓存/状态/回滚操作。
 * <p>
 * 覆盖两类表：
 * <ul>
 *   <li>{@code voucher} — 缓存驱逐</li>
 *   <li>{@code voucher_order} — 订单状态同步 + 超时取消的 Redis 回滚（Canal 旁路独立于 MQ）</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CanalBinlogEventAdapter {
    private static final DefaultRedisScript<Long> ROLLBACK_SCRIPT;

    static {
        ROLLBACK_SCRIPT = new DefaultRedisScript<>();
        ROLLBACK_SCRIPT.setLocation(new ClassPathResource("lua/rollback.lua"));
        ROLLBACK_SCRIPT.setResultType(Long.class);
    }

    private static final String STOCK_KEY_PREFIX = "seckill:stock:";
    private static final String USER_SET_KEY_PREFIX = "seckill:order:user:";
    private static final String STATUS_KEY_PREFIX = "seckill:order:status:";
    private static final int STATUS_TTL_SECONDS = 300;

    private final VoucherCacheSyncService voucherCacheSyncService;
    private final StringRedisTemplate stringRedisTemplate;

    // ──────────────────────────── voucher 表 ────────────────────────────

    public void onVoucherRowChanged(Long voucherId) {
        voucherCacheSyncService.evictVoucher(voucherId);
    }

    // ──────────────────────────── voucher_order 表 ────────────────────────────

    /**
     * 订单落库（INSERT）：Canal 旁路更新轮询状态 key，与 {@code OrderService.createVoucherOrder} 互为备份。
     */
    public void onOrderCreated(Long orderId) {
        try {
            stringRedisTemplate.opsForValue()
                    .set(STATUS_KEY_PREFIX + orderId, "SUCCESS", STATUS_TTL_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.error("Canal onOrderCreated failed for orderId={}", orderId, e);
        }
    }

    /**
     * 超时关单（UPDATE status 0→2）：Canal 旁路回滚 Redis 库存与防重集合，
     * 与 {@code OrderService.cancelIfUnpaid} 中的 rollback.lua 完全一致，互为备份。
     */
    public void onOrderCancelled(Long voucherId, Long userId) {
        try {
            String stockKey = STOCK_KEY_PREFIX + voucherId;
            String userSetKey = USER_SET_KEY_PREFIX + voucherId;
            Long result = stringRedisTemplate.execute(
                    ROLLBACK_SCRIPT,
                    List.of(stockKey, userSetKey),
                    String.valueOf(userId));
            if (result == null) {
                throw new IllegalStateException("Canal rollback.lua returned null");
            }
            log.info("Canal rollback succeeded voucherId={} userId={}", voucherId, userId);
        } catch (Exception e) {
            log.error("Canal onOrderCancelled failed for voucherId={} userId={}", voucherId, userId, e);
        }
    }
}
