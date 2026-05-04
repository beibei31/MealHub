param(
  [string]$JtlPath = "result.jtl",
  [int]$TopN = 10
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

if (-not (Test-Path $JtlPath)) {
  throw "JTL file not found: $JtlPath"
}

function Get-ValueOrDefault {
  param(
    [object]$Value,
    [string]$Fallback = "(empty)"
  )
  if ($null -eq $Value) { return $Fallback }
  $s = [string]$Value
  if ([string]::IsNullOrWhiteSpace($s)) { return $Fallback }
  return $s.Trim()
}

function Convert-ToIntOrZero {
  param(
    [object]$Value
  )
  if ($null -eq $Value) { return 0 }
  $raw = [string]$Value
  if ([string]::IsNullOrWhiteSpace($raw)) { return 0 }
  $n = 0
  if ([int]::TryParse($raw, [ref]$n)) {
    return $n
  }
  return 0
}

function Convert-ToLongOrZero {
  param(
    [object]$Value
  )
  if ($null -eq $Value) { return 0 }
  $raw = [string]$Value
  if ([string]::IsNullOrWhiteSpace($raw)) { return 0 }
  $n = 0L
  if ([long]::TryParse($raw, [ref]$n)) {
    return $n
  }
  return 0
}

function ConvertFrom-JtlCsv {
  param(
    [string]$Path
  )
  $rows = Import-Csv -Path $Path
  if (-not $rows -or $rows.Count -eq 0) {
    return @()
  }

  return $rows | ForEach-Object {
    [pscustomobject]@{
      Timestamp       = Convert-ToLongOrZero $_.timeStamp
      Label           = Get-ValueOrDefault $_.label "(no-label)"
      Success         = (Get-ValueOrDefault $_.success "false").ToLowerInvariant()
      ResponseCode    = Get-ValueOrDefault $_.responseCode
      ResponseMessage = Get-ValueOrDefault $_.responseMessage
      ErrorMessage    = Get-ValueOrDefault $_.failureMessage
      ElapsedMs       = Convert-ToIntOrZero $_.elapsed
      Bytes           = Convert-ToIntOrZero $_.bytes
    }
  }
}

function ConvertFrom-JtlXml {
  param(
    [string]$Path
  )
  [xml]$xml = Get-Content -Path $Path -Raw
  $samples = @($xml.testResults.httpSample + $xml.testResults.sample)
  if (-not $samples -or $samples.Count -eq 0) {
    return @()
  }

  return $samples | ForEach-Object {
    $responseMessage = if ($_.Attributes["rm"]) { $_.Attributes["rm"].Value } else { "(empty)" }
    $errorMessage = if ($_.Attributes["by"]) { $_.Attributes["by"].Value } else { "(empty)" }
    [pscustomobject]@{
      Timestamp       = if ($_.Attributes["ts"]) { [int64]$_.Attributes["ts"].Value } else { 0 }
      Label           = if ($_.Attributes["lb"]) { $_.Attributes["lb"].Value } else { "(no-label)" }
      Success         = if ($_.Attributes["s"]) { $_.Attributes["s"].Value.ToLowerInvariant() } else { "false" }
      ResponseCode    = if ($_.Attributes["rc"]) { $_.Attributes["rc"].Value } else { "(empty)" }
      ResponseMessage = Get-ValueOrDefault $responseMessage
      ErrorMessage    = Get-ValueOrDefault $errorMessage
      ElapsedMs       = if ($_.Attributes["t"]) { [int]$_.Attributes["t"].Value } else { 0 }
      Bytes           = if ($_.Attributes["by"]) { [int]$_.Attributes["by"].Value } else { 0 }
    }
  }
}

function Get-JtlRecords {
  param(
    [string]$Path
  )
  $firstLine = (Get-Content -Path $Path -TotalCount 1)
  if ($null -eq $firstLine -or [string]::IsNullOrWhiteSpace($firstLine)) {
    return @()
  }

  if ($firstLine.TrimStart().StartsWith("<")) {
    return ConvertFrom-JtlXml -Path $Path
  }

  return ConvertFrom-JtlCsv -Path $Path
}

$records = Get-JtlRecords -Path $JtlPath
if (-not $records -or $records.Count -eq 0) {
  throw "No samples found in $JtlPath"
}

$total = $records.Count
$successRows = @($records | Where-Object { $_.Success -eq "true" })
$failedRows = @($records | Where-Object { $_.Success -ne "true" })
$successCount = $successRows.Count
$failCount = $failedRows.Count
$successRate = [Math]::Round(($successCount * 100.0) / $total, 2)
$failRate = [Math]::Round(($failCount * 100.0) / $total, 2)

$avgAll = [Math]::Round((($records | Measure-Object -Property ElapsedMs -Average).Average), 2)
$p95 = ($records | Select-Object -ExpandProperty ElapsedMs | Sort-Object)[[Math]::Min([Math]::Ceiling($total * 0.95) - 1, $total - 1)]
$p99 = ($records | Select-Object -ExpandProperty ElapsedMs | Sort-Object)[[Math]::Min([Math]::Ceiling($total * 0.99) - 1, $total - 1)]

Write-Host "==== JMeter JTL Analysis ===="
Write-Host ("File: {0}" -f (Resolve-Path $JtlPath))
Write-Host ("Total: {0}, Success: {1} ({2}%), Failed: {3} ({4}%)" -f $total, $successCount, $successRate, $failCount, $failRate)
Write-Host ("Latency(ms): Avg={0}, P95={1}, P99={2}" -f $avgAll, $p95, $p99)

$firstTs = $records |
  ForEach-Object { Convert-ToLongOrZero $_.Timestamp } |
  Where-Object { $_ -gt 0 } |
  Measure-Object -Minimum |
  Select-Object -ExpandProperty Minimum
$lastEndTs = $records |
  ForEach-Object { (Convert-ToLongOrZero $_.Timestamp) + $_.ElapsedMs } |
  Measure-Object -Maximum |
  Select-Object -ExpandProperty Maximum
if ($firstTs -gt 0 -and $lastEndTs -gt $firstTs) {
  $durationSec = [Math]::Round(($lastEndTs - $firstTs) / 1000.0, 2)
  $throughput = [Math]::Round($total / $durationSec, 2)
  $successThroughput = [Math]::Round($successCount / $durationSec, 2)
  Write-Host ("Throughput(req/s): Total={0}, Success={1}, DurationSec={2}" -f $throughput, $successThroughput, $durationSec)
}
Write-Host ""

Write-Host "== Response Code Distribution =="
$records |
  Group-Object ResponseCode |
  Sort-Object Count -Descending |
  Select-Object -First $TopN |
  ForEach-Object {
    $pct = [Math]::Round(($_.Count * 100.0) / $total, 2)
    Write-Host ("{0} -> {1} ({2}%)" -f $_.Name, $_.Count, $pct)
  }
Write-Host ""

Write-Host "== Failed Response Message Top =="
if ($failCount -eq 0) {
  Write-Host "No failed samples."
} else {
  $failedRows |
    Group-Object ResponseMessage |
    Sort-Object Count -Descending |
    Select-Object -First $TopN |
    ForEach-Object {
      $pct = [Math]::Round(($_.Count * 100.0) / $failCount, 2)
      Write-Host ("{0} -> {1} ({2}% of failed)" -f $_.Name, $_.Count, $pct)
    }
}
Write-Host ""

Write-Host "== Failed by Label =="
if ($failCount -eq 0) {
  Write-Host "No failed samples."
} else {
  $failedRows |
    Group-Object Label |
    Sort-Object Count -Descending |
    Select-Object -First $TopN |
    ForEach-Object {
      $pct = [Math]::Round(($_.Count * 100.0) / $failCount, 2)
      Write-Host ("{0} -> {1} ({2}% of failed)" -f $_.Name, $_.Count, $pct)
    }
}
