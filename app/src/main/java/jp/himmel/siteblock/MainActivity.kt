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
import android.view.View
import android.view.inputmethod.EditorInfo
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
    private lateinit var title: TextView
    private lateinit var rows: LinearLayout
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
        // 追加欄（1件ずつ）
        edit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = "URLかサイト名"
            setOnEditorActionListener { _, _, _ -> add(); true }
        }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
            addView(edit, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(context).apply { text = "追加"; setOnClickListener { add() } })
        })
        title = TextView(this).apply {
            textSize = 14f; setTextColor(Color.GRAY); setPadding(0, dp(12), 0, dp(4))
        }
        col.addView(title)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(rows)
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
        showList()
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

    override fun onPause() { super.onPause(); Keeper.soon(this) }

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
            on -> "✅ ブロック有効"
            else -> "⚠ ブロック無効：下のボタン →「インストール済みアプリ」→「サイトブロック」をONにしてください"
        }
        status.setTextColor(Color.parseColor(if (on) "#2E7D32" else "#C62828"))
    }

    /** 1サイト1行。右の「外す」で1件ずつ外す */
    private fun showList() {
        val list = Prefs.load(this)
        title.text = if (list.isEmpty()) "ブロック中のサイトはありません" else "ブロック中（${list.size}件）"
        rows.removeAllViews()
        for (site in list) {
            rows.addView(View(this).apply { setBackgroundColor(Color.parseColor("#22888888")) },
                LinearLayout.LayoutParams(-1, dp(1)))
            rows.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = site; textSize = 16f; maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply {
                    text = "外す"; textSize = 14f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#C62828"))
                    contentDescription = "$site を外す"
                    setOnClickListener { remove(site) }
                }, LinearLayout.LayoutParams(dp(64), -1))
            }, LinearLayout.LayoutParams(-1, dp(44)))
        }
    }

    /** 改行や空白で区切れば、まとめて貼り付けても1件ずつに分かれる */
    private fun add() {
        val new = edit.text.toString().split(Regex("[\\s、,]+")).mapNotNull { Sites.entry(it) }.distinct()
        if (new.isEmpty()) { toast("サイトを読み取れませんでした（例：youtube.com）"); return }
        val old = Prefs.load(this)
        val fresh = new.filter { it !in old }
        commit(old + fresh)
        edit.setText("")
        toast(if (fresh.isEmpty()) "登録済みです" else fresh.joinToString("、") + " を追加しました")
    }

    private fun remove(site: String) {
        var timer: CountDownTimer? = null
        val dlg = AlertDialog.Builder(this)
            .setTitle("$site を外しますか？")
            .setPositiveButton("外す", null)
            .setNegativeButton("やめる", null)
            .setCancelable(false)
            .create()
        dlg.setOnDismissListener { timer?.cancel() }
        dlg.show()
        val btn = dlg.getButton(DialogInterface.BUTTON_POSITIVE)
        btn.isEnabled = false
        btn.setOnClickListener { commit(Prefs.load(this).filter { it != site }); dlg.dismiss() }
        timer = object : CountDownTimer(30_000, 1_000) {
            override fun onTick(ms: Long) { btn.text = "あと${(ms + 999) / 1000}秒" }
            override fun onFinish() { btn.text = "外す"; btn.isEnabled = true }
        }.start()
    }

    private fun commit(list: List<String>) {
        Prefs.save(this, list)
        showList()
    }
}
