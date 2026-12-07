package jp.himmel.siteblock

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.CountDownTimer
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var edit: EditText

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
        col.addView(Button(this).apply {
            text = "ユーザー補助の設定を開く"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        col.addView(TextView(this).apply {
            text = "ブロックするサイト（1行に1つ。例：youtube.com）"
            textSize = 15f; setPadding(0, dp(20), 0, dp(4))
        })
        edit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 6; gravity = Gravity.TOP or Gravity.START
            hint = "youtube.com\nx.com"
        }
        col.addView(edit)
        col.addView(Button(this).apply {
            text = "保存"
            setOnClickListener { save() }
        })
        col.addView(TextView(this).apply {
            textSize = 13f; setTextColor(Color.GRAY); setPadding(0, dp(16), 0, 0)
            text = "・Operaで登録サイト（m. などのサブドメイン含む）を開くと、自動で前のページに戻り「このサイトは見れません」と表示します。\n" +
                "・サイトを追加するのはすぐ反映。外すときは30秒待つ必要があります。"
        })
        setContentView(ScrollView(this).apply { addView(col) })
        edit.setText(Prefs.load(this).joinToString("\n"))
    }

    override fun onResume() {
        super.onResume()
        if (isServiceOn()) {
            status.text = "✅ ブロック有効"
            status.setTextColor(Color.parseColor("#2E7D32"))
        } else {
            status.text = "⚠ ブロック無効：下のボタン →「インストール済みアプリ」→「サイトブロック」をONにしてください"
            status.setTextColor(Color.parseColor("#C62828"))
        }
    }

    private fun isServiceOn(): Boolean {
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.contains("$packageName/")
    }

    private fun save() {
        val old = Prefs.load(this)
        val next = edit.text.toString().split("\n").mapNotNull { Sites.normalize(it) }.distinct()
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
