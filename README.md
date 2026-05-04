# MealHub - 外卖营销与秒杀平台

MealHub 是一个面向餐饮行业高并发场景的营销平台，聚焦限时秒杀抢券、特价菜品抢购等核心业务。项目围绕高峰期突发流量、库存超卖、缓存一致性与恶意刷单等痛点进行工程化优化，目标是提升系统稳定性与响应速度。

## 技术栈

- Spring Boot
- MySQL
- Redis
- RocketMQ
- Redisson
- Lua
- Caffeine
- Canal

## 项目亮点

- 基于 `Caffeine + Redis` 构建多级缓存，提升热点查询吞吐能力。
- 使用逻辑过期、空值缓存与随机 TTL 组合策略，降低缓存击穿与恶意穿透风险。
- 采用 `Redis + Lua` 实现库存校验与扣减原子化，避免并发下超卖问题。
- 结合 `Redisson` 分布式锁落实“一人一单”，减少并发写入冲突与脏写。
- 引入 `RocketMQ` 异步解耦下单链路，并使用延迟消息处理超时未支付订单回滚。
- 通过 Canal 监听 MySQL Binlog 异步刷新缓存，实现业务代码与缓存更新逻辑解耦。
- 基于 `Redis + AOP` 实现 IP 与用户维度滑动窗口限流，拦截恶意刷单流量。

## 快速启动

1. 启动 Redis
   - `docker compose up -d`
2. 编译项目
   - `mvn -Dmaven.repo.local=.m2/repository -DskipTests package`
3. 启动服务
   - `mvn -Dmaven.repo.local=.m2/repository spring-boot:run`

## 主要接口

- 设置券库存：`POST /api/admin/voucher/{voucherId}/stock/{stock}`
- 秒杀下单：`POST /api/seckill/{voucherId}`，请求体示例：`{"userId":1001}`
- 订单支付：`POST /api/order/{orderId}/pay`
- 查询券信息：`GET /api/voucher/{voucherId}`
- 管理端更新券：`POST /api/voucher/admin/update`，请求体示例：`{"id":1,"title":"Lunch Coupon 25","stock":600,"price":2500}`

## 测试流程（推荐）

### 1) 基础功能验证

1. 初始化库存
   - 调用：`POST /api/admin/voucher/1/stock/500`
2. 单用户下单
   - 调用：`POST /api/seckill/1`，请求体：`{"userId":1001}`
3. 重复下单校验（一人一单）
   - 使用同一 `userId` 重复请求，预期被拦截。
4. 支付流程验证
   - 调用：`POST /api/order/{orderId}/pay`，确认订单状态更新。

### 2) 并发与超卖验证

1. 再次准备库存（如 500）
2. 执行并发压测脚本：
   - `powershell -ExecutionPolicy Bypass -File scripts/load-test.ps1 -Users 500 -Concurrency 50 -VoucherId 1`
3. 观察结果：
   - 成功下单数不超过库存。
   - 不出现负库存与明显超卖。

### 3) 缓存策略验证

1. 热点查询接口压测：`GET /api/voucher/{voucherId}`
2. 观察高并发下响应时间与吞吐表现。
3. 针对不存在的 `voucherId` 重复查询，确认空值缓存生效，数据库压力可控。

### 4) 限流与防刷验证

1. 使用同一 IP 或同一用户短时间内高频请求秒杀接口。
2. 预期触发滑动窗口限流，出现拦截响应。
3. 结合指标确认限流命中数量增长。

### 5) 消息队列与延迟回滚验证

1. 下单后不支付，等待延迟消息触发。
2. 到达超时时间后，确认订单关闭且库存回滚成功。
3. 检查日志，确认下单主链路与后处理链路已异步解耦。

### 6) 指标观测验证

- 秒杀成功计数：`GET /actuator/metrics/mealhub.seckill.success`
- 秒杀失败计数：`GET /actuator/metrics/mealhub.seckill.fail`
- 限流拦截计数：`GET /actuator/metrics/mealhub.ratelimit.blocked`

### 7) Canal 缓存一致性验证（可选）

1. 参考 `CANAL_SETUP.md` 完成 MySQL + Canal 环境。
2. 在 MySQL 直接更新券数据。
3. 观察 Redis 缓存是否被异步删除或刷新，验证 Binlog 驱动的一致性策略。

## 相关文档

- Canal 配置说明：`CANAL_SETUP.md`
- 启动与联调指南：`STARTUP.md`
- 压测证据与量化口径：`BENCHMARK.md`
- 项目与简历映射：`RESUME_MAPPING.md`
