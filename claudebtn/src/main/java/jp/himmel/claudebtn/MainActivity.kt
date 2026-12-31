package jp.himmel.claudebtn

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private var guided = false
    private var refreshVersion: () -> Unit = {}

    private fun dp(v: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(40))
            setBackgroundColor(Color.parseColor("#FAF9F5"))
        }
        col.addView(TextView(this).apply {
            text = "Claudeボタン"; textSize = 26f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#D97757"))
        })
        col.addView(note("Claudeアプリを開いている間だけ、画面下のナビバーの左に「☰」（サイドバーを開く／もう一度で閉じる）、右に「送信 ↑」を表示します。"))
        // バージョンと更新
        val ver = note("")
        val showVer = { ver.text = "バージョン " + packageManager.getPackageInfo(packageName, 0).versionName +
            (if (packageManager.canRequestPackageInstalls()) "（自動更新：" + (if (getSharedPreferences("upd", MODE_PRIVATE).getBoolean("refused", false)) "端末に断られました。下のボタンで更新" else "ON") + "）" else "（自動更新：OFF → 下のボタンで許可）") }
        showVer(); refreshVersion = showVer
        col.addView(ver)
        col.addView(btn("更新を確認／自動更新を許可") {
            if (!packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } else {
                if (getSharedPreferences("upd", MODE_PRIVATE).getBoolean("refused", false)) {
                    // この端末が自動の入れ替えを断る場合は、いつものダウンロードで更新する
                    getSharedPreferences("upd", MODE_PRIVATE).edit().remove("refused").apply()
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.BASE + "claude-button.apk")))
                    return@btn
                }
                ver.text = "確認中…"
                Thread { val r = Updater.run(applicationContext); runOnUiThread { showVer(); ver.append("\n$r") } }.start()
            }
        })
        status = TextView(this).apply { textSize = 16f; setPadding(0, dp(16), 0, dp(8)) }
        col.addView(status)

        col.addView(head("① ユーザー補助をON"))
        col.addView(note("設定 → ダウンロードしたアプリ（インストール済みのサービス）→「Claudeボタン」→ ON。\n※「制限付き設定」と出たら：アプリ情報（下のボタン）→ 右上︙ →「制限付き設定を許可」してから再度ON。"))
        col.addView(btn("ユーザー補助の設定を開く") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        col.addView(btn("アプリ情報を開く") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        col.addView(head("★ 止まっても自動で復活させる（PCで1回だけ）"))
        col.addView(note("PCにスマホをUSB接続し、開発者オプションの「USBデバッグ」と「USBデバッグ（セキュリティ設定）」をONにして、PCで下のコマンドを1回実行。\n以後は、このアプリを開くだけで自動で再起動し、15分ごとの見回りと再起動後の自動復帰も効きます。"))
        col.addView(btn("コマンドをコピー") {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("adb", CMD))
            android.widget.Toast.makeText(this, "コピーしました", android.widget.Toast.LENGTH_SHORT).show()
        })
        col.addView(note(CMD))

        col.addView(head("② Xiaomi（MIUI/HyperOS）で止まらないように"))
        col.addView(note("アプリ情報 → 自動起動をON、バッテリーセーバー →「制限なし」。アプリ履歴（■）でこのアプリを長押し→🔒ロックも有効です。"))

        col.addView(head("③ 表示"))
        col.addView(CheckBox(this).apply {
            text = "ボタンを表示する"
            isChecked = getSharedPreferences("cb", MODE_PRIVATE).getBoolean("on", true)
            setOnCheckedChangeListener { _, b ->
                getSharedPreferences("cb", MODE_PRIVATE).edit().putBoolean("on", b).apply()
                NavService.instance?.setOn(b)
            }
        })
        col.addView(note("こえリライト側にも同じ機能があります。このアプリを有効にしている間は、こえリライト側は自動で表示を止めます（二重表示なし）。"))

        col.addView(head("PayPayを使うとき"))
        col.addView(note("ホーム画面に「PayPayを開く」アイコンを置いて、そこから開いてください。こえリライト・Claudeボタン・サイトブロックの補助を自動でOFFにしてから開き、PayPayを離れて約20秒でONに戻します。Claudeを開いた場合は、待たずに数秒で戻します。\nいつものPayPayアイコンから開いた場合も、一瞬待つだけで同じように使えます。PayPayを使っている間、ボタンが消えるのは正常です。手でONに戻す必要はありません。\n使用状況へのアクセス：" + (if (Pause.canSeeApps(this)) "許可済み" else "未許可（5分で自動的にONへ戻します）")))
        col.addView(CheckBox(this).apply {
            text = "サイトブロックの補助が切れていたら自動でONにする"
            val u = getSharedPreferences("cb", MODE_PRIVATE)
            isChecked = u.getBoolean("site", true)
            setOnCheckedChangeListener { _, c -> u.edit().putBoolean("site", c).apply() }
        })
        col.addView(head("音声入力のマイク"))
        col.addView(CheckBox(this).apply {
            text = "イヤホン接続中も、Claudeの音声入力はスマホのマイクで聞く"
            val u = MicGuard.prefs(this@MainActivity)
            isChecked = u.getBoolean("mic", true)
            setOnCheckedChangeListener { _, c -> u.edit().putBoolean("mic", c).apply() }
        })
        col.addView(note("Claudeアプリを開いている間だけ働きます。電話とLINEの通話は、これまでどおりイヤホンのマイクです。Bluetooth設定の「通話」はONのままにしてください。"))
        col.addView(head("④ 5時間枠の使用率"))
        col.addView(note("↑ボタンの上の表示をタップすると、Claudeの「使用状況」画面を開いて「現在のセッション」の％を読み取り、元の画面に戻ります。長押しすると表示を切り替えます。\n・週も表示：「40% 週6%」（どちらも使った割合）\n・回復まで：「40% 残り1時25分」\n前回の確認から5分以上たっていれば、Claudeを開いた時と送信後（キーボードを閉じた時）に自動で更新します（チャットを開いていて、上に使用率の輪が出ていない時は、チャットから離れてしまうので更新しません）。更新中は画面を約1〜2秒静止させ、切り替わりは見えません。10分以上前の数字には「○分前」と付きます。70%で黄、90%で赤。"))
        col.addView(CheckBox(this).apply {
            text = "使用率を自動で更新する"
            val u = getSharedPreferences("usage2", MODE_PRIVATE)
            isChecked = u.getBoolean("auto2", true)
            setOnCheckedChangeListener { _, c -> u.edit().putBoolean("auto2", c).putInt("fail", 0).apply() }
        })
        col.addView(CheckBox(this).apply {
            text = "使用率を表示する"
            val u = getSharedPreferences("usage2", MODE_PRIVATE)
            isChecked = u.getBoolean("on", true)
            setOnCheckedChangeListener { _, c -> u.edit().putBoolean("on", c).apply() }
        })
        col.addView(android.widget.RadioGroup(this).apply {
            val u = getSharedPreferences("usage2", MODE_PRIVATE)
            listOf("5時間枠 ＋ 今週の使用率", "5時間枠 ＋ 回復までの残り時間").forEachIndexed { i, t ->
                addView(android.widget.RadioButton(this@MainActivity).apply { id = i + 1; text = t })
            }
            check(u.getInt("mode", 0) + 1)
            setOnCheckedChangeListener { _, id -> if (id > 0) u.edit().putInt("mode", id - 1).apply() }
        })

        col.addView(head("診断ログ（うまく動かない時はここをスクショ）"))
        logView = TextView(this).apply { textSize = 11f; setTextIsSelectable(true); setTextColor(Color.parseColor("#444444")) }
        col.addView(logView)

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        refreshVersion()
        Keeper.schedule(this)
        showStatus()
        if (Pause.pending(this)) Pause.end(this)
        Keeper.ensureSiteBlock(this)
        if (Keeper.running()) return
        if (Keeper.canWrite(this)) {
            // 開いただけで自動再起動
            status.text = "🔄 再起動中…"
            Keeper.revive(this) { showStatus() }
        } else if (!guided) {
            // 自動で起こせない場合は、ONにする画面へ直行（1回だけ）
            guided = true
            openToggle()
        }
    }

    private fun enabledInSettings(): Boolean {
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return on.split(':').any { it.startsWith("$packageName/") }
    }

    private fun showStatus() {
        if (::logView.isInitialized) {
            val am = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val bound = am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo.serviceInfo.packageName == packageName }
            logView.text = "設定でON: ${enabledInSettings()} / システムが接続: $bound / 稼働: ${Keeper.running()} / 端末: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} Android ${android.os.Build.VERSION.RELEASE}\n\n" +
                Diag.read(this).ifBlank { "（記録なし＝サービスが一度も起動していない）" }
        }
        status.text = when {
            Keeper.running() -> "✅ 稼働中"
            Keeper.canWrite(this) -> "⚠️ 停止中（自動再起動できませんでした。①でONにしてください）"
            else -> "⬜ 停止中 → ONにする画面を開きます（★を設定すると次から自動）"
        }
    }

    private fun openToggle() {
        val i = if (android.os.Build.VERSION.SDK_INT >= 33)
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, android.content.ComponentName(this, NavService::class.java).flattenToString())
        else Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        try { startActivity(i) } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
        }
    }

    companion object {
        const val CMD = "adb shell pm grant jp.himmel.claudebtn android.permission.WRITE_SECURE_SETTINGS"
    }

    private fun head(t: String) = TextView(this).apply {
        text = t; textSize = 17f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#3A2A28")); setPadding(0, dp(22), 0, dp(4))
    }

    private fun note(t: String) = TextView(this).apply {
        text = t; textSize = 13f; setTextColor(Color.parseColor("#6A5A58")); setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 15f; setTextColor(Color.WHITE)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#D97757")) }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
    }
}
