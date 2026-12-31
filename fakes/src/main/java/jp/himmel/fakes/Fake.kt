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
    // 本物と同じ動き：リンクで開くと「ホーム→設定→使用状況」と積み直し、元のチャットには戻れない。上の輪からなら、今の画面の上に重なる
    private val stack = ArrayDeque(listOf("home"))
    private var ring = false
    private var pct = 53
    private fun log(m: String) = Log.i("Fake", m)

    override fun onCreate(b: Bundle?) { super.onCreate(b); open(intent); }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); open(i) }

    private fun open(i: Intent) {
        if (packageName != "com.anthropic.claude") return
        i.getStringExtra("page")?.let { stack.clear(); stack.addLast("home"); if (it != "home") stack.addLast(it); ring = i.getBooleanExtra("ring", false) }
        i.getStringExtra("rec")?.let { record(it) }
        if (i.data?.path == "/settings/usage") { stack.clear(); stack.addAll(listOf("home", "settings", "usage")); pct++ }
        draw()
    }

    /**
     * 録音のまね。dict＝Claudeの音声入力（録音と同時に通話モード）／line＝LINEの通話（通話モード＋通話用の録音）／
     * muted＝前から通話モードで、通話用の録音は止まっている／plain＝通話モードにしない録音
     */
    @android.annotation.SuppressLint("MissingPermission")
    private fun record(kind: String) {
        val am = getSystemService(android.media.AudioManager::class.java)
        val h = Handler(Looper.getMainLooper())
        if (kind == "muted" || kind == "line") am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
        h.postDelayed({
            val src = if (kind == "line") android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION
            val r = android.media.AudioRecord(src, 16000,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, 32000)
            if (kind == "dict") am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            r.startRecording(); log("REC start ${r.recordingState} $kind")
            h.postDelayed({ r.stop(); r.release(); log("REC stop") }, 8000)
            h.postDelayed({ am.mode = android.media.AudioManager.MODE_NORMAL }, if (kind == "dict") 11000 else 8000)
        }, if (kind == "muted") 5000 else 2500)
    }

    private fun page(bg: Int, vararg t: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(40, 150, 40, 0); setBackgroundColor(bg)
        for (x in t) addView(TextView(context).apply { text = x; textSize = 22f })
    }

    /** 上の並び：左に「戻る」か「メニュー」、右に使用率の輪 */
    private fun top(bg: Int, left: String, vararg t: String) = page(bg, *t).apply {
        val m = android.util.DisplayMetrics(); @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(m)
        val h = m.heightPixels / 20; val w = m.widthPixels / 9       // 本物と同じ割合の位置に置く（画面の小さいエミュレータでも同じになるように）
        setPadding(0, h, 0, 0)
        addView(LinearLayout(context).apply {
            addView(android.widget.Button(context).apply { text = "<"; textSize = 8f; setPadding(0, 0, 0, 0); minWidth = 0; minHeight = 0; contentDescription = left }, LinearLayout.LayoutParams(w, h))
            addView(TextView(context).apply { text = "題名" }, LinearLayout.LayoutParams(0, h, 1f))
            if (ring) addView(TextView(context).apply { text = "91"; isClickable = true; setOnClickListener { log("RING"); stack.addLast("usage"); pct++; draw() } }, LinearLayout.LayoutParams(w, h))
            addView(TextView(context).apply { text = "︙" }, LinearLayout.LayoutParams(w, h))
        }, 0)
        addView(EditText(context).apply { hint = "返信" })
    }

    private fun draw() {
        val s = stack.last(); log("PAGE $s")
        when (s) {
            "home" -> setContentView(top(Color.WHITE, "メニューを開く", "おはようございます"))
            "chat" -> setContentView(top(Color.WHITE, "戻る", "チャット本文"))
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
