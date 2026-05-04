param(
  [int]$VoucherId = 1,
  [int]$InitialStock = 5000,
  [string]$MysqlContainer = "mealhub-mysql",
  [string]$RedisContainer = "mealhub-redis",
  [string]$MysqlUser = "root",
  [string]$MysqlPasswordPlain = "123456",
  [string]$MysqlDatabase = "mealhub"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Convert-ToIntOrDefault {
  param(
    [string]$Raw,
    [int]$Default = 0
  )
  if ([string]::IsNullOrWhiteSpace($Raw)) {
    return $Default
  }
  $value = 0
  if ([int]::TryParse($Raw.Trim(), [ref]$value)) {
    return $value
  }
  return $Default
}

function Invoke-MysqlScalar {
  param(
    [string]$Sql
  )
  $out = docker exec $MysqlContainer mysql "-u$MysqlUser" "-p$MysqlPasswordPlain" "$MysqlDatabase" -N -e "$Sql"
  if ($LASTEXITCODE -ne 0) {
    throw "MySQL query failed: $Sql"
  }
  if ($null -eq $out) {
    return ""
  }
  return ([string]$out).Trim()
}

function Invoke-RedisScalar {
  param(
    [string[]]$CommandArgs
  )
  $out = docker exec $RedisContainer redis-cli @CommandArgs
  if ($LASTEXITCODE -ne 0) {
    throw "Redis query failed: redis-cli $($CommandArgs -join ' ')"
  }
  if ($null -eq $out) {
    return ""
  }
  return ([string]$out).Trim()
}

$mysqlOrderCountRaw = Invoke-MysqlScalar -Sql "SELECT COUNT(*) FROM voucher_order WHERE voucher_id = $VoucherId;"
$mysqlVoucherStockRaw = Invoke-MysqlScalar -Sql "SELECT stock FROM voucher WHERE id = $VoucherId;"
$redisStockRaw = Invoke-RedisScalar -CommandArgs @("GET", "seckill:stock:$VoucherId")
$redisUserSetCountRaw = Invoke-RedisScalar -CommandArgs @("SCARD", "seckill:order:user:$VoucherId")

$mysqlOrderCount = Convert-ToIntOrDefault -Raw $mysqlOrderCountRaw
$mysqlVoucherStock = Convert-ToIntOrDefault -Raw $mysqlVoucherStockRaw -Default -1
$redisStock = Convert-ToIntOrDefault -Raw $redisStockRaw -Default -1
$redisUserSetCount = Convert-ToIntOrDefault -Raw $redisUserSetCountRaw

$redisConsumed = if ($redisStock -ge 0) { $InitialStock - $redisStock } else { -1 }
$redisMysqlGap = if ($redisConsumed -ge 0) { $redisConsumed - $mysqlOrderCount } else { -999999 }
$setMysqlGap = $redisUserSetCount - $mysqlOrderCount

$isRedisStockValid = $redisStock -ge 0
$isVoucherExists = $mysqlVoucherStock -ge 0
$isGapAcceptable = [Math]::Abs($setMysqlGap) -le 5
$isPass = $isRedisStockValid -and $isVoucherExists -and $isGapAcceptable

Write-Host "==== MealHub Reconciliation ===="
Write-Host ("VoucherId             : {0}" -f $VoucherId)
Write-Host ("InitialStock          : {0}" -f $InitialStock)
Write-Host ("MySQL voucher.stock   : {0}" -f $mysqlVoucherStock)
Write-Host ("MySQL order count     : {0}" -f $mysqlOrderCount)
Write-Host ("Redis seckill stock   : {0}" -f $redisStock)
Write-Host ("Redis user set count  : {0}" -f $redisUserSetCount)
Write-Host ""
Write-Host ("Redis consumed(估算)   : {0}" -f $redisConsumed)
Write-Host ("Gap(set - mysql)      : {0}" -f $setMysqlGap)
Write-Host ("Gap(consumed - mysql) : {0}" -f $redisMysqlGap)
Write-Host ""

if (-not $isRedisStockValid) {
  Write-Host "WARN: Redis stock key missing. Did you call /api/admin/voucher/{id}/stock/{stock} ?" -ForegroundColor Yellow
}
if (-not $isVoucherExists) {
  Write-Host "WARN: Voucher row missing in MySQL." -ForegroundColor Yellow
}

if ($isPass) {
  Write-Host "RESULT: PASS (Redis/MySQL counts are close)" -ForegroundColor Green
} else {
  Write-Host "RESULT: FAIL (Redis/MySQL counts diverge too much)" -ForegroundColor Red
}
