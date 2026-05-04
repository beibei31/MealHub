# MealHub Benchmark Evidence

本文档用于把简历中的量化描述落到可复现的测试口径、命令和证据文件上。原则：**只记录已经跑出的结果；未跑出的数字保留复现方法，不伪造结论。**

## 0. 测试文件归档结构

为避免根目录堆积临时产物，当前仅保留最后有效测试流程所需文件：

```text
benchmark/
  data/
    users.csv
  jmx/
    seckill_test.jmx
    voucher_cache_benchmark.jmx
    voucher_null_fixed_id_test.jmx
  results/
    seckill/result.jtl
    cache/result_baseline.jtl
    cache/result_cache.jtl
    null-cache/result_null_fixed.jtl
  reports/
    seckill/
    null-fixed/
```

已清理的临时/过期产物：

- `voucher_null_penetration_test.jmx`：大范围随机负数 ID 测试，已被固定 ID 测试替代。
- `result_penetration.jtl`：对应上面的旧随机穿透结果，已不再作为最终证据。
- 根目录下的 `*.log` 与旧 `reports/` 临时日志：不作为最终证据保留。

## 1. 当前已留存的压测证据

### 1.1 秒杀异步下单链路（JMeter）

证据文件：

- `benchmark/results/seckill/result.jtl`
- `benchmark/reports/seckill/index.html`
- `benchmark/jmx/seckill_test.jmx`

分析命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\seckill\result.jtl
```

当前 `benchmark/results/seckill/result.jtl` 分析结果：

```text
Total: 5000
Success: 4843 (96.86%)
Failed: 157 (3.14%)
Latency(ms): Avg=1303.86, P95=1882, P99=2218
ResponseCode:
  200 -> 4843 (96.86%)
  Non HTTP response code: java.net.SocketException -> 157 (3.14%)
Failed reason:
  Permission denied: connect -> 157
```

基于 `timeStamp + elapsed` 计算得到：

```text
DurationSec       : 4.93
TotalThroughput   : 1014.20 req/s
SuccessThroughput : 982.35 success/s
```

当前可支撑的表述：

> 本地 JMeter 5000 请求压测中，总请求吞吐约 1000+ req/s；业务成功吞吐约 982 success/s，仍需进一步调优网络连接错误后再稳定宣称“业务成功 1000+ QPS”。

### 1.2 热点查询多级缓存 A/B 压测

证据文件：

- `benchmark/results/cache/result_baseline.jtl`
- `benchmark/results/cache/result_cache.jtl`
- `benchmark/jmx/voucher_cache_benchmark.jmx`

测试口径：

- Baseline A：`mealhub.cache.force-db=true`，`GET /api/voucher/1` 强制绕过 Caffeine/Redis，直接查 MySQL。
- Cache B：`mealhub.cache.force-db=false`，预热后走 Caffeine + Redis 多级缓存。
- 两轮使用同一 JMeter 计划与同一压测口径。

Baseline A（纯 DB）：

```text
Total: 12000
Success: 12000 (100%)
Latency(ms): Avg=404.16, P95=711, P99=1290
Throughput(req/s): Total=1182.27, Success=1182.27, DurationSec=10.15
```

Caffeine + Redis B：

```text
Total: 191480
Success: 191480 (100%)
Latency(ms): Avg=24.70, P95=48, P99=80
Throughput(req/s): Total=19360.97, Success=19360.97, DurationSec=9.89
```

提升计算：

```text
提升比例 = (19360.97 - 1182.27) / 1182.27 * 100%
        = 1537.61%

吞吐倍数 = 19360.97 / 1182.27
        = 16.38x
```

可支撑表述：

> 通过 Caffeine + Redis 多级缓存，热点查询接口在本机同口径压测下由 1182.27 QPS 提升至 19360.97 QPS，吞吐提升约 1537.61%，约为纯 DB 查询的 16.38 倍。简历中写“提升 40%”属于保守表述。

### 1.3 Redis / MySQL 最终一致性对账

对账命令：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\reconcile.ps1 -VoucherId 1 -InitialStock 5000
```

已验证过的 PASS 结果口径：

```text
Redis consumed        = 343
Redis user set count  = 343
MySQL order count     = 343
Gap(set - mysql)      = 0
Gap(consumed - mysql) = 0
RESULT                = PASS
```

这项支撑：

- Redis Lua 预扣成功的请求最终落到 MySQL。
- RocketMQ 异步下单链路具备最终一致性。
- 对账 Gap 为 0 时，才算通过。

### 1.4 RocketMQ 延迟关单 + Lua 回滚

证据脚本：

