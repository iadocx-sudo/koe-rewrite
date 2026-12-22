package jp.himmel.siteblock

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.net.Uri
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var edit: EditText
    private lateinit var a11yBtn: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(20))
        }
        col.addView(TextView(this).apply {
            text = "サイトブロック"; textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        status = TextView(this).apply { textSize = 15f; setPadding(0, dp(12), 0, dp(4)) }
        col.addView(status)
        a11yBtn = Button(this).apply {
            text = "ユーザー補助の設定を開く"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        col.addView(a11yBtn)
        col.addView(TextView(this).apply {
            text = "ブロックするサイト（1行に1つ。URLの貼り付けでOK）"
            textSize = 15f; setPadding(0, dp(20), 0, dp(4))
        })
        edit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 6; gravity = Gravity.TOP or Gravity.START
            hint = "https://www.youtube.com/\nx.com"
        }
        col.addView(edit)
        col.addView(Button(this).apply {
            text = "保存"
            setOnClickListener { save() }
        })
        col.addView(TextView(this).apply {
            textSize = 13f; setTextColor(Color.GRAY); setPadding(0, dp(16), 0, 0)
            text = "・サイト単位でブロックします。youtube.com なら m.youtube.com や個別ページもすべて対象です。\n" +
                "・「youtube」のようにドット無しで書くと、その文字を含むサイトすべてが対象です。\n" +
                "・Operaの共有メニューから「サイトブロック」を選んでも追加できます。\n" +
                "・追加はすぐ反映。外すときは30秒待ちます。"
        })
        col.addView(Button(this).apply {
            text = "動作テスト（Operaで example.com を開く）"; isAllCaps = false
            setOnClickListener { test() }
        })
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        col.addView(Button(this).apply {
            text = "更新を確認（v$ver）"; isAllCaps = false
            setOnClickListener {
                thread { val m = Updater.run(applicationContext); runOnUiThread { toast(m) } }
            }
        })
        setContentView(ScrollView(this).apply { addView(col) })
        edit.setText(Prefs.load(this).joinToString("\n"))
        Keeper.schedule(this)
        if (savedInstanceState == null) share(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        share(intent)
    }

    /** 共有メニューからの追加 */
    private fun share(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val e = i.getStringExtra(Intent.EXTRA_TEXT)?.let { Sites.entry(it) }
        if (e == null) { toast("サイトを読み取れませんでした"); return }
        commit((Prefs.load(this) + e).distinct())
        toast("$e をブロックに追加しました")
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun test() {
        val base = Intent(Intent.ACTION_VIEW, Uri.parse("https://${Sites.TEST}/"))
        val opera = packageManager.queryIntentActivities(base, android.content.pm.PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.firstOrNull { BlockService.isOpera(it) }
        if (opera == null) toast("Operaが見つかりません") else startActivity(base.setPackage(opera))
    }

    override fun onResume() {
        super.onResume()
        // 起動直後はサービスの接続を少し待ってから判定する
        Handler(Looper.getMainLooper()).postDelayed({
            if (Keeper.running() || !Keeper.revive(this) { showStatus() }) showStatus()
        }, 500)
    }

    private fun showStatus() {
        val on = Keeper.running()
        a11yBtn.visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE
        status.text = when {
            Keeper.paused(this) -> "⏸ PayPay利用中のため休止（離れて約20秒で自動復帰）"
            on && Keeper.canWrite(this) -> "✅ ブロック有効（自動復帰あり）"
            on -> "✅ ブロック有効（自動復帰なし：PCからの初回設定が必要）"
            else -> "⚠ ブロック無効：下のボタン →「インストール済みアプリ」→「サイトブロック」をONにしてください"
        }
        status.setTextColor(Color.parseColor(if (on) "#2E7D32" else "#C62828"))
    }

    private fun save() {
        val old = Prefs.load(this)
        val next = edit.text.toString().split("\n").mapNotNull { Sites.entry(it) }.distinct()
        val removed = old.filter { it !in next }
        if (removed.isEmpty()) { commit(next); return }

        var timer: CountDownTimer? = null
        val dlg = AlertDialog.Builder(this)
            .setTitle("ブロックを外しますか？")
            .setMessage("外すサイト：\n" + removed.joinToString("\n"))
            .setPositiveButton("外す", null)
            .setNegativeButton("やめる") { _, _ -> edit.setText(old.joinToString("\n")) }
            .setCancelable(false)
            .create()
        dlg.setOnDismissListener { timer?.cancel() }
        dlg.show()
        val btn = dlg.getButton(DialogInterface.BUTTON_POSITIVE)
        btn.isEnabled = false
        btn.setOnClickListener { commit(next); dlg.dismiss() }
        timer = object : CountDownTimer(30_000, 1_000) {
            override fun onTick(ms: Long) { btn.text = "あと${(ms + 999) / 1000}秒" }
            override fun onFinish() { btn.text = "外す"; btn.isEnabled = true }
        }.start()
    }

    private fun commit(list: List<String>) {
        Prefs.save(this, list)
        edit.setText(list.joinToString("\n"))
        Toast.makeText(this, "保存しました（${list.size}件）", Toast.LENGTH_SHORT).show()
    }
}
