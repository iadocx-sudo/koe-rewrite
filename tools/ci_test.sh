set -ex
PK=jp.himmel.silentcamera
mkdir -p shots
trap 'montage $(ls -tr shots/a_*.png) -tile 6x -geometry 330x+5+5 test-shots.png || true; montage $(ls -tr shots/p_*.jpg) -tile 6x -geometry 330x+5+5 test-shots2.png || true; adb logcat -d -s SilentCam FakeClaude AndroidRuntime | tail -80' EXIT
adb install -r silent-camera.apk
adb install -r fakeclaude/build/outputs/apk/debug/fakeclaude-debug.apk
adb shell settings put global hide_error_dialogs 1
adb shell settings put system sound_effects_enabled 1
adb shell settings put secure immersive_mode_confirmations confirmed
for p in CAMERA RECORD_AUDIO; do adb shell pm grant $PK android.permission.$p; done
# 起動直後の模擬スマホは重く、ホーム画面が「応答なし」になることがある。落ち着くのを待って閉じる
sleep 45
for i in 1 2 3; do
  adb shell uiautomator dump /sdcard/u.xml >/dev/null || true; adb pull /sdcard/u.xml u.xml >/dev/null || true
  grep -q "isn't responding" u.xml || break
  python3 -c "
import re;m=re.search(r'text=\"Wait\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',open('u.xml').read());a,b,c,d=map(int,m.groups());print((a+c)//2,(b+d)//2)" > xy.txt
  adb shell input tap $(cat xy.txt); sleep 20
done
adb logcat -c
shot() { adb exec-out screencap -p > shots/a_$1.png; }
# 画面から場所を取って、部品を本当にタップする
find_() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull /sdcard/u.xml u.xml >/dev/null
  python3 - "$1" > xy.txt <<'P'
import re,sys
x=open('u.xml',encoding='utf-8').read()
for k in ('text','content-desc'): # 同じ名前なら、文字のあるボタン（モードなど）を優先
  m=re.search(r' %s="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%(k,re.escape(sys.argv[1])),x)
  if m: break
if not m: print('not found',sys.argv[1],re.findall(r'(?:text|content-desc)="([^"]+)"',x),file=sys.stderr); sys.exit(1)
a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)
P
}
tap() { find_ "$1"; adb shell input tap $(cat xy.txt); }
count() { adb shell "ls /sdcard/DCIM/Camera 2>/dev/null | grep -c IMG_ || true" | tr -d '\r'; }
inapp() { adb shell "run-as $PK ls files/shots 2>/dev/null" | grep -c 'jpg' || true; }
log() { adb logcat -d -s SilentCam:I FakeClaude:I; }
want() { test "$(count)" = "$1" || { echo "NG count $(count) want $1"; return 1; }; }
openapp() { adb shell am start -W -n $PK/.MainActivity >/dev/null; sleep 4; }
players() { adb shell dumpsys audio | grep -ciE 'new player' || true; }

adb shell am start -W -n $PK/.MainActivity; sleep 12
shot main; log > caps.txt; grep -q BOUND caps.txt

echo "### 撮影・無音・最大画素数"
A0=$(players); tap 撮影; sleep 7; adb shell input keyevent KEYCODE_VOLUME_DOWN; sleep 7
A1=$(players); echo "PLAYERS before=$A0 after=$A1"; test "$A0" = "$A1"; want 2
W=$(grep BOUND caps.txt | tail -1 | sed -E 's/.*std=([0-9]+)x([0-9]+).*/\1x\2/'); log | grep SAVED
F=$(adb shell ls /sdcard/DCIM/Camera | grep IMG_ | head -1 | tr -d '\r'); adb pull /sdcard/DCIM/Camera/$F shots/p_photo.jpg
G=$(identify -format '%wx%h' shots/p_photo.jpg); echo "MAXSIZE $W $G"; test "$W" = "$G"
shot two

