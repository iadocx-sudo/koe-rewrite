set -ex
C=jp.himmel.claudebtn; K=jp.himmel.koerewrite; S=jp.himmel.siteblock; PP=jp.ne.paypay.android.app; CL=com.anthropic.claude
en() { adb shell settings get secure enabled_accessibility_services; }
curl -sfLO https://github.com/iadocx-sudo/koe-rewrite/releases/download/site-block-latest/site-block.apk
adb install -r claude-button.apk; adb install -r koe-rewrite.apk; adb install -r site-block.apk
adb install -r fakes/build/outputs/apk/claude/debug/fakes-claude-debug.apk
adb install -r fakes/build/outputs/apk/paypay/debug/fakes-paypay-debug.apk
for p in $C $S; do adb shell pm grant $p android.permission.WRITE_SECURE_SETTINGS; adb shell dumpsys deviceidle whitelist +$p; done
adb shell appops set $C GET_USAGE_STATS allow
adb shell settings put secure enabled_accessibility_services $C/$C.NavService:$K/$K.ScreenTextService:$S/$S.BlockService
adb shell settings put secure accessibility_enabled 1
sleep 6; adb logcat -c; mkdir -p shots
echo "=== 1 icon route"
adb shell am start -n $C/.PayPayActivity; for i in 1 2 3 4 5; do sleep 4; adb logcat -d -s Fake:I | grep -q PAY && break; done   # 起動直後のエミュレータは遅い
adb logcat -d -s Fake:I | grep "PAY OK"; if adb logcat -d -s Fake:I | grep RESTRICTED; then echo NG; exit 1; fi
if en | grep himmel; then exit 1; fi
adb exec-out screencap -p > shots/1pay.png
sleep 25; if en | grep himmel; then echo NG; exit 1; fi
adb shell am start -n $S/.MainActivity; sleep 4; if en | grep himmel; then echo NG; exit 1; fi
adb shell am start -n $PP/jp.himmel.fakes.Fake; sleep 4
adb shell input keyevent KEYCODE_HOME; sleep 32
en | grep NavService | grep ScreenTextService | grep BlockService      # 離れたら3つとも復帰
echo "=== 2 normal icon"
adb logcat -c; adb shell am start -n $PP/jp.himmel.fakes.Fake; sleep 5
if en | grep himmel; then echo NG; exit 1; fi
adb exec-out screencap -p > shots/2normal.png   # 開き直さなくても、そのまま使える
adb logcat -d -s Fake:I | grep PAY; adb logcat -d -s Fake:I | tail -1 | grep "PAY OK"
adb shell input keyevent KEYCODE_HOME; sleep 32; en | grep NavService
echo "=== 2b siteblock auto on (USBのセキュリティ設定なしの経路)"
adb shell settings put secure enabled_accessibility_services $C/$C.NavService:$K/$K.ScreenTextService; sleep 3
adb shell am start -n $C/.MainActivity; sleep 4; en | grep BlockService | grep NavService | grep ScreenTextService
adb shell input keyevent KEYCODE_HOME; sleep 2
echo "=== 3 usage"
adb logcat -c; adb shell am start -n $CL/jp.himmel.fakes.Fake
adb shell 'for i in 0 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19; do screencap -p /data/local/tmp/f$i.png; done'
sleep 3; adb exec-out screencap -p > shots/3after.png
adb logcat -d -s Fake:I | tee u.txt; grep -q "PAGE usage" u.txt; tail -1 u.txt | grep "PAGE home"
for i in $(seq 0 19); do adb pull /data/local/tmp/f$i.png shots/f$i.png >/dev/null; convert shots/f$i.png -format "f$i %[pixel:p{600,1200}]\n" info: | tee -a px.txt; done
if grep -iE "red|yellow|\(255,0,0|\(255,255,0" px.txt; then echo NG; exit 1; fi
echo "=== 4 no repeat within 5min"
adb logcat -c; adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell am start -n $CL/jp.himmel.fakes.Fake; sleep 6
if adb logcat -d -s Fake:I | grep "PAGE usage"; then echo NG; exit 1; fi
adb shell am start -n $C/.MainActivity; sleep 3; adb exec-out screencap -p > shots/4main.png
echo "=== 4b チャットを開いている時：輪が無ければ離れない、輪があれば輪から開いて元のチャットに戻る"
# 前回から5分たったことにするため、端末の時計を進める
adb root; sleep 3; adb wait-for-device; adb shell settings put global auto_time 0
ahead() { adb shell "date @$(( $(adb shell date +%s | tr -d '\r') + 400 ))"; }
adb shell input keyevent KEYCODE_HOME; sleep 2; ahead; adb logcat -c
adb shell am start -n $CL/jp.himmel.fakes.Fake --es page chat; sleep 8
if adb logcat -d -s Fake:I | grep "PAGE usage"; then echo NG; exit 1; fi
adb logcat -d -s Fake:I | tail -1 | grep "PAGE chat"
adb shell input keyevent KEYCODE_HOME; sleep 2; adb logcat -c
adb shell am start -n $CL/jp.himmel.fakes.Fake --es page chat --ez ring true; sleep 9
adb logcat -d -s Fake:I | tee u2.txt; grep -q RING u2.txt; grep -q "PAGE usage" u2.txt; if grep -q "PAGE settings" u2.txt; then echo NG; exit 1; fi
tail -1 u2.txt | grep "PAGE chat"; adb exec-out screencap -p > shots/4chat.png
echo "=== 5 label"
adb shell am start -n $CL/jp.himmel.fakes.Fake; sleep 3; adb exec-out screencap -p > shots/5week.png
D=$(adb shell wm density | grep -o '[0-9]*' | tail -1); WH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${WH%x*}; H=${WH#*x}
X=$((W - 44*D/160)); for up in 47 71; do Y=$((H - up*D/160)); adb shell input swipe $X $Y $X $Y 900; sleep 1; done
adb exec-out screencap -p > shots/5time.png
for n in week time; do convert shots/5$n.png -gravity SouthEast -crop $((130*D/160))x$((130*D/160))+0+0 +repage -resize 360x shots/c$n.png; done
echo "=== 2a PayPay -> Claude: すぐ戻る"
adb shell am start -n $PP/jp.himmel.fakes.Fake; sleep 6; if en | grep himmel; then echo NG; exit 1; fi
adb shell am start -n $CL/jp.himmel.fakes.Fake; sleep 7; en | grep NavService | grep ScreenTextService | grep BlockService
adb exec-out screencap -p > shots/2claude.png; adb shell input keyevent KEYCODE_HOME; sleep 2
echo "=== 6 self update screens"
for p in $C $K; do adb shell appops set $p REQUEST_INSTALL_PACKAGES allow; adb shell dumpsys jobscheduler | grep "$p/.UpdateJob"; done
adb shell am start -n $K/.SettingsActivity; sleep 3; adb exec-out screencap -p > shots/6koe.png
adb shell uiautomator dump /sdcard/u.xml; adb shell cat /sdcard/u.xml | grep "自動更新：ON"
montage shots/1pay.png shots/2normal.png shots/2claude.png shots/f8.png shots/3after.png shots/4main.png shots/cweek.png shots/ctime.png shots/6koe.png -tile 9x1 -geometry 360x+6+0 test-shots.png
echo "=== 7 mic guard"
adb shell pm grant $CL android.permission.RECORD_AUDIO
mic() { adb shell input keyevent KEYCODE_HOME; sleep 5; adb logcat -c; adb shell am start -n $CL/jp.himmel.fakes.Fake --es rec $1; sleep $2; adb logcat -d -s Fake:I MicGuard:I | tee mic.txt; }
mic dict 11; grep -q "REC start 3" mic.txt; if grep request mic.txt; then echo NG; exit 1; fi      # イヤホンが無ければ何もしない
sleep 7; adb shell setprop log.tag.MicGuardTest DEBUG
for k in dict plain; do
mic $k 8; adb shell dumpsys audio > da.txt; grep -A6 "Mode owner:" da.txt | head -9; grep -A4 "Communication route clients" da.txt | head -6
grep -A12 "Mode owner:" da.txt | grep -m1 "Package:" | grep $C      # 通話モードの持ち主を引き取った
sleep 9; adb logcat -d -s Fake:I MicGuard:I | tee mic.txt
grep -q "ok=true" mic.txt; grep -q "OK src" mic.txt; grep -q "release rec end" mic.txt
sleep 3; adb shell dumpsys audio | grep -A1 "Actual mode" | grep MODE_NORMAL      # 終わったら通話モードを残さない
done
mic line 14; grep -q "REC start 3" mic.txt; grep -q "通話用の録音" mic.txt; if grep request mic.txt; then echo NG; exit 1; fi      # LINEの通話には手を出さない
mic muted 15; grep -q "REC start 3" mic.txt; grep -q "前から通話モード" mic.txt; if grep request mic.txt; then echo NG; exit 1; fi
mic dict 5; adb shell input keyevent KEYCODE_HOME; sleep 3
adb logcat -d -s MicGuard:I | tee mic.txt; grep -q "release" mic.txt      # 録音中にClaudeを離れたら手を引く
sleep 12; adb shell dumpsys audio | grep "Actual mode" | grep MODE_NORMAL
echo "=== 6 PC setup script"
curl -sfL --retry 5 https://raw.githubusercontent.com/iadocx-sudo/koe-rewrite/site-block/tools/siteblock_setup.sh -o s.sh
adb shell settings put secure enabled_accessibility_services $K/$K.ScreenTextService
adb push s.sh /data/local/tmp/s.sh; adb shell sh /data/local/tmp/s.sh | tee setup.txt
grep -q "PAYPAY_OFF=OK" setup.txt; grep -q "PAYPAY_BACK=OK (3)" setup.txt; grep -q "PAYPAY_ICON=OK" setup.txt
echo ALL_PASSED
