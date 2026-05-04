param(
  [string]$BaseUrl = "http://localhost:8080",
  [int]$VoucherId = 1,
  [int]$StockPerRound = 1000,
  [string]$OutDir = "reports",
  [int]$CooldownSeconds = 2
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$loadTestPath = Join-Path $PSScriptRoot "load-test.ps1"
if (-not (Test-Path $loadTestPath)) {
  throw "Missing load test script: $loadTestPath"
}

if (-not (Test-Path $OutDir)) {
  New-Item -ItemType Directory -Path $OutDir | Out-Null
}

$timestamp = Get-Date -Format "yyyyMMdd-HHmmss"
$rawLogPath = Join-Path $OutDir ("benchmark-{0}.log" -f $timestamp)
$csvPath = Join-Path $OutDir ("benchmark-{0}.csv" -f $timestamp)
$mdPath = Join-Path $OutDir ("benchmark-{0}.md" -f $timestamp)

# You can tune these tiers based on machine capacity.
$tiers = @(
  @{ Users = 500; Concurrency = 50 },
  @{ Users = 1000; Concurrency = 100 },
  @{ Users = 2000; Concurrency = 200 },
  @{ Users = 3000; Concurrency = 300 },
  @{ Users = 5000; Concurrency = 500 }
)

$results = New-Object System.Collections.Generic.List[object]

function Invoke-SetStock {
  param(
    [string]$Url,
    [int]$CurrentVoucherId,
    [int]$Stock
  )
  $api = "{0}/api/admin/voucher/{1}/stock/{2}" -f $Url, $CurrentVoucherId, $Stock
  Invoke-RestMethod -Method Post -Uri $api | Out-Null
}

function Parse-LoadTestOutput {
  param(
    [string[]]$Lines
  )
  $line = $Lines | Where-Object { $_ -match "^Total=\d+\s+Success=\d+\s+Failed=\d+\s+AvgMs=" } | Select-Object -Last 1
  if (-not $line) {
    return $null
  }

  $pattern = "^Total=(?<Total>\d+)\s+Success=(?<Success>\d+)\s+Failed=(?<Failed>\d+)\s+AvgMs=(?<AvgMs>[\d\.]+)\s+MinMs=(?<MinMs>[\d\.]+)\s+MaxMs=(?<MaxMs>[\d\.]+)"
  $m = [regex]::Match($line, $pattern)
  if (-not $m.Success) {
    return $null
  }

  return [pscustomobject]@{
    Total   = [int]$m.Groups["Total"].Value
    Success = [int]$m.Groups["Success"].Value
    Failed  = [int]$m.Groups["Failed"].Value
    AvgMs   = [double]$m.Groups["AvgMs"].Value
    MinMs   = [double]$m.Groups["MinMs"].Value
    MaxMs   = [double]$m.Groups["MaxMs"].Value
  }
}

Add-Content -Path $rawLogPath -Value ("Benchmark started at {0}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"))
Add-Content -Path $rawLogPath -Value ("BaseUrl={0}, VoucherId={1}, StockPerRound={2}" -f $BaseUrl, $VoucherId, $StockPerRound)
Add-Content -Path $rawLogPath -Value ""

for ($i = 0; $i -lt $tiers.Count; $i++) {
  $users = [int]$tiers[$i].Users
  $concurrency = [int]$tiers[$i].Concurrency
  $round = $i + 1

  Write-Host ("[Round {0}] Set stock={1}" -f $round, $StockPerRound)
  Invoke-SetStock -Url $BaseUrl -CurrentVoucherId $VoucherId -Stock $StockPerRound

  Write-Host ("[Round {0}] Run load test: Users={1}, Concurrency={2}" -f $round, $users, $concurrency)
  $output = & $loadTestPath -Users $users -Concurrency $concurrency -VoucherId $VoucherId -BaseUrl $BaseUrl 2>&1
  $output | ForEach-Object { Add-Content -Path $rawLogPath -Value $_ }
  Add-Content -Path $rawLogPath -Value ""

  $parsed = Parse-LoadTestOutput -Lines $output
  if ($null -eq $parsed) {
    $results.Add([pscustomobject]@{
      Round       = $round
      Users       = $users
      Concurrency = $concurrency
      Total       = 0
      Success     = 0
      Failed      = 0
      SuccessRate = 0
      AvgMs       = 0
      MinMs       = 0
      MaxMs       = 0
      QPSApprox   = 0
      Note        = "ParseFailed"
    }) | Out-Null
  } else {
    $durationSeconds = if ($parsed.AvgMs -gt 0) { ($parsed.AvgMs * $parsed.Total) / 1000.0 } else { 0 }
    $qpsApprox = if ($durationSeconds -gt 0) { [Math]::Round($parsed.Success / $durationSeconds, 2) } else { 0 }
    $successRate = if ($parsed.Total -gt 0) { [Math]::Round(($parsed.Success * 100.0) / $parsed.Total, 2) } else { 0 }

    $results.Add([pscustomobject]@{
      Round       = $round
      Users       = $users
      Concurrency = $concurrency
      Total       = $parsed.Total
      Success     = $parsed.Success
      Failed      = $parsed.Failed
      SuccessRate = $successRate
      AvgMs       = [Math]::Round($parsed.AvgMs, 2)
      MinMs       = [Math]::Round($parsed.MinMs, 2)
      MaxMs       = [Math]::Round($parsed.MaxMs, 2)
      QPSApprox   = $qpsApprox
      Note        = "OK"
    }) | Out-Null
  }

  if ($i -lt $tiers.Count - 1 -and $CooldownSeconds -gt 0) {
    Write-Host ("[Round {0}] Cooldown {1}s" -f $round, $CooldownSeconds)
    Start-Sleep -Seconds $CooldownSeconds
  }
}

$results | Export-Csv -Path $csvPath -NoTypeInformation -Encoding UTF8

$mdLines = @()
$mdLines += "# MealHub Benchmark Report ($timestamp)"
$mdLines += ""
$mdLines += "- BaseUrl: $BaseUrl"
$mdLines += "- VoucherId: $VoucherId"
$mdLines += "- StockPerRound: $StockPerRound"
$mdLines += ""
$mdLines += "| Round | Users | Concurrency | Total | Success | Failed | SuccessRate(%) | AvgMs | MaxMs | QPSApprox | Note |"
$mdLines += "|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|"
foreach ($r in $results) {
  $mdLines += ("| {0} | {1} | {2} | {3} | {4} | {5} | {6} | {7} | {8} | {9} | {10} |" -f `
    $r.Round, $r.Users, $r.Concurrency, $r.Total, $r.Success, $r.Failed, `
    $r.SuccessRate, $r.AvgMs, $r.MaxMs, $r.QPSApprox, $r.Note)
}
$mdLines += ""
$mdLines += "## Raw log"
$mdLines += "- See: $rawLogPath"

Set-Content -Path $mdPath -Value $mdLines -Encoding UTF8

Write-Host ""
Write-Host "Benchmark done."
Write-Host ("CSV: {0}" -f $csvPath)
Write-Host ("Markdown report: {0}" -f $mdPath)
Write-Host ("Raw log: {0}" -f $rawLogPath)
