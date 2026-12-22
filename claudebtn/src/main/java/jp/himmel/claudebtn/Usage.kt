package jp.himmel.claudebtn

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast

/**
 * ↑ボタンの上に「40% 週残94%」または「40% 残31分」を出す（長押しで切替）。
 * 値はClaudeアプリの「使用状況」画面に表示された文字を読むだけ。ログイン・通信は無し。残り分の表示中だけ1分ごとに文字を書き換える。
 * 更新は、Claudeを開いた時・送信した時（5分以上あいた場合）・タップ時。
 */
class UsageBadge(private val svc: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val sp = svc.getSharedPreferences("usage2", Context.MODE_PRIVATE)
    private var view: TextView? = null
    private var reading = false
    private val tick = Runnable { render() }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), svc.resources.displayMetrics).toInt()
    private fun toast(t: String) = Toast.makeText(svc, t, Toast.LENGTH_LONG).show()

    private fun screen(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.maximumWindowMetrics.bounds; b.width() to b.height()
    } else { val m = android.util.DisplayMetrics(); @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m); m.widthPixels to m.heightPixels }

    private fun navH(): Int {
        val id = svc.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val h = if (id > 0) svc.resources.getDimensionPixelSize(id) else 0
        return if (h > dp(20)) h else dp(48)
    }

    fun show() {
        if (!sp.getBoolean("on", true)) { hide(); return }
        val (sw, sh) = screen()
        val w = dp(80); val h = dp(26)
        val lp = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sw - w - dp(4); y = sh - navH() - h - dp(10)
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        if (view == null) {
            val v = TextView(svc).apply {
                setAutoSizeTextTypeUniformWithConfiguration(7, 11, 1, TypedValue.COMPLEX_UNIT_SP); setPadding(dp(5), 0, dp(5), 0); gravity = Gravity.CENTER; setTextColor(Color.WHITE); maxLines = 1
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(13).toFloat() }
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap() }
                setOnLongClickListener { sp.edit().putInt("mode", 1 - sp.getInt("mode", 0)).apply(); render(); true }
            }
            try { wm.addView(v, lp); view = v; autoRead(1000) } catch (_: Exception) {}
        } else try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
        if (!reading) { readScreen(); render() }
    }

    fun hide() {
        main.removeCallbacks(tick)
        view?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        view = null
    }

    private fun render() {
        main.removeCallbacks(tick)
        val v = view ?: return
        val now = System.currentTimeMillis()
        val reset = sp.getLong("reset", 0L)
        val mode = sp.getInt("mode", 0)
        val pct = sp.getInt("pct", -1)
        val valid = pct >= 0 && now < reset
        v.text = when {
            reading -> "読取中…"
            valid -> UsageParser.label(pct, sp.getInt("week", -1), reset, sp.getBoolean("known", false), mode, now)
            else -> "％を確認"
        }
        (v.background as? GradientDrawable)?.setColor(Color.parseColor(
            when { valid && pct >= 90 -> "#E0C0392B"; valid && pct >= 70 -> "#E0B9770E"; else -> "#CC5A4A44" }))
        // 次に文字が変わる時だけ起きる（残り分：1分ごと／週残：リセット時刻のみ）
        if (valid) main.postDelayed(tick, if (mode == 1) (reset - now - 1) % 60_000 + 50 else reset - now + 50)
    }

    /** Claudeの「使用状況」画面が出ていれば値を保存して true */
    private fun readScreen(): Boolean {
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        if (root.packageName?.toString() != ClaudeNavButtons.CLAUDE_PKG) return false
        val texts = ArrayList<String>()
        collect(root, 0, texts)
        val now = System.currentTimeMillis()
        val r = UsageParser.parse(texts, now) ?: return false
        sp.edit().putInt("pct", r.pct).putLong("reset", r.resetAt).putBoolean("known", r.resetKnown).putInt("week", r.week).apply()
        return true
    }

    private fun collect(n: AccessibilityNodeInfo?, depth: Int, out: MutableList<String>) {
        if (n == null || depth > 60) return
        if (n.isVisibleToUser) {
            n.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), depth + 1, out)
    }

    /** タップ：使用状況画面なら即読む。違えば開いて読み、元の画面へ戻る */
    private fun onTap() {
        if (reading) return
        if (readScreen()) { render(); return }
        open(false)
    }

    /** 自動更新：Claudeを開いた時と送信した時だけ。前回から5分未満・入力中・Claude以外の画面なら何もしない */
    fun autoRead(delay: Long, afterSend: Boolean = false) {
        main.postDelayed({
            val now = System.currentTimeMillis()
            val last = maxOf(sp.getLong("at", 0L), sp.getLong("try", 0L))
            if (reading || view == null || !sp.getBoolean("auto", true) || now - last < 5 * 60_000 || !inClaude() || typing(afterSend)) return@postDelayed
            if (readScreen()) { render(); return@postDelayed }
            sp.edit().putLong("try", now).apply()
            open(true)
        }, delay)
    }

    private fun inClaude() = try { svc.rootInActiveWindow?.packageName?.toString() == ClaudeNavButtons.CLAUDE_PKG } catch (_: Exception) { false }

    /** 文字が入っている、またはキーボードが出ている。送信直後はキーボードが残るだけなので文字の有無だけを見る */
    private fun typing(afterSend: Boolean): Boolean = try {
        val f = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        (!afterSend && svc.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }) ||
            (f != null && f.isEditable && !f.isShowingHintText && !f.text.isNullOrBlank())
    } catch (_: Exception) { true }

    private fun open(auto: Boolean) {
        try {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/settings/usage"))
                .setPackage(ClaudeNavButtons.CLAUDE_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {
            Diag.log(svc, "usage open ERR ${e.message}")
            if (!auto) manual()
            return
        }
        reading = true; render()
        poll(System.currentTimeMillis() + 8000, auto)
    }

    private fun poll(until: Long, auto: Boolean) {
        main.postDelayed({
            when {
                readScreen() -> {
                    reading = false; render()
                    Diag.log(svc, "usage read ${sp.getInt("pct", -1)}%")
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }
                System.currentTimeMillis() < until && view != null -> poll(until, auto)
                else -> { reading = false; render(); Diag.log(svc, "usage screen not found (auto=$auto)"); if (!auto) manual() }
            }
        }, 250)
    }

    private fun manual() = toast("自動で開けませんでした。Claudeの設定→使用状況 を開いて、もう一度ここをタップしてください")
}
