# 版1を入れ、配布中の最新版へ、画面操作なしで入れ替わるかを見る。撮影中は入れ替えないこと
set -x
K=jp.himmel.silentcamera
ver() { adb shell dumpsys package $K | grep -m1 -o 'versionCode=[0-9]*' | cut -d= -f2; }
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell appops set $K REQUEST_INSTALL_PACKAGES allow
adb shell pm grant $K android.permission.CAMERA
adb shell am start -W -n $K/.MainActivity; sleep 8
[ "$(ver)" = 1 ] || exit 1
adb shell cmd jobscheduler run -f $K 1; sleep 20
[ "$(ver)" = 1 ] || { echo "NG updated while in use"; exit 1; }
adb shell input keyevent KEYCODE_HOME; sleep 3
adb shell cmd jobscheduler run -f $K 1
for i in $(seq 1 20); do sleep 4; [ "$(ver)" != 1 ] && break; done
adb logcat -d -s SilentCam | tail
echo "UPDATE_END $(ver)"
[ "$(ver)" != 1 ] || exit 1
echo UPDATE_PASSED
