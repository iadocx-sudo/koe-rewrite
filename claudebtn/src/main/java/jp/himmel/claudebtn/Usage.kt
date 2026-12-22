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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ↑ボタンの上に「40% 12:39」（使用率と読み取り時刻）を出す。
 * 値はClaudeアプリの「使用状況」画面に表示された文字を読むだけ。ログイン・通信・定期処理は無し。
 */
class UsageBadge(private val svc: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val sp = svc.getSharedPreferences("usage2", Context.MODE_PRIVATE)
    private var view: TextView? = null
    private var reading = false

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
                textSize = 11f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); maxLines = 1
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(13).toFloat() }
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap() }
            }
            try { wm.addView(v, lp); view = v } catch (_: Exception) {}
        } else try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
        if (!reading) { readScreen(); render() }
    }

    fun hide() {
        view?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        view = null
    }

    private fun render() {
        val v = view ?: return
        val pct = sp.getInt("pct", -1)
        val valid = pct >= 0 && System.currentTimeMillis() < sp.getLong("reset", 0L)
        v.text = when {
            reading -> "読取中…"
            valid -> "$pct% " + SimpleDateFormat("H:mm", Locale.JAPAN).format(Date(sp.getLong("at", 0L)))
            else -> "％を確認"
        }
        (v.background as? GradientDrawable)?.setColor(Color.parseColor(
            when { valid && pct >= 90 -> "#E0C0392B"; valid && pct >= 70 -> "#E0B9770E"; else -> "#CC5A4A44" }))
    }

    /** Claudeの「使用状況」画面が出ていれば値を保存して true */
    private fun readScreen(): Boolean {
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return false
        if (root.packageName?.toString() != ClaudeNavButtons.CLAUDE_PKG) return false
        val texts = ArrayList<String>()
        collect(root, 0, texts)
        val now = System.currentTimeMillis()
        val r = UsageParser.parse(texts, now) ?: return false
        sp.edit().putInt("pct", r.pct).putLong("reset", r.resetAt).putLong("at", now).apply()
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
        try {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/settings/usage"))
                .setPackage(ClaudeNavButtons.CLAUDE_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {
            Diag.log(svc, "usage open ERR ${e.message}")
            manual(); return
        }
        reading = true; render()
        poll(System.currentTimeMillis() + 8000)
    }

    private fun poll(until: Long) {
        main.postDelayed({
            when {
                readScreen() -> {
                    reading = false; render()
                    Diag.log(svc, "usage read ${sp.getInt("pct", -1)}%")
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                }
                System.currentTimeMillis() < until -> poll(until)
                else -> { reading = false; render(); Diag.log(svc, "usage screen not found"); manual() }
            }
        }, 400)
    }

    private fun manual() = toast("自動で開けませんでした。Claudeの設定→使用状況 を開いて、もう一度ここをタップしてください")
}
