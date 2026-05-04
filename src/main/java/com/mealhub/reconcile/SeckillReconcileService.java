package com.mealhub.reconcile;

import com.mealhub.metrics.BizMetrics;
import com.mealhub.order.repository.VoucherOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SeckillReconcileService {
    private final StringRedisTemplate stringRedisTemplate;
    private final VoucherOrderRepository voucherOrderRepository;
    private final BizMetrics bizMetrics;

    public ReconcileResult reconcile(Long voucherId, int initialStock) {
        String stockRaw = stringRedisTemplate.opsForValue().get(stockKey(voucherId));
        int redisStock = stockRaw == null ? 0 : Integer.parseInt(stockRaw);
        long redisConsumed = initialStock - redisStock;
        long redisUserSetCount = valueOrZero(stringRedisTemplate.opsForSet().size(orderUserSetKey(voucherId)));
        long mysqlOrderCount = voucherOrderRepository.countByVoucherId(voucherId);
        long gapSetMinusMysql = redisUserSetCount - mysqlOrderCount;
        long gapConsumedMinusMysql = redisConsumed - mysqlOrderCount;
        boolean pass = gapSetMinusMysql == 0 && gapConsumedMinusMysql == 0;
        if (!pass) {
            bizMetrics.incSeckillReconcileMismatch();
        }
        return new ReconcileResult(
                voucherId,
                initialStock,
                redisStock,
                redisConsumed,
                redisUserSetCount,
                mysqlOrderCount,
                gapSetMinusMysql,
                gapConsumedMinusMysql,
                pass);
    }

    private long valueOrZero(Long value) {
        return value == null ? 0 : value;
    }

    private String stockKey(Long voucherId) {
        return "seckill:stock:" + voucherId;
    }

    private String orderUserSetKey(Long voucherId) {
        return "seckill:order:user:" + voucherId;
    }

    public record ReconcileResult(
            Long voucherId,
            int initialStock,
            int redisStock,
            long redisConsumed,
            long redisUserSetCount,
            long mysqlOrderCount,
            long gapSetMinusMysql,
            long gapConsumedMinusMysql,
            boolean pass) {
    }
}
