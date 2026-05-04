param(
  [string]$BaseUrl = "http://localhost:8080",
  [int]$VoucherId = 1,
  [long]$UserId = 100001,
  [int]$WaitSeconds = 70,
  [int]$InitialStock = 1
)

$ErrorActionPreference = "Stop"

Write-Host "==== MealHub timeout cancel smoke test ====" -ForegroundColor Cyan
Write-Host "Need: mq-timeout-delay-level=5, app restarted, Docker MySQL+Redis+RMQ up." -ForegroundColor Yellow

$health = Invoke-RestMethod -Uri "$BaseUrl/actuator/health" -TimeoutSec 5
if ($health.status -ne "UP") {
  throw "Actuator not UP: $( $health | ConvertTo-Json -Compress )"
}

Write-Host ""
Write-Host "[1] TRUNCATE voucher_order + FLUSHALL" -ForegroundColor Green
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "TRUNCATE TABLE voucher_order;"
if ($LASTEXITCODE -ne 0) { throw "MySQL truncate failed" }
docker exec mealhub-redis redis-cli FLUSHALL | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Redis FLUSHALL failed" }

Write-Host ""
Write-Host "[2] Set seckill stock = $InitialStock" -ForegroundColor Green
$r = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/admin/voucher/$VoucherId/stock/$InitialStock" -TimeoutSec 30
Write-Host ( $r | ConvertTo-Json -Compress )

Write-Host ""
Write-Host "[3] Seckill userId=$UserId" -ForegroundColor Green
$body = @{ userId = $UserId } | ConvertTo-Json
$resp = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/seckill/$VoucherId" -ContentType "application/json" -Body $body -TimeoutSec 60
Write-Host ( $resp | ConvertTo-Json -Compress )

Write-Host ""
Write-Host "[4] Redis right after (stock=0, set has user)" -ForegroundColor Green
$stk = docker exec mealhub-redis redis-cli GET "seckill:stock:$VoucherId"
Write-Host "GET seckill:stock:$VoucherId => $stk"
$members = docker exec mealhub-redis redis-cli SMEMBERS "seckill:order:user:$VoucherId"
Write-Host "SMEMBERS seckill:order:user:$VoucherId => $members"

Write-Host ""
Write-Host "[4b] MySQL (status 0 = pending pay)" -ForegroundColor Green
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "SELECT id,user_id,voucher_id,status FROM voucher_order ORDER BY id;"

Write-Host ""
Write-Host "[5] Wait ${WaitSeconds}s (level 5 ~ 1 min) ..." -ForegroundColor Yellow
Start-Sleep -Seconds $WaitSeconds

Write-Host ""
Write-Host "[6] Redis after timeout" -ForegroundColor Green
$stk2 = docker exec mealhub-redis redis-cli GET "seckill:stock:$VoucherId"
Write-Host "GET seckill:stock:$VoucherId => $stk2 (expect $InitialStock)"
$members2 = docker exec mealhub-redis redis-cli SMEMBERS "seckill:order:user:$VoucherId"
Write-Host "SMEMBERS seckill:order:user:$VoucherId => $members2 (expect empty)"

Write-Host ""
Write-Host "[6b] MySQL (status 2 = cancelled unpaid)" -ForegroundColor Green
docker exec mealhub-mysql mysql -uroot -p123456 mealhub -e "SELECT id,user_id,voucher_id,status FROM voucher_order ORDER BY id;"

Write-Host ""
Write-Host "DONE. Set mealhub.order.mq-timeout-delay-level back to 14 in application.yml" -ForegroundColor Cyan
