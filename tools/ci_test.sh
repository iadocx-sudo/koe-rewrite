set -ex
PK=jp.himmel.silentcamera
mkdir -p shots
adb install -r silent-camera.apk
adb shell settings put system sound_effects_enabled 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell pm grant $PK android.permission.CAMERA
adb logcat -c
adb shell am start -W -n $PK/.MainActivity
sleep 12
adb exec-out screencap -p > shots/main.png
adb logcat -d -s SilentCam:I | tee caps.txt
grep -q BOUND caps.txt

# 画面から場所を取って、部品を本当にタップする
tap() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull /sdcard/u.xml u.xml >/dev/null
  python3 - "$1" > xy.txt <<'P'
import re,sys
x=open('u.xml',encoding='utf-8').read()
m=re.search(r'(?:text|content-desc)="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(sys.argv[1]),x)
a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)
P
  adb shell input tap $(cat xy.txt)
}
count() { adb shell "ls /sdcard/DCIM/Camera 2>/dev/null | grep -c IMG_ || true" | tr -d '\r'; }
players() { adb shell dumpsys audio | grep -ciE 'new player|player piid.*event:started|playSoundEffect' || true; }

A0=$(players); adb shell dumpsys audio > audio_before.txt
tap 撮影; sleep 7
adb shell input keyevent KEYCODE_VOLUME_DOWN; sleep 7
A1=$(players); adb shell dumpsys audio > audio_after.txt
echo "PLAYERS before=$A0 after=$A1"
test "$A0" = "$A1"
# 検査そのものの確認：音の出る通知を出すと、数が増えること
adb shell cmd notification post tg "音の確認"; sleep 4
adb shell dumpsys audio | grep -iE 'new player' | tail -8
echo "PLAYERS control=$(players)"
adb shell cmd statusbar collapse
test "$(count)" = 2
F=$(adb shell ls /sdcard/DCIM/Camera | grep IMG_ | head -1 | tr -d '\r')
adb pull /sdcard/DCIM/Camera/$F shots/photo.jpg
WANT=$(grep BOUND caps.txt | tail -1 | sed -E 's/.*std=([0-9]+)x([0-9]+).*/\1 \2/')
GOT=$(identify -format '%w %h' shots/photo.jpg)
echo "MAXSIZE want=$WANT got=$GOT"
python3 -c "
import sys; a=sorted(map(int,'$WANT'.split())); b=sorted(map(int,'$GOT'.split())); sys.exit(a!=b)"
adb exec-out screencap -p > shots/after.png

# 前面カメラ
tap 前後切替; sleep 5; tap 撮影; sleep 7
test "$(count)" = 3
adb exec-out screencap -p > shots/front.png

# コントロールセンターのタイル
adb shell input keyevent KEYCODE_HOME
adb shell cmd statusbar add-tile $PK/.CamTile; sleep 3
adb shell cmd statusbar expand-settings; sleep 4
adb exec-out screencap -p > shots/tile.png
adb shell cmd statusbar click-tile $PK/.CamTile; sleep 6
adb shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | grep $PK
adb exec-out screencap -p > shots/from_tile.png

# 初回起動（許可なし）から、許可→タイル追加の確認画面まで
adb shell pm clear $PK
adb shell am start -W -n $PK/.MainActivity; sleep 5
adb exec-out screencap -p > shots/perm.png
adb logcat -d -b crash | tee crash.txt; ! grep -q $PK crash.txt
montage shots/{main,after,front,tile,from_tile,perm}.png -tile 6x1 -geometry 400x+6+0 test-shots.png
