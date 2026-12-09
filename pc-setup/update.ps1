# SY announcer - PC extension updater (runs every 3 minutes via Task Scheduler)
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

$tagFile = 'C:\sy-announcer-updater\last-tag.txt'
try {
  [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

  # keep this updater itself current, and check every 3 minutes (older installs checked hourly)
  try {
    $selfUrl = 'https://raw.githubusercontent.com/dirhadl1212/sy-announcer-Public/main/pc-setup/update.ps1'
    $selfNew = Join-Path $env:TEMP 'sy-update-new.ps1'
    Invoke-WebRequest -Uri $selfUrl -OutFile $selfNew -UseBasicParsing
    if ((Get-FileHash $selfNew).Hash -ne (Get-FileHash $PSCommandPath).Hash) { Copy-Item $selfNew $PSCommandPath -Force }
    # run through wscript so no console window flashes on screen every 3 minutes
    $vbs = 'C:\sy-announcer-updater\run-hidden.vbs'
    $vbsText = 'CreateObject("WScript.Shell").Run "powershell -NoProfile -ExecutionPolicy Bypass -File C:\sy-announcer-updater\update.ps1", 0, False'
    if (-not (Test-Path $vbs) -or (Get-Content $vbs -Raw).Trim() -ne $vbsText) { Set-Content -Path $vbs -Value $vbsText -Encoding ASCII }
    $task = schtasks /Query /TN "SY-Announcer-Update" /XML 2>$null | Out-String
    if ($task -and ($task -notmatch 'PT3M' -or $task -notmatch 'wscript')) {
      schtasks /Create /TN "SY-Announcer-Update" /TR "wscript.exe //B //Nologo C:\sy-announcer-updater\run-hidden.vbs" /SC MINUTE /MO 3 /F | Out-Null
    }
  } catch {}

  # cheap check: only download when a new release exists
  $latest = (Invoke-WebRequest -Uri 'https://api.github.com/repos/dirhadl1212/sy-announcer-Public/releases/latest' -UseBasicParsing -Headers @{ 'User-Agent' = 'sy-announcer' }).Content | ConvertFrom-Json
  $tag = $latest.tag_name
  $lastTag = if (Test-Path $tagFile) { (Get-Content $tagFile -Raw).Trim() } else { '' }
  if ($tag -and $tag -eq $lastTag -and (Test-Path (Join-Path $dest 'manifest.json'))) { exit 0 }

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
  if ($tag) { Set-Content -Path $tagFile -Value $tag }
} catch {
  Log ("failed: " + $_.Exception.Message)
}
