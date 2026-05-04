# MealHub 测试运行记录

## 当前正在做什么测试

当前测试重点是“秒杀异步下单链路的一致性压测”，不是只看 HTTP 成功率。

目标是在高并发秒杀场景下验证完整链路：

- `Redis + Lua` 能否原子完成库存校验、扣减与一人一单预占。
- `RocketMQ` 能否承接削峰后的下单消息，避免本地内存异步队列在压力下丢任务。
- Consumer 能否最终把 Redis 侧成功扣减的请求落到 MySQL 订单表。
- JMeter 是否只把业务成功的响应计为成功，即 `$.success == true`。
- 压测后 Redis 与 MySQL 是否对账一致，核心指标是 Gap 归零或接近 0。

之前出现过一个关键问题：JMeter 只看 HTTP 200，会把 `success=false` 的业务失败误判为成功。因此现在压测结果必须结合 JSON Path Assertion 与 `scripts/analyze-jtl.ps1` 判断。

## 已完成的测试与结论

### 1. 本地异步链路压测

当时配置为：

- `mealhub.mq.enabled=false`
- 下单消息走 `LocalAsyncOrderPublisher`
- Redis/MySQL 使用 `scripts/reconcile.ps1` 对账

最近一次对账结果：

```text
InitialStock          : 5000
MySQL voucher.stock   : 5000
MySQL order count     : 3
Redis seckill stock   : 4963
Redis user set count  : 37
Redis consumed        : 37
Gap(set - mysql)      : 34
Gap(consumed - mysql) : 34
RESULT                : FAIL
```

结论：Redis 侧已经成功扣减约 37 单，但 MySQL 只落单 3 单，说明瓶颈在本地异步落库链路。这个结果不适合继续围绕本地 `@Async` 调参，因为它不符合简历里“基于消息队列解耦，保障最终一致性”的表述。

### 2. 已修正的配置

已将 `src/main/resources/application.yml` 调整为：

```yaml
mealhub:
  mq:
    enabled: true
  order:
    timeout-ms: 600000
    mq-timeout-delay-level: 14
  ratelimit:
    seckill:
      window-seconds: 10
      max-requests: 100000
```

含义：

- 开启 RocketMQ 下单链路，使用 Broker 持久化消息承接流量。
- `timeout-ms` 与默认 **Level 14（约 10 分钟）** 对齐；`mq-timeout-delay-level` 缩时调试可改为 `5`。
- 暂时放开秒杀限流，避免压测阶段被限流结果干扰。

### 3. 已修正的 JMeter 判断口径

已在 `benchmark/jmx/seckill_test.jmx` 的 `POST /api/seckill/1` 请求下增加 JSON Path Assertion：

```text
JSON Path : $.success
Expected  : true
```

并将主压测线程数调整为：

```text
ThreadGroup.num_threads = 1000
LoopController.loops    = 1
```

因此下一轮测试的成功数不再是“HTTP 200 数量”，而是“业务响应 success=true 数量”。

## 下一轮 RocketMQ 压测流程

### 1. 启动基础设施

启动 MySQL 和 Redis：

```powershell
docker compose up -d
```

确认 RocketMQ NameServer 和 Broker 已启动，并监听：

```text
localhost:9876
```

注意：当前 `docker-compose.yml` 只包含 MySQL 和 Redis，没有包含 RocketMQ。RocketMQ 需要你用本机安装、单独容器或额外 compose 文件启动。

### 2. 重置测试数据

清空旧订单并重置券库存：

```powershell
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "TRUNCATE TABLE voucher_order; UPDATE voucher SET stock = 5000 WHERE id = 1;"
docker exec mealhub-redis redis-cli FLUSHALL
```

重新初始化 Redis 秒杀库存：

```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/admin/voucher/1/stock/5000"
```

### 3. 启动应用

```powershell
mvn -Dmaven.repo.local=.m2/repository spring-boot:run
```

启动后确认日志里没有 RocketMQ producer/consumer 连接失败。

### 4. 执行 1000 并发压测

使用 JMeter 非 GUI 模式：

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\seckill_test.jmx -l .\benchmark\results\seckill\result.jtl
```

如果需要生成 HTML 报告：

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\seckill_test.jmx -l .\benchmark\results\seckill\result.jtl -e -o .\benchmark\reports\seckill
```

### 5. 分析 JTL 真实成功率

```powershell
powershell -ExecutionPolicy Bypass -File scripts/analyze-jtl.ps1 -JtlPath .\benchmark\results\seckill\result.jtl
```

重点看：

- `Success` 是否接近 1000。
- 失败样本是否集中在 `429`、`500`、连接超时或 JSON Assertion 失败。
- 如果 HTTP 200 但 assertion 失败，说明业务返回了 `success=false`。

### 6. 等待 Consumer 消费完成后对账

