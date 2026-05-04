# MealHub 启动指南（本机一键跑通）

## 0. 环境要求

- JDK 17
- Maven（或 IDE 自带 Maven）
- Docker Desktop（可运行 `docker` / `docker compose`）
- Windows PowerShell

## 1. 启动依赖（MySQL / Redis / RocketMQ / Canal）

在项目根目录执行：

```powershell
cd E:\project\codex\MealHub
docker compose up -d
docker ps --format "table {{.Names}}\t{{.Status}}"
```

预期看到（至少）这些容器为 `Up`：

- `mealhub-mysql`
- `mealhub-redis`
- `rmqnamesrv`
- `rmqbroker`
- `canal-server`

## 2. 启动应用（Spring Boot）

```powershell
cd E:\project\codex\MealHub
mvn -Dmaven.repo.local=.m2/repository -DskipTests spring-boot:run
```

验证健康：

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health | ConvertTo-Json -Compress
```

预期：

```json
{"status":"UP"}
```

## 3. 核心配置开关（application.yml）

文件：`src/main/resources/application.yml`

- **RocketMQ 异步下单开关**
  - `mealhub.mq.enabled: true`
- **延迟关单**
  - `mealhub.order.timeout-ms: 600000`（10 分钟口径）
  - `mealhub.order.mq-timeout-delay-level: 14`（默认约 10 分钟；缩时验证可临时改 5）
- **Canal 开关**
  - `mealhub.canal.enabled: true`
  - `mealhub.canal.destination: mealhub`
  - `mealhub.canal.filter: mealhub.voucher`

## 4. 基础功能验证（推荐顺序）

### 4.1 初始化库存

```powershell
Invoke-RestMethod -Method Post http://localhost:8080/api/admin/voucher/1/stock/5000 | ConvertTo-Json -Compress
```

### 4.2 秒杀下单（同步返回 orderId）

```powershell
$body = @{ userId = 100001 } | ConvertTo-Json
Invoke-RestMethod -Method Post http://localhost:8080/api/seckill/1 -ContentType "application/json" -Body $body | ConvertTo-Json -Compress
```

### 4.3 查询券信息（验证缓存链路）

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

## 5. 缩时验证“延迟关单 + Lua 原子回滚”（1 分钟）

1) 在 `application.yml` 临时改：

```yaml
mealhub:
  order:
    mq-timeout-delay-level: 5
```

2) **重启 Spring Boot**（必须重启使配置生效）

3) 运行脚本（自动清库、设库存=1、下单、等待、复查）：

```powershell
powershell -ExecutionPolicy Bypass -NoProfile -File .\scripts\timeout-smoke-test.ps1 -WaitSeconds 70
```

4) 验证通过后，把 `mq-timeout-delay-level` **改回 14**，并重启应用。

## 6. 并发压测（JMeter）

测试计划：`benchmark/jmx/seckill_test.jmx`（已包含 `$.success == true` 断言）

```powershell
E:\tool\apache-jmeter-5.6.3\bin\jmeter.bat -n -t .\benchmark\jmx\seckill_test.jmx -l .\benchmark\results\seckill\result.jtl
powershell -ExecutionPolicy Bypass -File .\scripts\analyze-jtl.ps1 -JtlPath .\benchmark\results\seckill\result.jtl
```

压测后对账（Redis 扣减 ≈ MySQL 落单，Gap 归零为 PASS）：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\reconcile.ps1 -VoucherId 1 -InitialStock 5000
```

## 7. Canal 验证（Binlog 驱动缓存一致性）

1) 先请求一次券接口预热缓存：

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

2) 直接在 MySQL 更新券（触发 binlog）：

```powershell
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "UPDATE voucher SET title='CanalTest' WHERE id=1;"
```

3) 再次请求券接口，确认返回新值：

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

4) 如需排查 canal-server：

```powershell
docker logs canal-server --tail 100
docker exec canal-server sh -lc "tail -n 80 /home/admin/canal-server/logs/mealhub/mealhub.log"
```

## 8. 常见问题排查

- **8080 端口被占用**
  - `netstat -ano | findstr ":8080"` 找到 PID 后结束进程
- **canal-server 连接 MySQL 报 1045**
  - 需要创建 `canal` 用户并授权：

```powershell
docker exec mealhub-mysql mysql -uroot -p123456 -e "CREATE USER IF NOT EXISTS 'canal'@'%' IDENTIFIED BY 'canal'; GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%'; FLUSH PRIVILEGES;"
docker compose restart canal-server
```

- **RocketMQ 不通**
  - 确认 `rmqnamesrv` / `rmqbroker` 都是 Up
  - 应用侧配置 `rocketmq.name-server: localhost:9876`

