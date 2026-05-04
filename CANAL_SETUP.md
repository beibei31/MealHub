# Canal 启动与验证（Binlog 驱动缓存一致性）

## 目标

使用 Canal 订阅 MySQL Binlog 变更事件，在券数据变更时**异步驱逐/刷新 Redis + Caffeine 缓存**，实现“业务写逻辑”与“缓存更新逻辑”的解耦。

## 1) MySQL 前置条件

### 1.1 开启 Binlog（ROW）

本项目已在 `my.cnf` 与 `docker-compose.yml` 中开启：

- `log-bin=mysql-bin`
- `binlog-format=ROW`
- `server-id` 非 0

### 1.2 创建 Canal 用户（复制权限）

项目内提供：`docker/mysql-init/01-canal-user.sql`（用户 `canal` / 密码 `canal`）。

注意：该 SQL **只会在 MySQL 数据目录首次初始化时自动执行**。如果你本机已经有旧的 `mysql-data` volume，需要手动执行：

```powershell
docker exec mealhub-mysql mysql -uroot -p123456 -e "CREATE USER IF NOT EXISTS 'canal'@'%' IDENTIFIED BY 'canal'; GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%'; FLUSH PRIVILEGES;"
```

## 2) 启动 Canal Server（Docker Compose）

本项目已包含 `canal-server` 服务（`docker-compose.yml`）。

配置挂载位置：

- `docker/canal/conf/canal.properties`
  - 已设置 `canal.destinations=mealhub`
- `docker/canal/conf/mealhub/instance.properties`
  - `canal.instance.master.address=mealhub-mysql:3306`
  - `canal.instance.dbUsername=canal`
  - `canal.instance.dbPassword=canal`
  - `canal.instance.filter.regex=mealhub\\.voucher`

启动：

```powershell
docker compose up -d canal-server
docker logs canal-server --tail 80
```

## 3) 应用侧配置（Spring Boot）

在 `src/main/resources/application.yml` 确认：

- `mealhub.canal.enabled=true`
- `mealhub.canal.host=127.0.0.1`
- `mealhub.canal.port=11111`
- `mealhub.canal.destination=mealhub`
- `mealhub.canal.filter=mealhub.voucher`

启动应用后，看到日志 `Canal client started` 表示 Java 客户端已启动并准备连接 canal-server。

## 4) 验证步骤（眼见为实）

### 4.1 预热缓存

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

### 4.2 直接更新 MySQL（触发 Binlog）

```powershell
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "UPDATE voucher SET title='CanalTest' WHERE id=1;"
```

### 4.3 再次查询接口，确认读到新值

```powershell
Invoke-RestMethod http://localhost:8080/api/voucher/1 | ConvertTo-Json -Compress
```

### 4.4 验证 Redis 缓存内容

```powershell
docker exec mealhub-redis redis-cli GET "cache:voucher:1"
```

### 4.5 排障（最常用）

- 查看 canal-server 实例日志：

```powershell
docker exec canal-server sh -lc "tail -n 120 /home/admin/canal-server/logs/mealhub/mealhub.log"
```

- 若出现 `Access denied for user 'canal'`，说明 MySQL 用户/权限未正确创建或未刷新，请回到“1.2 创建 Canal 用户”重做，然后重启：

```powershell
docker compose restart canal-server
```
