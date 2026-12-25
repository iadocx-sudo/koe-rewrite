set -ex
adb install -r site-block.apk
adb install -r fakeopera/build/outputs/apk/debug/fakeopera-debug.apk
adb push tools/siteblock_setup.sh /data/local/tmp/s.sh
adb shell sh /data/local/tmp/s.sh | tee out.txt
adb pull /data/local/tmp/siteblock shots
adb exec-out screencap -p > shots/main.png
grep -q RESULT=OK out.txt; grep -q ALLOWED=OK out.txt; grep -q SERVICE=OK out.txt
# 戻った先・共有からの追加・強制停止からの復帰
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT https://m.youtube.com/watch?v=1 -n jp.himmel.siteblock/.MainActivity
sleep 4; adb exec-out screencap -p > shots/share.png
# 登録画面：まとめて貼っても1件1行、外すのは30秒後に1件だけ
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; b=$(adb shell cat /sdcard/u.xml | tr '>' '\n' | grep "$1" | tail -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' '); set -- $b; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); }
sleep 4; tap 'class="android.widget.EditText"'; sleep 2
adb shell input text "https://x.com/home,https://www.instagram.com/reels/"; tap 'text="追加"'; sleep 4
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell am start -n jp.himmel.siteblock/.MainActivity; sleep 3
adb exec-out screencap -p > shots/list.png
adb shell uiautomator dump /sdcard/u.xml; adb shell cat /sdcard/u.xml | tr '>' '\n' > list.txt
for t in youtube.com x.com instagram.com; do grep -q "text=\"$t\"" list.txt; done
tap 'x.com を外す'; sleep 3; adb exec-out screencap -p > shots/remove.png; sleep 30
tap 'class="android.widget.Button".*button1\|button1.*class="android.widget.Button"'; sleep 2
adb shell uiautomator dump /sdcard/u.xml; adb shell cat /sdcard/u.xml | tr '>' '\n' > list.txt
if grep -q 'text="x.com"' list.txt; then echo NG; exit 1; fi
grep -q 'text="youtube.com"' list.txt; grep -q 'text="instagram.com"' list.txt
adb shell am force-stop com.opera.browser; adb logcat -c
adb shell am start -a android.intent.action.VIEW -d https://example.org/ -p com.opera.browser; sleep 3
adb shell am start -a android.intent.action.VIEW -d https://www.youtube.com/watch -p com.opera.browser; sleep 5
adb logcat -d -s SiteBlock:I FakeOpera:I | tee yt.txt
grep -q "BLOCK youtube.com" yt.txt; tail -1 yt.txt | grep -q "AT example.org"
adb shell am force-stop jp.himmel.siteblock; sleep 2
adb shell am start -n jp.himmel.siteblock/.MainActivity; sleep 6
adb exec-out screencap -p > shots/revived.png
adb logcat -c; adb shell am start -a android.intent.action.VIEW -d https://m.youtube.com/ -p com.opera.browser; sleep 5
adb logcat -d -s SiteBlock:I | grep "BLOCK youtube.com"
# 標準カメラに止められた後：合図（書き換え速度の変化）だけで、数秒で戻る。続けて2回
adb shell input keyevent KEYCODE_HOME; sleep 3; adb shell dumpsys jobscheduler | grep 'JOB #.*/20:'
for r in 1 2; do
for n in 1 2 10 11 12 13; do adb shell cmd jobscheduler cancel jp.himmel.siteblock $n || true; done
adb shell settings put secure enabled_accessibility_services com.example/.none; sleep 2; adb shell am kill jp.himmel.siteblock; sleep 1
if adb shell pidof jp.himmel.siteblock; then echo "NG not killed"; exit 1; fi
adb shell settings put system miui_refresh_rate 6$r; sleep 20
adb shell settings get secure enabled_accessibility_services | grep BlockService
done
adb shell settings delete system miui_refresh_rate
adb logcat -c; adb shell am start -a android.intent.action.VIEW -d https://m.youtube.com/ -p com.opera.browser; sleep 5
adb logcat -d -s SiteBlock:I | grep "BLOCK youtube.com"
# Operaを閉じて30秒：CPU時間が増えないこと
adb shell input keyevent KEYCODE_HOME; sleep 5
P=$(adb shell pidof jp.himmel.siteblock); A=$(adb shell "cut -d' ' -f14,15 /proc/$P/stat"); sleep 30
B=$(adb shell "cut -d' ' -f14,15 /proc/$P/stat"); echo "IDLE_CPU_TICKS before=$A after=$B"
