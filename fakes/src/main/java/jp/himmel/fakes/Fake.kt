package jp.himmel.fakes

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class Fake : Activity() {
    private val stack = ArrayDeque(listOf("chat"))
    private var pct = 53
    private fun log(m: String) = Log.i("Fake", m)

    override fun onCreate(b: Bundle?) { super.onCreate(b); open(intent); }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    private fun open(i: Intent) {
        if (packageName != "com.anthropic.claude") return
        if (i.data?.path == "/settings/usage") { stack.addLast("settings"); stack.addLast("usage"); pct++ }
        draw()
    }

    private fun page(bg: Int, vararg t: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(40, 150, 40, 0); setBackgroundColor(bg)
        for (x in t) addView(TextView(context).apply { text = x; textSize = 22f })
    }

    private fun draw() {
        val s = stack.last(); log("PAGE $s")
        when (s) {
            "chat" -> setContentView(page(Color.WHITE, "チャット本文").apply { addView(EditText(context).apply { hint = "返信" }) })
            "settings" -> setContentView(page(Color.YELLOW, "設定", "請求", "使用状況", "プライバシー"))
            "usage" -> {
                setContentView(page(Color.RED, "使用状況"))
                Handler(Looper.getMainLooper()).postDelayed({ if (stack.last() == "usage")
                    setContentView(page(Color.RED, "使用状況", "現在のセッション", "$pct% 使用済み", java.text.SimpleDateFormat("ah:mm", java.util.Locale.JAPAN).format(System.currentTimeMillis() + 85 * 60_000L) + "にリセットされます", "週間制限", "すべてのモデル", "32% 使用済み")) }, 600)
            }
        }
    }

    @Deprecated("") override fun onBackPressed() {
        if (stack.size > 1) { stack.removeLast(); draw() } else { log("EXIT"); super.onBackPressed() }
    }

    override fun onResume() {
        super.onResume()
        if (packageName == "com.anthropic.claude") return
        val on = getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).map { it.resolveInfo.serviceInfo.packageName }
        val r = if (on.isEmpty()) "PAY OK" else "PAY RESTRICTED $on"
        log(r); setContentView(page(Color.WHITE, r))
    }
}