- `scripts/timeout-smoke-test.ps1`
- `src/main/resources/lua/rollback.lua`

缩时验证命令：

```powershell
# 先临时将 src/main/resources/application.yml 中 mealhub.order.mq-timeout-delay-level 改为 5，并重启应用
powershell -ExecutionPolicy Bypass -NoProfile -File .\scripts\timeout-smoke-test.ps1 -WaitSeconds 70
```

已验证口径：

```text
秒杀后 Redis stock = 0
秒杀后 Redis user set 包含 userId
秒杀后 MySQL status = 0
等待约 70s 后 Redis stock = 1
等待约 70s 后 Redis user set 为空
等待约 70s 后 MySQL status = 2
```

生产口径：

- `mealhub.order.timeout-ms=600000`
- `mealhub.order.mq-timeout-delay-level=14`
- 默认 RocketMQ Level 14 约 10 分钟

这项支撑：

> 基于 RocketMQ 延迟消息（Level 14）实现 10 分钟未支付订单自动关单，并利用 Lua 脚本原子化回滚 Redis 库存与防重集合。

### 1.5 Canal Binlog 缓存一致性

验证命令：

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "UPDATE voucher SET title='CanalTest' WHERE id=1;"
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
docker exec mealhub-redis redis-cli GET "cache:voucher:1"
```

已验证口径：

```text
MySQL voucher.title 更新为 CanalTest
再次请求 GET /api/voucher/1 返回 CanalTest
Redis cache:voucher:1 内容同步为 CanalTest
canal-server mealhub.log 显示 find start position successfully，进入 binlog dump
```

这项支撑：

> Canal 监听 MySQL Binlog 后异步驱逐/刷新 Redis 缓存，缓存更新逻辑与业务写逻辑解耦。

### 1.6 空值缓存大范围随机穿透压测（历史结论，文件已清理）

说明：这一轮用于发现测试口径问题，不作为最终证据文件保留；最终证据使用下面 `1.7` 的固定非法 ID 测试。

测试口径：

- Redis 执行 `FLUSHALL` 后开跑。
- JMeter 计划：1000 线程，循环 2 次，总计 2000 请求。
- 请求路径：`/api/voucher/${__Random(-10000,-1)}`。

JTL 分析结果：

```text
Total: 2000
Success: 1715 (85.75%)
Failed: 285 (14.25%)
Latency(ms): Avg=904.88, P95=1695, P99=1706
Throughput(req/s): Total=634.92, Success=544.44, DurationSec=3.15
ResponseCode:
  200 -> 1715 (85.75%)
  Non HTTP response code: java.net.SocketException -> 285 (14.25%)
Failed reason:
  Permission denied: connect -> 285
