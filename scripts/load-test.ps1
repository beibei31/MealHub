param(
  [int]$Users = 100,
  [int]$Concurrency = 20,
  [int]$VoucherId = 1,
  [string]$BaseUrl = "http://localhost:8080"
)

$jobs = @()
$results = [System.Collections.Concurrent.ConcurrentBag[double]]::new()

1..$Users | ForEach-Object {
  $userId = 100000 + $_
  while (@($jobs | Where-Object { $_.State -eq 'Running' }).Count -ge $Concurrency) {
    Start-Sleep -Milliseconds 100
    $done = $jobs | Where-Object { $_.State -ne 'Running' }
    foreach ($j in $done) {
      $r = Receive-Job $j -ErrorAction SilentlyContinue
      if ($null -ne $r) { $results.Add([double]$r) }
      Remove-Job $j -Force
    }
    $jobs = $jobs | Where-Object { $_.State -eq 'Running' }
  }

  $jobs += Start-Job -ScriptBlock {
    param($BaseUrl, $VoucherId, $userId)
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    try {
      $body = @{ userId = $userId } | ConvertTo-Json
      $resp = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/seckill/$VoucherId" -ContentType "application/json" -Body $body -TimeoutSec 5
      $sw.Stop()
      if ($resp.success -eq $true) { return $sw.Elapsed.TotalMilliseconds }
      return -1
    } catch {
      $sw.Stop()
      return -1
    }
  } -ArgumentList $BaseUrl, $VoucherId, $userId
}

Wait-Job $jobs | Out-Null
foreach ($j in $jobs) {
  $r = Receive-Job $j -ErrorAction SilentlyContinue
  if ($null -ne $r) { $results.Add([double]$r) }
  Remove-Job $j -Force
}

$ok = $results | Where-Object { $_ -ge 0 }
$fail = $results.Count - $ok.Count
$avg = if ($ok.Count -gt 0) { [Math]::Round((($ok | Measure-Object -Average).Average),2) } else { 0 }
$max = if ($ok.Count -gt 0) { [Math]::Round((($ok | Measure-Object -Maximum).Maximum),2) } else { 0 }
$min = if ($ok.Count -gt 0) { [Math]::Round((($ok | Measure-Object -Minimum).Minimum),2) } else { 0 }
Write-Host "Total=$($results.Count) Success=$($ok.Count) Failed=$fail AvgMs=$avg MinMs=$min MaxMs=$max"
