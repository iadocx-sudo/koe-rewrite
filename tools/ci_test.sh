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
# Operaを閉じて30秒：CPU時間が増えないこと
adb shell input keyevent KEYCODE_HOME; sleep 5
P=$(adb shell pidof jp.himmel.siteblock); A=$(adb shell "cut -d' ' -f14,15 /proc/$P/stat"); sleep 30
B=$(adb shell "cut -d' ' -f14,15 /proc/$P/stat"); echo "IDLE_CPU_TICKS before=$A after=$B"