RocketMQ 是异步落库，压测结束后不要立刻判定失败，可以等待几秒到几十秒再对账：

```powershell
powershell -ExecutionPolicy Bypass -File scripts/reconcile.ps1 -VoucherId 1 -InitialStock 5000
```

通关目标：

```text
Redis user set count ~= MySQL order count
Gap(set - mysql)    = 0
RESULT              = PASS
```

如果 Redis 扣减成功数大于 MySQL 落单数，先看 RocketMQ Consumer 日志与死信/重试消息，而不是先怀疑 Lua。

### 7. 检查数据库连接水位

压测过程中可进入 MySQL 查看连接状态：

```powershell
docker exec -it mealhub-mysql mysql -uroot -p123456 mealhub
```

进入 MySQL 后执行：

```sql
SHOW PROCESSLIST;
```

如果大量连接卡在订单创建 SQL 或事务等待，需要继续看连接池、事务范围、唯一索引和 Consumer 并发配置。

### 8. 缩时验证延迟关单（不必真等 10 分钟）

默认 **`mealhub.order.mq-timeout-delay-level: 14`** 对应 Broker 默认档位表里约 **10 分钟**，与 **`mealhub.order.timeout-ms: 600000`** 对齐。

本地快速验证：在 `application.yml` 把 **`mq-timeout-delay-level` 临时改为 `5`**（默认档位约 **1 分钟**），重启应用。

```yaml
mealhub:
  order:
    timeout-ms: 600000
    mq-timeout-delay-level: 5   # 仅调试；验完改回 14
```

清理数据 → Redis 设置券 1 库存为 1（`POST /api/admin/voucher/1/stock/1`）→ `POST /api/seckill/1` 且 `{"userId":100001}` → 确认 Redis 库存为 0、订单未支付 → 等待约 1 分钟 → Consumer 打出超时消费日志 → MySQL 订单变为已取消类状态、Redis 库存 INCR 回 1、`seckill:order:user:1` 中对 userId 执行 SREM。**验完后务必改回 `14`。**

## 项目改进优先级

### P0：把 RocketMQ 环境纳入一键启动

当前 `docker-compose.yml` 只有 MySQL 和 Redis。简历强调 RocketMQ 解耦，建议补齐 RocketMQ NameServer、Broker、控制台或至少提供 `docker-compose.rocketmq.yml`。

这样面试或演示时可以直接说：项目通过 compose 一键拉起 MySQL、Redis、RocketMQ，压测链路可复现。

### P0：补齐 RocketMQ 可靠性闭环

建议增加：

- 消费失败重试日志与告警指标。
- 消费幂等表或唯一键冲突处理说明。
- 死信队列排查文档。
- Producer 发送失败时的明确降级策略。

这些能支撑“保障最终一致性”，否则只能说“使用了 MQ 异步解耦”。

### P1：延迟关单口径（已与代码对齐）

当前约定：**默认 delay level 14 ≈ 10 分钟**，与 `mealhub.order.timeout-ms: 600000` 一致；档位见 `mealhub.order.mq-timeout-delay-level`。缩时验证见上文「### 8. 缩时验证延迟关单」。

### P1：为压测结果沉淀可展示数据

简历里写了“吞吐量提升 40%”“5000+ QPS”“拦截 95% 以上恶意穿透请求”，这些数字需要可复现依据。建议建立固定 benchmark：

- 缓存前后热点查询 QPS 对比。
- Lua 前后秒杀扣减吞吐对比。
- 空值缓存开启前后 DB 查询次数对比。
- 1000/3000/5000 并发下的 JMeter 报告和 Redis/MySQL 对账结果。

### P1：给 Canal 做可演示闭环

代码已有 Canal 客户端，但默认关闭。建议增加一份最小演示流程：

- 开启 `mealhub.canal.enabled=true`
- 直接更新 MySQL `voucher` 表
- 观察 Redis/Caffeine 缓存失效
- 再次查询接口拿到新值

这样“业务代码与缓存更新逻辑彻底解耦”更有说服力。

### P2：加强观测指标

建议补充 Micrometer 指标：

- Lua 秒杀成功/库存不足/重复下单计数。
- RocketMQ 发送成功/失败计数。
- Consumer 消费成功/失败/耗时。
- Redis/MySQL 对账 Gap 指标。
- 限流命中数与限流维度分布。

这些指标可以直接服务简历里的“稳定性提升”和“高并发场景可观测”。

### P2：补充自动化集成测试

建议用 Testcontainers 或 compose profile 做集成测试：

- Redis + Lua 原子扣减不超卖。
- 同一用户重复下单只生成一单。
- MQ 消费后 Redis/MySQL 最终一致。
- 超时未支付自动关单并回滚库存。

这样项目不仅能跑压测，也能证明核心并发正确性。
