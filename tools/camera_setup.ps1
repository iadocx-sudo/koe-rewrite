# 電源ボタン2回押しで無音カメラを開く設定。最後に本物のボタンで確認し、だめなら標準カメラに戻す
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$log = Join-Path $here 'camera_log.txt'
"start $(Get-Date -Format 'yyyy/MM/dd HH:mm:ss')" | Out-File $log -Encoding utf8
$adb = Join-Path (Split-Path -Parent $here) 'platform-tools\adb.exe'
$pk = 'jp.himmel.silentcamera'; $svc = "$pk/$pk.PowerButton"
$min = 8
$wait = if ($env:SB_WAIT) { [int]$env:SB_WAIT } else { 90 }
function Adb {
  $o = & $adb @args 2>&1 | ForEach-Object { "$_" }
  "> $($args -join ' ')" | Out-File $log -Append -Encoding utf8
  $o | Out-File $log -Append -Encoding utf8
  return ($o -join "`n")
}
function Say($t, $c = 'White') { Write-Host $t -ForegroundColor $c }
function Ver { if ((Adb shell "dumpsys package $pk | grep -m1 versionCode=") -match 'versionCode=(\d+)') { return [int]$Matches[1] } else { return 0 } }
function List { return @((Adb shell 'settings get secure enabled_accessibility_services').Trim() -split ':' | Where-Object { $_ -and $_ -ne 'null' -and $_ -notlike "$pk/*" }) }
function Hits { return @((Adb shell 'logcat -d -s SilentCam:I') -split "`n" | Where-Object { $_ -match 'POWER x2' }).Count }
function WaitPress($n) {
  $end = (Get-Date).AddSeconds($wait)
  while ((Get-Date) -lt $end) {
    if ((Hits) -gt $n) { Start-Sleep 2; return ((Adb shell 'dumpsys activity activities | grep -m1 topResumedActivity') -match [regex]::Escape($pk)) }
    Start-Sleep 1
  }
  return $false
}
function Undo($why) {
  $null = Adb shell 'settings put system double_click_power_key launch_camera'
  $l = (List) -join ':'
  if ($l) { $null = Adb shell "settings put secure enabled_accessibility_services $l" } else { $null = Adb shell 'settings delete secure enabled_accessibility_services' }
  "RESULT=NG $why restored=$((Adb shell 'settings get system double_click_power_key').Trim())" | Out-File $log -Append -Encoding utf8
  Say 'うまくいきませんでした。2回押しは標準カメラに戻しました。' 'Yellow'
  Say 'Claudeに「終わった」と送ってください。'
}

Say '[1/4] スマホを待っています。USBでつなぎ、画面のロックを解除してください。'
while ((Adb devices) -notmatch "(?m)\tdevice\s*$") { Start-Sleep 2 }
$told = $false
while ((Adb shell 'input keyevent KEYCODE_WAKEUP') -match 'INJECT_EVENTS|SecurityException') {
  if (!$told) { Say '      スマホの開発者オプションで「USBデバッグ（セキュリティ設定）」をオンにしてください。オンになるまで待ちます。' 'Yellow'; $told = $true }
  Start-Sleep 3
}
# 前回の設定（本物のボタンでは効かなかったもの）を片付ける
$null = Adb shell 'settings delete secure camera_double_tap_power_gesture_disabled'
$null = Adb shell 'settings put system double_click_power_key launch_camera'

if ((Ver) -lt $min) {
  Say '[2/4] 無音カメラを新しい版にします。スマホに確認が出たら「インストール」を押してください。' 'Yellow'
  $null = Adb install -r silent-camera.apk
}
if ((Ver) -lt $min) { Undo 'install'; exit 1 }
Say '[2/4] 無音カメラ：最新版 OK' 'Green'

Say '[3/4] 設定しています...'
$null = Adb shell "pm grant $pk android.permission.WRITE_SECURE_SETTINGS"
# 自動起動の許可と、電池の制限なし（標準カメラを開いた時などに止められても、自動で戻れるように）
$null = Adb shell "appops set $pk 10008 allow; dumpsys deviceidle whitelist +$pk"
# HyperOSの「ロック画面に表示」「裏から画面を開く」
$null = Adb shell "appops set $pk 10020 allow; appops set $pk 10021 allow; appops get $pk 10020; appops get $pk 10021"
$null = Adb shell 'settings put system double_click_power_key google_pay'
$l = (@(List) + $svc) -join ':'
$null = Adb shell "settings put secure enabled_accessibility_services $l; settings put secure accessibility_enabled 1"
Start-Sleep 4
$null = Adb shell 'dumpsys accessibility | grep -A4 -i bound'

$null = Adb shell 'input keyevent KEYCODE_HOME'
Say ''
Say '[4/4] スマホの電源ボタンを、いつも通り2回押してください。待っています...' 'Yellow'
$a = WaitPress (Hits)
"PRESS_ON=$a" | Out-File $log -Append -Encoding utf8
if (!$a) {
  $null = Adb shell 'logcat -d -v time | grep -e KEYCODE_POWER_UP -e PowerButton -e SilentCam -e keyCode:26 | tail -40'
  Undo 'press'; exit 1
}
Say '      開きました。次は画面を消します。消えたら、もう一度2回押してください。待っています...' 'Yellow'
$n = Hits
$null = Adb shell 'input keyevent KEYCODE_HOME'; Start-Sleep 1
$null = Adb shell 'input keyevent KEYCODE_SLEEP'
$b = WaitPress $n
"PRESS_OFF=$b" | Out-File $log -Append -Encoding utf8
"RESULT=OK on=$a off=$b" | Out-File $log -Append -Encoding utf8
if ($b) { Say '成功しました。どちらの状態からも開きます。' 'Green' } else { Say '画面がついている時は開きます。画面オフからは確認できませんでした。' 'Yellow' }
Say 'Claudeに「終わった」と送ってください。'
