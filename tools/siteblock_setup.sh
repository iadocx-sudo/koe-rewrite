# スマホ側で実行（adb shell sh）。権限付与→Opera確認→ブロック動作テスト
P=jp.himmel.siteblock
S=$P/$P.BlockService
D=/data/local/tmp/siteblock
mkdir -p $D
# ロック中なら解除を待つ（最大60秒）
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
  dumpsys window | grep -qE "mDreamingLockscreen=true|isKeyguardShowing=true" || break; sleep 3
done
en() { settings get secure enabled_accessibility_services; }
echo "device=$(getprop ro.product.model) android=$(getprop ro.build.version.release)"
dumpsys package $P | grep -m1 versionName
pm grant $P android.permission.WRITE_SECURE_SETTINGS; echo "grant=$?"
appops set $P REQUEST_INSTALL_PACKAGES allow; echo "selfupdate=$?"
appops set $P ACCESS_RESTRICTED_SETTINGS allow; echo "restricted_ok=$?"
appops set $P 10021 allow >/dev/null 2>&1; echo "miui_popup=$?"
dumpsys deviceidle whitelist +$P >/dev/null 2>&1; echo "battery_exempt=$?"
cur=$(settings get secure enabled_accessibility_services)
[ "$cur" = null ] && cur=
rest=$(echo "$cur" | tr ':' '\n' | grep -v "^$P/" | grep . | tr '\n' ':')
settings put secure enabled_accessibility_services "$rest$S"
settings put secure accessibility_enabled 1
sleep 3
echo "enabled=$(settings get secure enabled_accessibility_services)"
# Claudeボタン：PayPay利用中の自動OFF/ONに必要な許可
C=jp.himmel.claudebtn
if pm path $C >/dev/null 2>&1; then
  echo "--- claudebtn"
  dumpsys package $C | grep -m1 versionName
  pm grant $C android.permission.WRITE_SECURE_SETTINGS; echo "grant=$?"
  appops set $C GET_USAGE_STATS allow; echo "usage=$?"
  appops set $C REQUEST_INSTALL_PACKAGES allow; echo "selfupdate=$?"
  appops set $C ACCESS_RESTRICTED_SETTINGS allow; echo "restricted_ok=$?"
  appops set $C 10021 allow >/dev/null 2>&1; echo "miui_popup=$?"
  dumpsys deviceidle whitelist +$C >/dev/null 2>&1; echo "battery_exempt=$?"
fi
# こえリライト：入っていれば補助をONにそろえる
K=jp.himmel.koerewrite
pm path $K >/dev/null 2>&1 && appops set $K ACCESS_RESTRICTED_SETTINGS allow
for s in $C/$C.NavService $K/$K.ScreenTextService; do
  p=${s%%/*}
  if pm path $p >/dev/null 2>&1; then
    case "$(en)" in *$p/*) ;; *) settings put secure enabled_accessibility_services "$(en):$s" ;; esac
  fi
done
sleep 2
echo "enabled_all=$(en)"
# PayPay：開いている間は3つともOFF、離れたら戻ること（画面の撮影や支払い操作はしない）
PP=jp.ne.paypay.android.app
if pm path $C >/dev/null 2>&1 && pm path $PP >/dev/null 2>&1; then
  echo "--- paypay"
  before=$(en | tr ':' '\n' | grep -c "^jp.himmel")
  am start -n $C/.PayPayActivity >/dev/null
  sleep 9
  echo "focus=$(dumpsys window | grep -m1 mCurrentFocus)"
  en | grep -q "jp.himmel" && echo "PAYPAY_OFF=NG" || echo "PAYPAY_OFF=OK"
  am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
  sleep 32
  after=$(en | tr ':' '\n' | grep -c "^jp.himmel")
  [ "$before" = "$after" ] && echo "PAYPAY_BACK=OK ($after)" || echo "PAYPAY_BACK=NG ($before->$after)"
fi
svc=$(en); echo "after_paypay=$svc"
echo "--- opera"
pm list packages | grep -i opera
O=
for x in com.opera.browser com.opera.gx com.opera.mini.native com.opera.browser.beta com.opera.mini.native.beta; do
  pm path $x >/dev/null 2>&1 && O=$x && break
done
echo "use=$O $(dumpsys package $O | grep -m1 versionName)"
[ -z "$O" ] && { echo "RESULT=NO_OPERA"; exit 0; }
input keyevent KEYCODE_WAKEUP
logcat -c
am start -a android.intent.action.VIEW -d https://example.org/ -p $O >/dev/null
sleep 7
screencap -p $D/allowed.png
echo "--- allowed test"
logcat -d -s SiteBlock:I | grep "BLOCK" && echo "ALLOWED=NG" || echo "ALLOWED=OK"
am start -a android.intent.action.VIEW -d https://example.com/ -p $O >/dev/null
sleep 6
screencap -p $D/blocked.png
echo "--- block test"
logcat -d -s SiteBlock:I | grep "BLOCK example.com" && echo "RESULT=OK" || echo "RESULT=NG"
am force-stop $O
# アドレス欄の部品名の確認（dumpはユーザー補助を一時停止させるので最後に行う）
am start -a android.intent.action.VIEW -d https://example.org/ -p $O >/dev/null
sleep 5
uiautomator dump $D/ui.xml >/dev/null 2>&1
echo "--- url bar"
tr '>' '\n' < $D/ui.xml | grep "example.org" | head -5
am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
# 自動更新が実機で働くか：更新確認をその場で1回動かす
echo "--- selfupdate"
for p in $P $C; do
  pm path $p >/dev/null 2>&1 || continue
  v1=$(dumpsys package $p 2>/dev/null | grep -m1 -o "versionCode=[0-9]*")
  am start -n $p/.MainActivity >/dev/null; sleep 4
  logcat -c
  cmd jobscheduler run -f $p 2
  sleep 25
  logcat -d | grep -iE "PackageInstallerSession|MIUILOG|InstallerNew|install.*(den|abort|block|reject)|jp.himmel.*install" | cut -c1-260 | tail -14
  echo "focus=$(dumpsys window 2>/dev/null | grep -m1 mCurrentFocus)"
  echo "$p $v1 -> $(dumpsys package $p 2>/dev/null | grep -m1 -o "versionCode=[0-9]*")"
done
logcat -d -s SiteBlock:I ClaudeBtn:I | grep -E "install status|update" | tail -4
sleep 3
am start -n $P/.MainActivity >/dev/null
sleep 3
dumpsys accessibility | grep -q "$P" && echo "SERVICE=OK" || echo "SERVICE=NG"