echo "### 保存する設定：直前の1枚だけClaudeへ。元は消え、もう1枚は残る"
tap Claude; sleep 5; shot claude1; log | grep "GOT 1 "; ! log | grep ERR; want 1
openapp; shot back; 
echo "### 残りの1枚を選んでコピー → 元は消える → やっぱり残すで戻る"
tap 写真を残すか; sleep 1; tap 写真を残すか; sleep 1
python3 - <<'P' > /dev/null
P
find_ 写真 ; python3 - > xy.txt <<'P'
import re
x=open('u.xml',encoding='utf-8').read()
m=[r for r in re.findall(r'<node[^>]*>',x) if 'content-desc="写真"' in r][0]
a,b,c,d=map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',m).groups()); print((a+c)//2,(b+d)//2)
P
adb shell input tap $(cat xy.txt); sleep 1
tap コピー; sleep 2; want 0; shot copied
tap やっぱり残す; sleep 3; want 1
adb shell am start -W -a paste -n com.anthropic.claude/.Fake; sleep 3; log | grep "PASTE 1 "; ! log | grep ERR
openapp

echo "### 残さない設定：3枚撮ってまとめてClaudeへ。写真には一度も残らない"
tap 写真を残すか; sleep 1
for i in 1 2 3; do tap 撮影; sleep 5; want 1; done
shot three; tap "Claude 3"; sleep 6; shot claude3; log | grep "GOT 3 "; ! log | grep ERR; want 1
openapp
echo "### 撮った直後に押しても、保存を待って全部届く／複数枚を受け取れない場合は1枚にまとめる"
adb shell pm disable-user com.anthropic.claude/.Multi || adb root && sleep 3 && adb wait-for-device && adb shell pm disable com.anthropic.claude/.Multi
openapp
for i in 1 2; do tap 撮影; sleep 5; done
tap "Claude 2"; sleep 8; shot joined; log | grep "まとめ" || true; test "$(log | grep -c 'GOT 1 ')" = 2; want 1
adb shell pm enable com.anthropic.claude/.Multi
openapp
tap 撮影; sleep 5; tap 撮影; sleep 5; tap "コピー 2"; sleep 2
adb shell am start -W -a paste -n com.anthropic.claude/.Fake; sleep 3; log | grep "PASTE 2 "; ! log | grep ERR
openapp; tap その他; sleep 1; tap "渡した写真・残さない写真（3日分）"; sleep 3; shot history; adb shell input keyevent KEYCODE_BACK; sleep 1
tap 写真を残すか; sleep 1