```

Redis 证据：

```text
docker exec mealhub-redis redis-cli KEYS *voucher*
```

本轮压测后 Redis 中出现大量形如 `cache:voucher:-750`、`cache:voucher:-1444`、`cache:voucher:-1334` 的负数 voucher key，说明不存在券 ID 会被写入空值缓存。

需要注意：

- 这轮的 285 个失败从 JTL 看是 `java.net.SocketException: Permission denied: connect`，不是业务限流或系统崩溃。
- 当前 actuator 指标里 `mealhub.ratelimit.blocked=0`，所以不能把这 285 个失败归因于滑动窗口限流。
- 当前 `mealhub.voucher.db.query` 读数为 `1682`；由于本轮使用 `-10000 ~ -1` 的大范围随机 ID，重复命中概率低，空值缓存更适合证明“缓存落盘”，还不足以直接证明“95% 拦截率”。

结论：

> 本轮已经证明空值缓存会为恶意负数 ID 生成 Redis key，但“95% 以上拦截率”仍建议使用固定不存在 ID 或小范围随机 ID 再跑一轮，并记录压测前后的 `mealhub.voucher.db.query` 差值。

### 1.7 空值缓存固定非法 ID 狙击测试（最终保留证据）

证据文件：

- `benchmark/jmx/voucher_null_fixed_id_test.jmx`
- `benchmark/results/null-cache/result_null_fixed.jtl`
- `benchmark/reports/null-fixed/`

测试口径：

- 固定非法 ID：`GET /api/voucher/-888`
- 线程组：1000 线程，循环 5 次，总计 5000 请求
- HTTP KeepAlive：已开启，减少 Windows 临时端口耗尽导致的 `Permission denied: connect`
- 指标：`mealhub.voucher.db.query` 压测前后差值

执行前清理 Redis 中该 key：

```powershell
docker exec mealhub-redis redis-cli DEL "cache:voucher:-888"
```

记录压测前 DB 查询计数：

```powershell
$before = (Invoke-RestMethod http://localhost:8080/actuator/metrics/mealhub.voucher.db.query).measurements[0].value
$before
```

执行压测：

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\voucher_null_fixed_id_test.jmx -l .\benchmark\results\null-cache\result_null_fixed.jtl -e -o .\benchmark\reports\null-fixed
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\null-cache\result_null_fixed.jtl
```

记录压测后 DB 查询计数并计算拦截率：

```powershell
$after = (Invoke-RestMethod http://localhost:8080/actuator/metrics/mealhub.voucher.db.query).measurements[0].value
$dbHits = $after - $before
$blockRate = [Math]::Round(((5000 - $dbHits) / 5000.0) * 100, 2)
"DB hits=$dbHits, blockRate=$blockRate%"
```

验证 Redis 空值缓存与 TTL：

```powershell
docker exec mealhub-redis redis-cli GET "cache:voucher:-888"
docker exec mealhub-redis redis-cli TTL "cache:voucher:-888"
```

理论最优结果：

```text
Total requests : 5000
DB hits        : 1
Block rate     : (5000 - 1) / 5000 * 100% = 99.98%
```

本机实测结果（预热空值缓存后）：

```text
Preheat:
  GET /api/voucher/-888
  Response data.voucher = null

JMeter:
  Total: 5000
  Success: 4983 (99.66%)
  Failed: 17 (0.34%)
  Latency(ms): Avg=70.16, P95=476, P99=510
  Throughput(req/s): Total=4587.16, Success=4571.56, DurationSec=1.09
  Failed reason: Permission denied: connect -> 17

DB metric:
  DB hits   : 0
  BlockRate : 100.00%
```

本轮说明：

- 预热后 `cache:voucher:-888` 已存在，后续 5000 次固定非法 ID 攻击没有新增 DB 查询。
- `mealhub.voucher.db.query` 压测前后差值为 `0`，DB 拦截率为 `100.00%`。
- 17 个失败仍为本机发压侧 `Permission denied: connect`，不是业务失败，也不是服务端错误。

可支撑表述：

> 在固定非法 ID 高频穿透攻击下，空值缓存将首次未命中结果写入 Redis；预热后 5000 次攻击没有新增 DB 查询，DB 拦截率达到 100.00%。在随机 ID 攻击下，DB 压力下降比例与 ID 重合度成正比。

### 1.8 Redis + AOP 滑动窗口限流验证

测试口径：

- 临时配置：

```yaml
mealhub:
  ratelimit:
    seckill:
      window-seconds: 10
      max-requests: 5
```

- 同一 IP、同一 `userId=999001`
- 10 秒窗口内连续请求 `POST /api/seckill/1` 共 20 次
- 库存预置：`POST /api/admin/voucher/1/stock/100`

请求结果：

```text
1st request:
  {"success":true,"message":"OK","data":1863702134492495873}

2nd - 5th requests:
  {"success":false,"message":"Duplicate order is not allowed","data":null}

6th - 20th requests:
  {"success":false,"message":"Seckill too frequent","data":null}
```

指标验证：

```powershell
Invoke-RestMethod http://localhost:8080/actuator/metrics/mealhub.ratelimit.blocked | ConvertTo-Json -Compress
```

实际结果：

```json
{"name":"mealhub.ratelimit.blocked","measurements":[{"statistic":"COUNT","value":15.0}],"availableTags":[]}
```

结论：

```text
Total requests        : 20
Window max requests   : 5
Rate limited requests : 15
Metric blocked count  : 15
```

这与滑动窗口限流预期完全一致：前 5 次请求进入业务逻辑，第 6 次起被 `RateLimitAspect` 拦截，返回 `Seckill too frequent`，并累加 `mealhub.ratelimit.blocked` 指标。

验证后恢复压测配置：

```yaml
mealhub:
  ratelimit:
    seckill:
      max-requests: 100000
```

## 2. 简历量化项与当前证据状态

| 简历描述 | 当前状态 | 证据 |
| --- | --- | --- |
| Caffeine + Redis 多级缓存 | 代码已实现 | `VoucherQueryService`、`CaffeineConfig` |
| 热点接口吞吐量提升 40% | 已验证，实际远超 40% | 1182.27 QPS -> 19360.97 QPS，提升 1537.61%，约 16.38x |
| 逻辑过期解决缓存击穿 | 代码已实现 | `logicalExpireTime` + 逻辑过期重建 |
| 空值缓存 + 随机 TTL 拦截 95% 穿透 | 已验证 | 固定非法 ID 预热后 5000 次攻击 DB hits=0，拦截率 100.00%；大范围随机 ID 下拦截效果与 ID 重合度相关 |
| Canal Binlog 异步更新缓存 | 已验证 | `canal-server` + `GET /api/voucher/1` 返回新值 |
| Redis + Lua 原子扣减库存 | 已实现 | `src/main/resources/lua/seckill.lua` |
| MySQL 唯一索引兜底一人一单 | 已实现 | `schema.sql`、`OrderService.createVoucherOrder` |
| 本地全链路异步吞吐 1000+ QPS | 部分支撑 | 总吞吐 1014.20 req/s；业务成功吞吐 982.35 success/s |
| 集群扩展支撑 5000+ 流量洪峰 | 架构推导，待压测 | 需多实例/网关/分布式压测报告 |
| RocketMQ 延迟消息 10 分钟关单 | 已实现并缩时验证 | `mq-timeout-delay-level=14`，缩时 Level 5 验证通过 |
| Lua 原子回滚库存与防重集合 | 已实现 | `src/main/resources/lua/rollback.lua` |
| Redis + AOP 滑动窗口限流 | 已验证 | `max-requests=5` 时 20 次请求中 15 次返回 `Seckill too frequent`，`mealhub.ratelimit.blocked=15` |

## 3. 后续补测计划

### 3.1 热点接口吞吐提升 40%

目标：证明 `Caffeine + Redis` 相对仅 Redis 或直接查库的热点接口吞吐提升。

已补齐工程化测试开关，避免手动改删 Java 代码：

- `mealhub.cache.force-db=true`：强制 `GET /api/voucher/{id}` 绕过 Caffeine/Redis，直接查 MySQL，作为 Baseline A。
- `mealhub.cache.force-db=false`：恢复 Caffeine + Redis 多级缓存，作为优化后 B。
- JMeter 计划：`benchmark/jmx/voucher_cache_benchmark.jmx`，默认 500 线程、Ramp-up 1 秒、持续 10 秒，请求 `GET /api/voucher/1`。

#### A. 获取纯 DB Baseline

1. 修改 `src/main/resources/application.yml`：

```yaml
mealhub:
  cache:
    force-db: true
```

2. 重启 Spring Boot。

3. 执行压测：

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\voucher_cache_benchmark.jmx -l .\benchmark\results\cache\result_baseline.jtl -e -o .\benchmark\reports\cache-db
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\cache\result_baseline.jtl
```

记录输出中的：

```text
Throughput(req/s): Total=A, Success=A_success
Latency(ms): Avg=..., P95=..., P99=...
```

#### B. 获取 Caffeine + Redis 多级缓存结果

1. 恢复配置：

```yaml
mealhub:
  cache:
    force-db: false
```

2. 重启 Spring Boot。

3. 预热缓存：

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

4. 用完全相同的 JMeter 计划压测：

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\voucher_cache_benchmark.jmx -l .\benchmark\results\cache\result_cache.jtl -e -o .\benchmark\reports\cache-caffeine-redis
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\cache\result_cache.jtl
```

记录输出中的：

```text
Throughput(req/s): Total=B, Success=B_success
Latency(ms): Avg=..., P95=..., P99=...
```

#### C. 计算提升比例

```text
提升比例 = (B_success - A_success) / A_success * 100%
```

若提升比例 >= 40%，即可在简历中写“热点接口吞吐量提升 40%”。建议保留：

- `benchmark/results/cache/result_baseline.jtl`
- `benchmark/results/cache/result_cache.jtl`
- `benchmark/reports/cache-db/`
- `benchmark/reports/cache-caffeine-redis/`
- 本文档中追加 A/B 数值与计算结果

### 3.2 空值缓存拦截 95% 恶意穿透

目标：证明不存在的 `voucherId` 高频访问不会持续打到 DB。

已补齐 DB 查询指标：

- 指标名：`mealhub.voucher.db.query`
- 代码位置：`BizMetrics.incVoucherDbQuery()` + `VoucherQueryService.findVoucherFromDb()`
- 固定非法 ID 计划：`benchmark/jmx/voucher_null_fixed_id_test.jmx`，默认 1000 线程、循环 5 次，总计 5000 个请求，路径为 `/api/voucher/-888`，推荐用于证明 95%+ 拦截率。
- 大范围随机 ID 计划已经清理，仅保留历史结论；如需重跑可按 `1.6` 的口径临时新建。
- 若目标是验证“95% 以上拦截率”，建议把随机范围收窄到 1~20 个不存在 ID，或者直接使用固定不存在 ID，例如 `/api/voucher/-1`。大范围随机 ID 会制造大量首次访问，DB 查询次数天然偏高，不适合证明拦截率。

#### A. 清理战场

```powershell
docker exec mealhub-redis redis-cli FLUSHALL
```

确保不要打开 `force-db`：

```yaml
mealhub:
  cache:
    force-db: false
```

重启 Spring Boot 后读取压测前 DB 查询指标：

```powershell
$before = (Invoke-RestMethod http://localhost:8080/actuator/metrics/mealhub.voucher.db.query).measurements[0].value
$before
```

#### B. 执行 2000 次恶意穿透请求

推荐验证 95%+ 拦截率的路径：

```text
/api/voucher/-1
```

或小范围随机：

```text
/api/voucher/${__Random(-20,-1)}
```

如果继续使用 `/api/voucher/${__Random(-10000,-1)}`，更适合验证“空值缓存 key 会落盘”，不适合验证“95% 拦截率”。本项目最终保留 `benchmark/jmx/voucher_null_fixed_id_test.jmx` 作为固定 ID 狙击测试。

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\voucher_null_fixed_id_test.jmx -l .\benchmark\results\null-cache\result_null_fixed.jtl -e -o .\benchmark\reports\null-fixed
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\null-cache\result_null_fixed.jtl
```

压测后读取 DB 查询指标：

```powershell
$after = (Invoke-RestMethod http://localhost:8080/actuator/metrics/mealhub.voucher.db.query).measurements[0].value
$dbHits = $after - $before
$blockRate = [Math]::Round(((2000 - $dbHits) / 2000.0) * 100, 2)
"DB hits=$dbHits, blockRate=$blockRate%"
```

同时查看 Redis 空值缓存：

```powershell
docker exec mealhub-redis redis-cli --scan --pattern "cache:voucher:-*" | Select-Object -First 10
docker exec mealhub-redis redis-cli TTL "cache:voucher:-1"
```

#### C. 计算拦截率

```text
拦截率 = (2000 - dbHits) / 2000 * 100%
```

若拦截率 >= 95%，即可在简历中写“空值缓存拦截 95% 以上恶意穿透请求”。建议保留：

- `benchmark/results/null-cache/result_null_fixed.jtl`
- `benchmark/reports/null-fixed/`
- 压测前后 `mealhub.voucher.db.query` 指标值
- Redis `cache:voucher:-*` key 截图或命令输出

### 3.3 稳定业务成功 1000+ QPS

当前证据显示总吞吐已经超过 1000 req/s，但业务成功吞吐是 982.35 success/s，主要失败为：

```text
java.net.SocketException: Permission denied: connect
```

建议优化/复测：

1. 调整 Windows 临时端口、JMeter 连接复用、线程 ramp-up，避免本机网络端口耗尽或连接被拒。
2. 保持 `$.success == true` JSON 断言。
3. 每轮压测后都执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\seckill\result.jtl
powershell -ExecutionPolicy Bypass -File .\scripts\reconcile.ps1 -VoucherId 1 -InitialStock 5000
```

判定标准：

```text
SuccessThroughput >= 1000 success/s
Gap(set - mysql) = 0
Gap(consumed - mysql) = 0
```

### 3.4 5000+ 流量洪峰

单机代码可通过 RocketMQ、Redis Lua、MySQL 幂等兜底支撑横向扩展，但“5000+ 级流量洪峰”需要集群压测证据。

建议证据：

- 启动 2~3 个 Spring Boot 实例（不同端口）
- 使用 Nginx 或网关做负载均衡
- JMeter 5000 并发/请求压测
- RocketMQ 积压与消费追平截图
- Redis/MySQL 对账 PASS

## 4. 面试表述建议

更稳妥的当前表述：

> 基于 Redis + Lua 实现库存校验、扣减与用户防重的原子化，并通过 MySQL `(user_id, voucher_id)` 唯一索引兜底 MQ 重复投递；本地 5000 请求压测总吞吐约 1000 req/s，配合 Redis/MySQL 对账脚本验证异步链路 Gap 为 0。

热点缓存 benchmark 已补齐后，可升级为：

> 基于 Caffeine + Redis 构建多级缓存，热点查询接口在同口径压测下由 1182.27 QPS 提升至 19360.97 QPS，吞吐提升约 1537.61%，约为纯 DB 查询的 16.38 倍；简历中保守表述为“热点接口吞吐量提升 40%”。

空值缓存完成 95% 小范围恶意 ID 复测后，可追加：

> 结合空值缓存与随机 TTL 拦截恶意穿透请求；在固定非法 ID 高频攻击场景下，预热后 5000 次请求没有新增 DB 查询，DB 拦截率达到 100.00%。

