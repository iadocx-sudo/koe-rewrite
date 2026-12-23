# スマホ側で実行（adb shell sh）。「USBデバッグ（セキュリティ設定）」はOFFでも進む
P=jp.himmel.siteblock; C=jp.himmel.claudebtn; K=jp.himmel.koerewrite; PP=jp.ne.paypay.android.app
D=/data/local/tmp/siteblock
mkdir -p $D
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18 19 20; do
  dumpsys window 2>/dev/null | grep -qE "mDreamingLockscreen=true|isKeyguardShowing=true" || break; sleep 3
done
en() { settings get secure enabled_accessibility_services; }
ver() { dumpsys package $1 2>/dev/null | grep -m1 -o "versionCode=[0-9]*"; }
focus() { dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | grep -o "[a-zA-Z0-9_.]*/[a-zA-Z0-9_.]*"; }
home() { am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null; }
himmel() { en | tr ':' '\n' | grep -c "^jp.himmel"; }
echo "device=$(getprop ro.product.model) android=$(getprop ro.build.version.release) os=$(getprop ro.mi.os.version.name)"
for p in $P $C $K; do
  pm path $p >/dev/null 2>&1 || continue
  echo "$p $(ver $p)"
  for o in REQUEST_INSTALL_PACKAGES ACCESS_RESTRICTED_SETTINGS 10021 GET_USAGE_STATS; do
    appops set $p $o allow >/dev/null 2>&1 || echo "  $o failed"
  done
  dumpsys deviceidle whitelist +$p >/dev/null 2>&1
  pm grant $p android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1
  dumpsys package $p 2>/dev/null | grep -m1 -o "WRITE_SECURE_SETTINGS: granted=[a-z]*"
done
echo "claude_app=$(dumpsys package com.anthropic.claude 2>/dev/null | grep -m1 -o "versionName=.*")"
echo "enabled_before=$(en)"
# サイトブロックの補助：まず直接、だめならClaudeボタンに任せる
if ! en | grep -q "$P/"; then settings put secure enabled_accessibility_services "$(en | grep -v null):$P/$P.BlockService" 2>/dev/null; fi
home; sleep 1
pm path $C >/dev/null 2>&1 && { am start -n $C/.MainActivity >/dev/null; sleep 6; }
echo "enabled=$(en)"
en | grep -q "$P/" && echo "SITEBLOCK_ON=OK" || echo "SITEBLOCK_ON=NG"

# PayPay：開いている間は自作アプリの補助がOFF、離れたら戻ること。
# 制限画面かどうかだけを調べ、残高などの画面内容は記録しない
restricted() {
  uiautomator dump /data/local/tmp/pp.xml >/dev/null 2>&1
  if [ ! -s /data/local/tmp/pp.xml ]; then echo unknown
  elif grep -q "ユーザー補助" /data/local/tmp/pp.xml; then echo yes; else echo no; fi
  rm -f /data/local/tmp/pp.xml
}
if pm path $C >/dev/null 2>&1 && pm path $PP >/dev/null 2>&1; then
  echo "--- paypay"
  before=$(himmel)
  am start -n $C/.PayPayActivity >/dev/null; sleep 9
  echo "focus=$(focus)"
  [ "$(himmel)" = 0 ] && echo "PAYPAY_OFF=OK" || echo "PAYPAY_OFF=NG"
  echo "restricted_by_icon=$(restricted)"
  home; sleep 34
  [ "$before" = "$(himmel)" ] && echo "PAYPAY_BACK=OK ($(himmel))" || echo "PAYPAY_BACK=NG ($before->$(himmel))"
  am start $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $PP | tail -1 | sed 's/^/-n /') >/dev/null; sleep 9
  echo "focus=$(focus)"
  r=$(restricted); echo "restricted_by_normal=$r"
  [ "$(himmel)" = 0 ] && [ "$r" != yes ] && echo "PAYPAY_ICON=OK" || echo "PAYPAY_ICON=NG"
  home; sleep 34
  echo "after_paypay=$(en)"
fi

# 更新後のClaudeアプリで、☰・↑・使用率の目印が変わっていないか。
# ボタンの名前と使用状況の行だけを記録し、チャットの本文は記録しない
CL=com.anthropic.claude
if pm path $CL >/dev/null 2>&1; then
  echo "--- claude"
  am start -n $(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $CL | tail -1) >/dev/null
  sleep 10
  echo "focus=$(focus)"
  screencap -p $D/claude.png
  uiautomator dump /data/local/tmp/cl.xml >/dev/null 2>&1
  echo "buttons:"
  tr '>' '\n' < /data/local/tmp/cl.xml | grep -oE 'content-desc="[^"]{1,16}".*' | sed -E 's/.*content-desc="([^"]*)".*clickable="([a-z]*)".*bounds="([^"]*)".*/\1 | click=\2 | \3/' | sort -u | head -40
  echo "edit=$(tr '>' '\n' < /data/local/tmp/cl.xml | grep -c 'EditText')"
  am start -a android.intent.action.VIEW -d https://claude.ai/settings/usage -p $CL >/dev/null; sleep 6
  uiautomator dump /data/local/tmp/cl.xml >/dev/null 2>&1
  echo "usage:"
  tr '>' '\n' < /data/local/tmp/cl.xml | grep -oE '(text|content-desc)="[^"]+"' | grep -E "セッション|使用済み|リセット|週間|モデル|使用状況|session|used|Resets|Weekly|Usage" | head -20
  rm -f /data/local/tmp/cl.xml
  home; sleep 2
fi

echo "--- selfupdate"
for p in $P $C; do
  pm path $p >/dev/null 2>&1 || continue
  am start -n $p/.MainActivity >/dev/null; sleep 4
  v1=$(ver $p); logcat -c
  cmd jobscheduler run -f $p 2
  sleep 20
  logcat -d | grep -iE "PackageInstallerSession|MIUILOG|install.*(den|abort|block|reject)|install status|jp.himmel.*install" | cut -c1-260 | tail -14
  echo "focus=$(focus)"
  echo "$p $v1 -> $(ver $p)"
done
home; sleep 5

echo "--- opera"
O=
for x in com.opera.browser com.opera.gx com.opera.mini.native com.opera.browser.beta com.opera.mini.native.beta; do
  pm path $x >/dev/null 2>&1 && O=$x && break
done
[ -z "$O" ] && { echo "RESULT=NO_OPERA"; exit 0; }
echo "use=$O enabled=$(en)"
logcat -c
am start -a android.intent.action.VIEW -d https://example.org/ -p $O >/dev/null; sleep 7
logcat -d -s SiteBlock:I | grep "BLOCK" && echo "ALLOWED=NG" || echo "ALLOWED=OK"
am start -a android.intent.action.VIEW -d https://example.com/ -p $O >/dev/null; sleep 3
screencap -p $D/blocked.png; sleep 4
logcat -d -s SiteBlock:I | grep "BLOCK example.com" && echo "RESULT=OK" || echo "RESULT=NG"
home; sleep 3
am start -n $P/.MainActivity >/dev/null; sleep 3
dumpsys accessibility | grep -q "$P" && echo "SERVICE=OK" || echo "SERVICE=NG"
