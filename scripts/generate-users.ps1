param(
  [int]$Count = 5000,
  [int]$StartUserId = 100001,
  [string]$OutFile = "users.csv"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$users = 0..($Count - 1) | ForEach-Object { $StartUserId + $_ }
$users | Set-Content -Path $OutFile -Encoding UTF8

Write-Host ("Generated {0} users to {1}" -f $Count, (Resolve-Path $OutFile))