echo "### 縦横比・フィルター・明るさ・タイマー"
tap 縦横比; sleep 4; shot r916
C0=$(count); tap 縦横比; sleep 5; shot full; tap 撮影; sleep 8; shot full2; test $(count) = $((C0+1))
F=$(adb shell ls /sdcard/DCIM/Camera | grep IMG_ | tail -1 | tr -d '\r'); adb pull /sdcard/DCIM/Camera/$F shots/p_full.jpg
python3 -c "
import subprocess;w,h=sorted(map(int,subprocess.check_output(['identify','-format','%w %h','shots/p_full.jpg']).split()))
S=sorted(map(int,'$(adb shell wm size | tail -1 | sed 's/.*: //' | tr x ' ' | tr -d '\r')'.split()));print('FULLSIZE',w,h,S);assert abs(w/h-S[0]/S[1])<0.01"
adb shell rm /sdcard/DCIM/Camera/$F
tap ポートレート; sleep 5; tap ドキュメント; sleep 5; shot full_doc; tap 写真; sleep 5; tap 縦横比; sleep 4; tap フィルター; sleep 1; tap モノクロ; sleep 2; shot mono
tap フィルター; sleep 1; tap タイマー; sleep 1; tap 撮影; sleep 2; shot timer; sleep 8; want 2
F=$(adb shell ls /sdcard/DCIM/Camera | grep IMG_ | tail -1 | tr -d '\r'); adb pull /sdcard/DCIM/Camera/$F shots/p_mono.jpg
identify shots/p_mono.jpg; python3 -c "
import subprocess;w,h=subprocess.check_output(['identify','-format','%w %h','shots/p_mono.jpg']).split();assert w==h"
for i in 1 2 3; do tap タイマー; sleep 1; done; tap 縦横比; sleep 4
tap フィルター; sleep 1; tap なし; sleep 1; tap フィルター; sleep 1; tap 明るさ; sleep 1; shot ev; tap 明るさ; sleep 1

echo "### 連写"
C0=$(count); find_ 撮影; set -- $(cat xy.txt); adb shell input swipe $1 $2 $1 $2 4000; sleep 12; C1=$(count); echo "BURST $C0 -> $C1"; test $C1 -gt $((C0+1))

echo "### プロ・ドキュメント・ポートレート・ビデオ"
tap プロ; sleep 5; shot pro
find_ 調整; set -- $(cat xy.txt); adb shell input tap $1 $2; sleep 3; shot pro_iso; C0=$(count); tap 撮影; sleep 8; test $(count) = $((C0+1))
tap ドキュメント; sleep 6; shot after_pro; tap 撮影; sleep 8; shot doc; tap カラーで使う; sleep 6; test $(count) = $((C0+2)); log | grep CORNERS
F=$(adb shell ls /sdcard/DCIM/Camera | grep IMG_ | tail -1 | tr -d '\r'); adb pull /sdcard/DCIM/Camera/$F shots/p_doc.jpg
tap ポートレート; sleep 5; shot portrait; tap 撮影; sleep 14; test $(count) = $((C0+3))
tap ビデオ; sleep 6; A0=$(players); tap 録画開始; sleep 5; shot video; tap 録画停止; sleep 5; A1=$(players); echo "VPLAYERS $A0 $A1"; test "$A0" = "$A1"
log | grep "VIDEO err=0"; adb shell ls -la /sdcard/DCIM/Camera | grep VID_; shot video_done
tap 写真 || true; tap 前後切替; sleep 5; shot front
! log | grep -E "edit|gallery=null"

echo "### タイル"
adb shell input keyevent KEYCODE_HOME; adb shell cmd statusbar add-tile $PK/.CamTile; sleep 3
adb shell cmd statusbar click-tile $PK/.CamTile; sleep 6
adb shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | grep $PK
adb logcat -d -b crash | tee crash.txt; ! grep -q $PK crash.txt
echo "### 標準のカメラとして開ける"
for a in STILL_IMAGE_CAMERA STILL_IMAGE_CAMERA_SECURE; do
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell am start -W -a android.media.action.$a -p $PK; sleep 3
  adb shell dumpsys activity activities | grep -E 'topResumedActivity' | grep $PK
done
adb shell input keyevent KEYCODE_HOME
echo "### 電源ボタン2回押し（合図を模擬）"
AS=$PK/$PK.PowerButton
adb shell pm grant $PK android.permission.WRITE_SECURE_SETTINGS
adb shell settings put secure enabled_accessibility_services $AS; adb shell settings put secure accessibility_enabled 1; sleep 4
top() { adb shell dumpsys activity activities | grep -m1 topResumedActivity; }
two() { adb shell "cmd activity broadcast -a android.intent.action.KEYCODE_POWER_UP >/dev/null & sleep 0.2; cmd activity broadcast -a android.intent.action.KEYCODE_POWER_UP >/dev/null; wait"; sleep 5; }
adb shell settings put system double_click_power_key launch_camera
adb shell input keyevent KEYCODE_HOME; sleep 2; two; top | grep -q $PK && { echo "NG opened while stock is chosen"; exit 1; }
adb shell settings put system double_click_power_key google_pay
two; top | grep $PK
echo "-- 1回だけでは開かない"
adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell am broadcast -a android.intent.action.KEYCODE_POWER_UP; sleep 4; top | grep -q $PK && { echo "NG single"; exit 1; }
echo "-- 画面オフから：点灯して開く"
adb shell input keyevent KEYCODE_SLEEP; sleep 6; two; top | grep $PK; adb shell dumpsys power | grep -m1 mWakefulness= | grep Awake
echo "-- 少しゆっくりの2回押し（1回目で画面が消える）でも開く"
adb shell input keyevent KEYCODE_HOME; sleep 3
adb shell "cmd input keyevent KEYCODE_SLEEP; cmd activity broadcast -a android.intent.action.KEYCODE_POWER_UP >/dev/null; sleep 0.3; cmd activity broadcast -a android.intent.action.KEYCODE_POWER_UP >/dev/null"; sleep 6
log | grep POWER | tail -3; top | grep $PK; adb shell dumpsys power | grep -m1 mWakefulness= | grep Awake
echo "-- 上書き更新・停止の後の自動復帰"
adb shell input keyevent KEYCODE_HOME
adb install -r silent-camera.apk; sleep 12; two; top | grep $PK
adb shell am force-stop $PK; sleep 2; openapp; sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2; two; top | grep $PK
echo "-- カメラを閉じた直後に止められても、見回りが戻す（スワイプで閉じた場合）"
openapp; sleep 3; adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell settings put secure enabled_accessibility_services com.example/.none; sleep 1; adb shell am kill $PK; sleep 1; adb shell pidof $PK || echo "KILLED"
sleep 20; log | grep POWER | tail -3; adb shell settings get secure enabled_accessibility_services | grep PowerButton
two; top | grep $PK
echo "-- 標準カメラが開いた合図で、数秒で戻る（ほかの見回りが無くても）"
adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell dumpsys jobscheduler | grep 'JOB #.*/20:'
for n in 2 10 11 12 13 14; do adb shell cmd jobscheduler cancel $PK $n || true; done
for r in 1 2; do
adb shell settings put secure enabled_accessibility_services com.example/.none; sleep 1; adb shell am kill $PK; sleep 1; adb shell pidof $PK && { echo "NG not killed"; exit 1; }
adb shell settings put system miui_refresh_rate 6$r; sleep 16; adb shell settings get secure enabled_accessibility_services | grep PowerButton
done
two; top | grep $PK; adb shell settings delete system miui_refresh_rate
echo "-- 最近のアプリの一覧に残らない"
adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell dumpsys activity recents | grep -A25 'Visible recent tasks' | grep $PK && { echo "NG recents"; exit 1; }
adb shell input keyevent KEYCODE_HOME; adb shell settings delete secure enabled_accessibility_services
echo "### スクショの直後のボタン・PCへ送る"
python3 tools/fake_gist.py serve 8099 > gist.txt 2>&1 &
T=ghp_testtoken1234; rm -rf got; fg() { rm -rf got; python3 tools/fake_gist.py check $T got; }
adb shell pm grant $PK android.permission.READ_MEDIA_IMAGES; adb shell appops set $PK MANAGE_MEDIA allow
adb shell settings put secure enabled_accessibility_services $AS; adb shell settings put secure accessibility_enabled 1; sleep 5
adb shell input keyevent KEYCODE_HOME; sleep 2
ss() { adb shell "find /sdcard/Pictures/Screenshots /sdcard/DCIM/Screenshots -name '*.png' 2>/dev/null | wc -l" | tr -d '\r'; }
snap() { adb logcat -c; adb shell input keyevent 120; for i in $(seq 12); do sleep 1; log | grep -q "BAR copy" && break; done; log | grep "BAR copy" | tail -1 | tee bar.txt; }
bartap() { adb shell input tap $(sed -E "s/.*$1=([0-9]+ [0-9]+).*/\1/" bar.txt); }
echo "-- まだつながっていない時は預かる（元は消え、控えと送る列に残る）"
snap; shot bar; bartap pc; sleep 4; log | grep "TAKE pc=true n=1"; log | grep "ERASED true"; test "$(ss)" = 0; shot bar_after
echo "-- USBでつなぐと、預かった分が届く"
adb shell am broadcast -n $PK/.PairReceiver --es t $T --es b http://10.0.2.2:8099 | tee pair.txt; grep "result=1" pair.txt
adb shell cmd jobscheduler run -f $PK 30; sleep 6; log | grep "LINK sent"; fg; test "$(ls got | wc -l)" = 1; identify got/*
echo "-- コピー：元は消え、貼り付けられる"
snap; bartap copy; sleep 4; log | grep "TAKE pc=false n=1"; log | grep "ERASED true"; test "$(ss)" = 0
adb shell am start -W -a paste -n com.anthropic.claude/.Fake; sleep 3; log | grep "PASTE 1 "; ! log | grep ERR
adb shell input keyevent KEYCODE_HOME; sleep 2
echo "-- PCへ：1タップで届く"
snap; bartap pc; sleep 6; log | grep "LINK sent"; test "$(ss)" = 0; fg; test "$(ls got | wc -l)" = 2
echo "-- ほかの場所に触ると消える。何も押さなければスクショは残る"
snap; adb shell input tap 500 700; sleep 1; adb shell dumpsys window | grep -q "ShotBar" && { echo "NG bar stays"; exit 1; }; test "$(ss)" = 1
snap; sleep 9; adb shell dumpsys window | grep -q "ShotBar" && { echo "NG bar stays 2"; exit 1; }; test "$(ss)" = 2
echo "-- 共有の一覧から送る・コピーする（元の画像はこちらでは消さない）"
U=$(adb shell content query --uri content://media/external/images/media --projection _id --where "relative_path\ LIKE\ \'%Screenshots%\'" | tail -1 | sed -E 's/.*_id=([0-9]+).*/\1/' | tr -d '\r')
adb shell cmd package query-activities -a android.intent.action.SEND -t image/png --brief | tee acts.txt; grep PcShare acts.txt; test "$(grep -c $PK acts.txt)" = 1
adb logcat -c
adb shell am start -a android.intent.action.SEND -t image/png --eu android.intent.extra.STREAM content://media/external/images/media/$U -n $PK/.PcShare; sleep 6; log | grep "LINK sent"; test "$(ss)" = 2; fg; test "$(ls got | wc -l)" = 3
echo "-- 圏外（中継が落ちている）でも消えず、後から届く"
touch /tmp/gist_down; adb logcat -c
adb shell am start -a android.intent.action.SEND -t image/png --eu android.intent.extra.STREAM content://media/external/images/media/$U -n $PK/.PcShare; sleep 5; log | grep "LINK fail"
rm /tmp/gist_down; adb shell cmd jobscheduler run -f $PK 30; sleep 6; log | grep "LINK sent"; fg; test "$(ls got | wc -l)" = 4
echo "-- 無音カメラの「PCへ」"
openapp; tap 撮影; sleep 6; adb logcat -c; shot pcbtn; tap PCへ; sleep 8; log | grep "LINK sent"; fg; test "$(ls got | wc -l)" = 5; identify got/*.jpg
echo "-- ほかのアプリからは、つなぎ先を変えられない"
adb shell dumpsys package $PK | grep -A3 PairReceiver | head; grep -q 'PairReceiver" android:exported="true" android:permission="android.permission.DUMP"' app/src/main/AndroidManifest.xml
echo "-- 共有の一覧の先頭に出す設定"
adb shell settings get secure nearby_sharing_component | tee front.txt; grep -q PcShare front.txt
adb shell am start -a android.intent.action.SEND -t image/png --eu android.intent.extra.STREAM content://media/external/images/media/$U >/dev/null; sleep 5; shot sheet; adb shell input keyevent KEYCODE_BACK
echo "-- 仮保存の段階でボタンが出る（HyperOSと同じ順番のスクショ）"
adb shell appops set $PK MANAGE_EXTERNAL_STORAGE allow; sleep 2; adb shell am force-stop $PK; openapp; adb shell input keyevent KEYCODE_HOME; sleep 4
sj() { adb shell "find /sdcard/DCIM/Screenshots -name '*slow*' 2>/dev/null | wc -l" | tr -d '\r'; }
slow() { adb logcat -c; adb shell am start -a slowshot -n com.anthropic.claude/.Fake >/dev/null; for i in $(seq 20); do sleep 0.3; log | grep -q "BAR copy" && break; done; log | grep "BAR copy" | tail -1 | tee bar.txt; }
slow; shot bar_early; log | grep "SHOT early"; ! log | grep "SLOW published"; bartap pc; sleep 2; log | grep "TAKE pc=true n=1"; sleep 12; log | grep "ERASED later file=false"; test "$(sj)" = 0
log | grep -n "SLOW published\|ERASED later"; fg; test "$(ls got | wc -l)" = 6
slow; bartap copy; sleep 1; log | grep "TAKE pc=false"; adb shell am start -W -a paste -n com.anthropic.claude/.Fake; sleep 2; log | grep "PASTE 1 1220x2712"; adb shell input keyevent KEYCODE_HOME; sleep 11; test "$(sj)" = 0
echo "-- 出たボタンに触らなければ残り、正式保存の時に二重に出ない"
slow; sleep 12; test "$(log | grep -c 'BAR copy')" = 1; test "$(sj)" = 1
echo "-- ふつうのスクショも消える"
N0=$(ss); snap; bartap pc; sleep 12; log | grep "ERASED later file=false"; test "$(ss)" = "$N0"
adb logcat -d -b crash | tee crash.txt; ! grep -q $PK crash.txt
adb shell input keyevent KEYCODE_HOME; adb shell settings delete secure enabled_accessibility_services
echo "### 加工（人物のぼかし・書類の補正）"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w $PK.test/androidx.test.runner.AndroidJUnitRunner | tee inst.txt
for f in portrait doc; do adb pull /sdcard/Android/data/$PK/files/$f.jpg shots/p_$f.jpg || true; done
adb logcat -d -s ImgTest:I | tail -5
grep -q "^OK (" inst.txt
echo ALL_PASSED
