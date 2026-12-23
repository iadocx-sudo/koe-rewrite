# 版1を入れ、配布中の最新版へ、画面操作なしで入れ替わるかを見る
set -x
C=jp.himmel.claudebtn; K=jp.himmel.koerewrite
ver() { adb shell dumpsys package $1 | grep -m1 -o 'versionCode=[0-9]*' | cut -d= -f2; }
adb install -r claudebtn/build/outputs/apk/release/claudebtn-release.apk
adb install -r app/build/outputs/apk/release/app-release.apk
for p in $C $K; do adb shell appops set $p REQUEST_INSTALL_PACKAGES allow; done
adb shell settings put secure enabled_accessibility_services $C/$C.NavService:$K/$K.ScreenTextService
adb shell settings put secure accessibility_enabled 1; sleep 8
echo "START $(ver $C) $(ver $K)"
[ "$(ver $K)" = 1 ] || exit 1   # Claudeボタンは起動直後に自分で更新することがある
echo "--- screen on: koe must wait"
adb shell cmd jobscheduler run -f $K 2; sleep 20; [ "$(ver $K)" = 1 ] || { echo "NG updated while in use"; exit 1; }
adb shell input keyevent KEYCODE_SLEEP; sleep 3
for p in $C $K; do adb shell cmd jobscheduler run -f $p 2; done
for i in $(seq 1 20); do sleep 4; [ "$(ver $C)" != 1 ] && [ "$(ver $K)" != 1 ] && break; done
adb logcat -d -s ClaudeBtn KoeRewrite | tail
echo "END $(ver $C) $(ver $K)"
sleep 12; adb shell dumpsys accessibility | grep -A3 "Bound services"
[ "$(ver $C)" != 1 ] && [ "$(ver $K)" != 1 ] || { echo NG; exit 1; }
adb shell dumpsys accessibility | grep "Bound services" -A6 | grep -c "himmel\|Claude\|こえ"
echo UPDATE_PASSED
