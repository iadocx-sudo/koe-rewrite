# 電源ボタン2回押しで無音カメラを開く設定。うまくいかなければ元に戻す
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$log = Join-Path $here 'camera_log.txt'
"start $(Get-Date -Format 'yyyy/MM/dd HH:mm:ss')" | Out-File $log -Encoding utf8
$adb = Join-Path (Split-Path -Parent $here) 'platform-tools\adb.exe'
$pk = 'jp.himmel.silentcamera'
function Adb {
  $o = & $adb @args 2>&1 | ForEach-Object { "$_" }
  "> $($args -join ' ')" | Out-File $log -Append -Encoding utf8
  $o | Out-File $log -Append -Encoding utf8
  return ($o -join "`n")
}
function Say($t, $c = 'White') { Write-Host $t -ForegroundColor $c }
function Top { return (Adb shell 'dumpsys activity activities | grep -m1 topResumedActivity') }
function Has { return ((Adb shell 'cmd package query-activities --brief -a android.media.action.STILL_IMAGE_CAMERA_SECURE') -match [regex]::Escape($pk)) }
function Twice { $null = Adb shell 'input keyevent KEYCODE_POWER; input keyevent KEYCODE_POWER'; Start-Sleep 5; return (Top) }

Say '[1/4] スマホを待っています。USBでつなぎ、画面のロックを解除してください。'
while ((Adb devices) -notmatch "(?m)\tdevice\s*$") { Start-Sleep 2 }

$told = $false
while (!(Has)) {
  if (!$told) {
    Say '[2/4] 無音カメラを最新版にします。スマホにダウンロード画面を出したので、開いて上書きインストールしてください。待っています...' 'Yellow'
    $null = Adb shell 'am start -a android.intent.action.VIEW -d https://github.com/iadocx-sudo/koe-rewrite/releases/download/silent-camera-latest/silent-camera.apk'
    $told = $true
  }
  Start-Sleep 3
}
Say '[2/4] 無音カメラ：最新版 OK' 'Green'

$told = $false
while ((Adb shell 'input keyevent KEYCODE_WAKEUP') -match 'INJECT_EVENTS|SecurityException') {
  if (!$told) { Say '[3/4] スマホの開発者オプションで「USBデバッグ（セキュリティ設定）」をオンにしてください。オンになるまで待ちます。' 'Yellow'; $told = $true }
  Start-Sleep 3
}
$null = Adb shell 'for r in bool/config_cameraDoubleTapPowerGestureEnabled integer/config_doubleTapPowerGestureMode; do echo $r; cmd overlay lookup android android:$r; done; settings get secure double_tap_power_button_gesture_enabled'

Say '[4/4] 設定とテスト中です。スマホに触らないでください...'
$o1 = (Adb shell 'settings get system double_click_power_key').Trim()
$o2 = (Adb shell 'settings get secure camera_double_tap_power_gesture_disabled').Trim()
if ($o1 -eq 'none' -or $o1 -eq 'null' -or !$o1) { $o1 = 'launch_camera' }
$null = Adb shell 'settings put system double_click_power_key none; settings put secure camera_double_tap_power_gesture_disabled 0'
$null = Adb shell 'input keyevent KEYCODE_HOME'; Start-Sleep 2; $null = Adb logcat -c
$t = Twice
if ($t -match 'Resolver|com\.peace|com\.snowcorp|com\.android\.camera') {
  Say '      スマホに「どのカメラで開くか」が出たら、「無音カメラ」→「常時」を選んでください（60秒待ちます）。' 'Yellow'
  if ($t -notmatch 'Resolver') { $null = Adb shell 'am start -a android.media.action.STILL_IMAGE_CAMERA' }
  $end = (Get-Date).AddSeconds(60)
  while ((Top) -notmatch [regex]::Escape($pk) -and (Get-Date) -lt $end) { Start-Sleep 2 }
  $null = Adb shell 'input keyevent KEYCODE_HOME'; Start-Sleep 2
  $t = Twice
}
$null = Adb shell 'logcat -d | grep -i -e GestureLauncher -e CameraLaunch -e START.*amera | tail -20'
if ($t -match [regex]::Escape($pk)) {
  # 画面が消えた状態からも試す
  $null = Adb shell 'input keyevent KEYCODE_HOME'; Start-Sleep 1
  $null = Adb shell 'input keyevent KEYCODE_SLEEP'; Start-Sleep 4
  $l = Twice
  "RESULT=OK LOCK=$($l -match [regex]::Escape($pk))" | Out-File $log -Append -Encoding utf8
  Say '成功しました。電源ボタン2回押しで無音カメラが開きます。' 'Green'
} else {
  $null = Adb shell "settings put system double_click_power_key $o1"
  if ($o2 -eq 'null') { $null = Adb shell 'settings delete secure camera_double_tap_power_gesture_disabled' } else { $null = Adb shell "settings put secure camera_double_tap_power_gesture_disabled $o2" }
  "RESULT=NG restored=$((Adb shell 'settings get system double_click_power_key').Trim())" | Out-File $log -Append -Encoding utf8
  Say 'この方法では開けませんでした。設定は元（標準カメラ）に戻しました。' 'Yellow'
}
Say 'Claudeに「終わった」と送ってください。'
