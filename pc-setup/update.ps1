# SY announcer - PC extension updater (runs hourly via Task Scheduler)
$ErrorActionPreference = 'Stop'
$dest = 'C:\sy-announcer-pc'
$url  = 'https://github.com/dirhadl1212/sy-announcer-Public/releases/latest/download/sy-announcer-pc.zip'
$tmp  = Join-Path $env:TEMP 'sy-announcer-pc.zip'
$x    = Join-Path $env:TEMP 'sy-announcer-pc-x'
$log  = 'C:\sy-announcer-updater\update.log'

function Log($m) { Add-Content -Path $log -Value ("{0}  {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm'), $m) }
function Ver($dir) {
  $f = Join-Path $dir 'manifest.json'
  if (-not (Test-Path $f)) { return '' }
  return (Get-Content $f -Raw -Encoding UTF8 | ConvertFrom-Json).version
}

try {
  [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
  Invoke-WebRequest -Uri $url -OutFile $tmp -UseBasicParsing
  if (Test-Path $x) { Remove-Item $x -Recurse -Force }
  Expand-Archive -Path $tmp -DestinationPath $x -Force
  $src = Join-Path $x 'sy-announcer-pc'
  $new = Ver $src
  $old = Ver $dest
  if ($new -and $new -ne $old) {
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    # copy everything except manifest first, manifest last (the extension reloads when the manifest version changes)
    Get-ChildItem $src | Where-Object { $_.Name -ne 'manifest.json' } | ForEach-Object {
      Copy-Item $_.FullName -Destination $dest -Recurse -Force
    }
    Copy-Item (Join-Path $src 'manifest.json') -Destination $dest -Force
    Log "updated $old -> $new"
  }
} catch {
  Log ("failed: " + $_.Exception.Message)
}
