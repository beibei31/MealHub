# 简历亮点映射（MealHub）

用于把简历每条技术亮点对应到项目代码位置与可复现的演示步骤。

## 1) Caffeine + Redis 多级缓存

- 代码：
  - `src/main/java/com/mealhub/config/CaffeineConfig.java`
  - `src/main/java/com/mealhub/voucher/service/VoucherQueryService.java`
- 演示：
  - 连续请求两次 `GET /api/voucher/1`，观察第一次落库、后续命中缓存（可结合 `BENCHMARK.md` 的缓存 A/B 压测）。

## 2) 逻辑过期 + 空值缓存 + 随机 TTL

- 代码：
  - `src/main/java/com/mealhub/voucher/service/VoucherQueryService.java`
- 演示：
  - 请求不存在的券：`GET /api/voucher/-888` → 会写入空值缓存（Redis key：`cache:voucher:-888`），并带短 TTL。
  - 请求存在的券：`GET /api/voucher/1` → 返回体里包含 `logicalExpireTime`，逻辑过期会触发重建。

## 3) Redis + Lua 原子化扣减库存与防重

- 代码：
  - `src/main/resources/lua/seckill.lua`
  - `src/main/java/com/mealhub/seckill/service/SeckillService.java`
- 演示：
  - 先设库存：`POST /api/admin/voucher/1/stock/2`
  - 并发请求：`POST /api/seckill/1`，观察不超卖与“一人一单”防重返回码。

## 4) 一人一单兜底（MySQL 唯一约束 + 幂等）

- 代码：
  - `src/main/resources/schema.sql`（`voucher_order` 上 `(user_id, voucher_id)` 唯一约束）
  - `src/main/java/com/mealhub/order/service/OrderService.java`（`DataIntegrityViolationException` 视为重复消费成功）
- 演示：
  - 使用同一 `userId` 多次请求 `POST /api/seckill/1`，预期不会产生重复订单。

## 5) RocketMQ 异步下单 + 延迟关单（Level 14 ≈ 10 分钟）+ Lua 原子回滚

- 简历话术（建议）：
  - 「基于 RocketMQ 延迟消息（Level 14）实现 10 分钟未支付订单的自动关单，并利用 Lua 脚本原子化回滚 Redis 库存与防重集合。」
    - 秒杀扣减：`lua/seckill.lua`
    - 超时回滚：`lua/rollback.lua`（由 `OrderService.cancelIfUnpaid` 执行）
- 代码：
  - `src/main/java/com/mealhub/seckill/mq/RocketMqOrderPublisher.java`（`mealhub.order.mq-timeout-delay-level`，默认 `14`）
  - `src/main/java/com/mealhub/order/service/OrderService.java`（`cancelIfUnpaid`）
  - `src/main/resources/lua/seckill.lua`
  - `src/main/resources/lua/rollback.lua`
- 演示：
  - 开启 MQ：`mealhub.mq.enabled=true`
  - 口径对齐：`mealhub.order.timeout-ms=600000`，`mealhub.order.mq-timeout-delay-level=14`
  - 缩时验证：把 `mq-timeout-delay-level` 改为 `5`（约 1 分钟），运行 `scripts/timeout-smoke-test.ps1`（详见 `run.md` / `STARTUP.md`）。

## 6) Canal 监听 Binlog 异步驱逐/刷新缓存（TCP 客户端）

- 代码：
  - `src/main/java/com/mealhub/canal/client/CanalClientRunner.java`
  - `src/main/java/com/mealhub/canal/CanalBinlogEventAdapter.java`
  - `src/main/java/com/mealhub/cache/VoucherCacheSyncService.java`
- 演示：
  - 开启：`mealhub.canal.enabled=true`
  - 预热：`GET /api/voucher/1`
  - 直接更新 MySQL `voucher` 表字段（触发 binlog），再次请求 `GET /api/voucher/1` 验证读取到新值（详见 `CANAL_SETUP.md` / `BENCHMARK.md`）。

## 7) Redis + AOP 滑动窗口限流（IP + 用户维度）

- 代码：
  - `src/main/java/com/mealhub/ratelimit/*.java`
  - `src/main/resources/application.yml`（`mealhub.ratelimit.seckill`）
- 演示：
  - 临时把 `max-requests` 调低（如 `5`），同一 IP + 同一 user 高频请求秒杀接口，预期返回 `Seckill too frequent`，并观察指标累加（详见 `BENCHMARK.md` 的限流验证）。

## 8) 指标与可观测性（Actuator + Micrometer）

- 代码：
  - `src/main/java/com/mealhub/metrics/BizMetrics.java`
  - `src/main/resources/application.yml`（`management.endpoints.web.exposure.include`）
- 演示：
  - `GET /actuator/metrics/mealhub.seckill.success`
  - `GET /actuator/metrics/mealhub.ratelimit.blocked`
  - `GET /actuator/metrics/mealhub.voucher.db.query`
