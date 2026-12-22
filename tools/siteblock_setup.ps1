# スマホへの導入・権限付与・動作テスト。何度実行しても問題ない（済んだ所は飛ばす）
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$log = Join-Path $here 'siteblock_log.txt'
"start $(Get-Date -Format 'yyyy/MM/dd HH:mm:ss')" | Out-File $log -Encoding utf8
$wait = if ($env:SB_WAIT) { [int]$env:SB_WAIT } else { 300 }

$adb = Join-Path (Split-Path -Parent $here) 'platform-tools\adb.exe'
if (!(Test-Path $adb)) { $adb = Join-Path $here 'platform-tools\adb.exe' }
if (!(Test-Path $adb)) {
  Write-Host '準備中（初回だけ）...'
  Invoke-WebRequest -Uri 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile pt.zip
  Expand-Archive -Force pt.zip .
}
function Adb {
  $o = & $adb @args 2>&1 | ForEach-Object { "$_" }
  $script:code = $LASTEXITCODE
  "> $($args -join ' ')" | Out-File $log -Append -Encoding utf8
  $o | Out-File $log -Append -Encoding utf8
  return ($o -join "`n")
}
function Ver($pkg) {
  $t = Adb shell "dumpsys package $pkg | grep -m1 versionCode="
  if ($t -match 'versionCode=(\d+)') { return [int]$Matches[1] } else { return 0 }
}

$null = Adb start-server
Write-Host '[1/3] スマホを待っています。USBでつなぎ、画面のロックを解除してください。'
Write-Host '      「USBデバッグを許可しますか」が出たら「許可」を押してください。'
while ($true) {
  $d = Adb devices
  if ($d -match "(?m)\tdevice\s*$") { break }
  Start-Sleep 2
}

$apps = @(
  @{ n='サイトブロック'; p='jp.himmel.siteblock'; min=36; f='site-block.apk'; u='https://github.com/iadocx-sudo/koe-rewrite/releases/download/site-block-latest/site-block.apk' },
  @{ n='Claudeボタン';  p='jp.himmel.claudebtn'; min=38; f='claude-button.apk'; u='https://github.com/iadocx-sudo/koe-rewrite/releases/download/claude-button-latest/claude-button.apk' }
)
foreach ($a in $apps) {
  if ((Ver $a.p) -ge $a.min) { Write-Host "[2/3] $($a.n)：導入済み（飛ばします）"; continue }
  foreach ($try in 1..3) {
    Write-Host ''
    Write-Host "[2/3] $($a.n) を入れます（$try/3回目）" -ForegroundColor Yellow
    Write-Host '      スマホの画面を見て、確認が出たら10秒以内に「インストール」を押してください。' -ForegroundColor Yellow
    $null = Adb shell 'input keyevent KEYCODE_WAKEUP'
    Start-Sleep 3
    $null = Adb install -r $a.f
    if ($code -eq 0) { break }
    Write-Host '      入りませんでした。'
  }
  if ((Ver $a.p) -lt $a.min) {
    Write-Host '      スマホ側でダウンロード画面を開きました。スマホで開いてインストールしてください。待っています...' -ForegroundColor Yellow
    $null = Adb shell "am start -a android.intent.action.VIEW -d $($a.u)"
    $end = (Get-Date).AddSeconds($wait)
    while ((Ver $a.p) -lt $a.min -and (Get-Date) -lt $end) { Start-Sleep 3 }
  }
  if ((Ver $a.p) -lt $a.min) {
    'install_failed' | Out-File $log -Append -Encoding utf8
    Write-Host "$($a.n) を入れられませんでした。ここまでの記録は残っています。Claudeに「失敗した」と送ってください。" -ForegroundColor Red
    exit 1
  }
  Write-Host "      $($a.n)：OK" -ForegroundColor Green
}

Write-Host ''
Write-Host '[3/3] 設定とテスト中です。1分ほどスマホに触らないでください。'
$null = Adb push siteblock_setup.sh /data/local/tmp/siteblock_setup.sh
$r = Adb shell 'sh /data/local/tmp/siteblock_setup.sh'
$null = Adb pull /data/local/tmp/siteblock result
$null = Adb shell 'rm -r /data/local/tmp/siteblock /data/local/tmp/siteblock_setup.sh'
'done' | Out-File $log -Append -Encoding utf8
if ($r -match 'RESULT=OK') { Write-Host '終わりました。ブロックの動作も確認できました。' -ForegroundColor Green }
else { Write-Host '設定は終わりましたが、テスト結果の確認が必要です。Claudeに「終わった」と送ってください。' -ForegroundColor Yellow }
