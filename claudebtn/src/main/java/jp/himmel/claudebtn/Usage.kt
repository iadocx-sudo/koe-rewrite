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
 * ↑ボタンの上に「40% 週6%」または「40% 残り1時25分」を出す（長押しで切替）。
 * 値はClaudeアプリの「使用状況」画面に表示された文字を読むだけ。ログイン・通信は無し。残り分の表示中だけ1分ごとに文字を書き換える。
 * 更新は、表示をタップした時と、5分以上たった後に「Claudeを開いた時」「送信してキーボードが閉じた時」。
 * 自動更新は直前の画面の写しで覆って行い、切り替わりを見せない。入力中・音声入力中・キーボード表示中は行わない。
 *
 * 開き方は2つ（UsagePath）。リンクで開くと、Claudeアプリは「ホーム→設定→使用状況」と積み直すので、戻っても元のチャットに戻れず新規チャットになる（実機で確認）。
 *  ・上の輪（使用率の数字。70%前後から出る）を押す → 戻る1回で、元のチャットの同じ位置に戻る。どの画面でもこれを優先
 *  ・輪が無い時のリンク → ホーム（新規チャットの画面）にいる時だけ。チャットを開いている時は、自動では絶対に使わない
 */
class UsageBadge(private val svc: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val sp = svc.getSharedPreferences("usage2", Context.MODE_PRIVATE)
    private var view: TextView? = null
    private var reading = false
    private var kb = false
    private var cover: android.view.View? = null
    private val uncover = Runnable { removeCover() }
    private val auto = Runnable { autoRead() }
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

    /** 置き場所。幅は固定で、2行の時だけ上に伸ばす */
    private fun place(two: Boolean): WindowManager.LayoutParams {
        val (sw, sh) = screen()
        val w = dp(80); val h = dp(if (two) 34 else 26)
        return WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sw - w - dp(4); y = sh - navH() - h - dp(10)
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
    }

    fun show() {
        if (!sp.getBoolean("on", true)) { hide(); return }
        val opened = view == null
        if (view == null) {
            val v = TextView(svc).apply {
                setAutoSizeTextTypeUniformWithConfiguration(7, 11, 1, TypedValue.COMPLEX_UNIT_SP); setPadding(dp(5), 0, dp(5), 0); gravity = Gravity.CENTER; setTextColor(Color.WHITE); maxLines = 2; includeFontPadding = false
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(13).toFloat() }
                setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap() }
                setOnLongClickListener { sp.edit().putInt("mode", 1 - sp.getInt("mode", 0)).apply(); render(); true }
            }
            try { wm.addView(v, place(false)); view = v } catch (_: Exception) {}
        }
        if (!reading) readScreen()
        render()
        val k = keyboard()
        if (opened) plan(1500) else if (kb && !k) plan(3000)
        if (k) main.removeCallbacks(auto)
        kb = k
    }

    fun hide() {
        main.removeCallbacks(tick); main.removeCallbacks(auto)
        if (!reading) removeCover()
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
            valid -> UsageParser.label(pct, sp.getInt("week", -1), reset, sp.getBoolean("known", false), mode, sp.getLong("at", 0L), now)
            else -> "％を確認"
        }
        try { wm.updateViewLayout(v, place(v.text.contains('\n'))) } catch (_: Exception) {}
        (v.background as? GradientDrawable)?.setColor(Color.parseColor(
            when { valid && pct >= 90 -> "#E0C0392B"; valid && pct >= 70 -> "#E0B9770E"; else -> "#CC5A4A44" }))
        // 表示中だけ1分ごとに文字（残り分・何分前）を書き換える
        if (valid) main.postDelayed(tick, minOf(60_000L, reset - now + 50))
    }

    /** Claudeの「使用状況」画面が出ていれば値を保存して true */
    private fun readScreen(): Boolean {
        val now = System.currentTimeMillis()
        val r = UsageParser.parse(screenTexts(), now) ?: return false
        sp.edit().putInt("pct", r.pct).putLong("reset", r.resetAt).putBoolean("known", r.resetKnown).putInt("week", r.week).putLong("at", now).putInt("fail", 0).apply()
        return true
    }

    private fun screenTexts(): List<String> {
        val out = ArrayList<String>()
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return out
        if (root.packageName?.toString() == ClaudeNavButtons.CLAUDE_PKG) collect(root, 0, out)
        return out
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
        if (typing()) { toast("入力中の文字があるので画面を切り替えません。送信後にタップしてください"); return }
        val fromSettings = UsageParser.isSettings(screenTexts())
        if (clickRing()) { reading = true; render(); poll(System.currentTimeMillis() + 8000, false, false); return }
        val now = System.currentTimeMillis()
        if (!fromSettings && !atHome() && now - asked > 6000) {
            asked = now; toast("今は、このチャットを離れずに読めません。続けてもう一度押すと開きます（終わると新規チャットの画面になります）"); return
        }
        asked = 0L
        try {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/settings/usage"))
                .setPackage(ClaudeNavButtons.CLAUDE_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Throwable) {
            Diag.log(svc, "usage open ERR ${e.message}")
            manual(); return
        }
        reading = true; render()
        poll(System.currentTimeMillis() + 8000, fromSettings, false)
    }

    private var asked = 0L

    // ---------------- 画面の上の部品（輪、戻る、メニュー） ----------------

    private fun parts(): List<UsagePath.Part> {
        val out = ArrayList<UsagePath.Part>()
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return out
        if (root.packageName?.toString() == ClaudeNavButtons.CLAUDE_PKG) parts(root, 0, screen().second, out)
        return out
    }

    private fun parts(n: AccessibilityNodeInfo?, depth: Int, sh: Int, out: MutableList<UsagePath.Part>) {
        if (n == null || depth > 60) return
        val r = android.graphics.Rect(); n.getBoundsInScreen(r)
        if (n.isVisibleToUser && r.centerY() < sh * UsagePath.TOP && r.height() < sh * UsagePath.TOP) {
            val l = ((n.contentDescription ?: "").toString() + " " + (n.text ?: "").toString()).trim()
            if (l.isNotEmpty()) out.add(UsagePath.Part(l, r.centerX(), r.centerY(), n))
        }
        for (i in 0 until n.childCount) parts(n.getChild(i), depth + 1, sh, out)
    }

    private fun atHome(): Boolean {
        val (sw, sh) = screen()
        return UsagePath.isHome(parts(), sw, sh) && hasInput(svc.rootInActiveWindow, 0)   // 入力欄の無い一覧などは、戻る先が変わるので除く
    }

    private fun hasInput(n: AccessibilityNodeInfo?, depth: Int): Boolean {
        if (n == null || depth > 60) return false
        if (n.isEditable && n.isVisibleToUser) return true
        for (i in 0 until n.childCount) if (hasInput(n.getChild(i), depth + 1)) return true
        return false
    }

    private fun ring(): AccessibilityNodeInfo? {
        val (sw, sh) = screen()
        var c = UsagePath.ring(parts(), sw, sh)?.ref as? AccessibilityNodeInfo
        var d = 0
        while (c != null && !c.isClickable && d < 3) { c = c.parent; d++ }
        return c?.takeIf { it.isClickable && it.isEnabled }
    }

    private fun clickRing(): Boolean = try { ring()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true } catch (_: Exception) { false }

    // ---------------- 自動更新（切り替わりを見せない） ----------------

    private fun plan(delay: Long) { main.removeCallbacks(auto); if (due()) main.postDelayed(auto, delay) }

    private fun due(): Boolean = Build.VERSION.SDK_INT >= 30 && sp.getBoolean("auto2", true) && sp.getInt("fail", 0) < 3 &&
        System.currentTimeMillis() - maxOf(sp.getLong("at", 0L), sp.getLong("at_try", 0L)) >= 5 * 60_000

    private fun keyboard(): Boolean = try {
        svc.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (_: Exception) { false }

    private fun recording(): Boolean = try {
        svc.getSystemService(android.media.AudioManager::class.java).activeRecordingConfigurations.isNotEmpty()
    } catch (_: Exception) { false }

    private fun calm() = !reading && view != null && inClaude() && !typing() && !keyboard() && !recording()

    private fun autoRead() {
        if (!due() || !calm() || Build.VERSION.SDK_INT < 30) return
        val fromSettings = UsageParser.isSettings(screenTexts())
        // 元の画面に確実に戻れる時だけ更新する。チャットを開いていて輪も無い時は、何もしない
        if (ring() == null && !fromSettings && !atHome()) { Diag.log(svc, "usage auto: skip (in chat)"); return }
        try {
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    val bmp = android.graphics.Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    r.hardwareBuffer.close()
                    // 覆えない時は画面を切り替えない
                    if (bmp == null || !calm() || !addCover(bmp)) return
                    reading = true
                    main.postDelayed({
                        try {
                            if (!clickRing()) {
                                if (!fromSettings && !atHome()) { reading = false; removeCover(); return@postDelayed }
                                svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/settings/usage"))
                                .setPackage(ClaudeNavButtons.CLAUDE_PKG)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                            }
                            poll(System.currentTimeMillis() + 3500, fromSettings, true)
                        } catch (e: Throwable) { reading = false; failed("open ${e.message}"); removeCover() }
                    }, 150)
                }
                override fun onFailure(code: Int) { Diag.log(svc, "usage auto: screenshot failed $code") }
            })
        } catch (e: Throwable) { Diag.log(svc, "usage auto ERR ${e.message}") }
    }

    private fun failed(why: String) {
        sp.edit().putInt("fail", sp.getInt("fail", 0) + 1).putLong("at_try", System.currentTimeMillis()).apply()
        Diag.log(svc, "usage auto failed: $why")
    }

    private fun addCover(bmp: android.graphics.Bitmap): Boolean {
        removeCover()
        val (sw, sh) = screen()
        val v = android.widget.ImageView(svc).apply {
            setImageBitmap(bmp); scaleType = android.widget.ImageView.ScaleType.FIT_XY; isClickable = true
        }
        val lp = WindowManager.LayoutParams(sw, sh, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE).apply {
            gravity = Gravity.TOP or Gravity.START
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            windowAnimations = 0
        }
        return try {
            wm.addView(v, lp); cover = v
            main.removeCallbacks(uncover); main.postDelayed(uncover, 7000)   // 何があっても7秒で外す
            true
        } catch (_: Exception) { false }
    }

    private fun removeCover() {
        main.removeCallbacks(uncover)
        cover?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        cover = null
    }

    private fun doneSoon() { if (cover != null) { main.removeCallbacks(uncover); main.postDelayed(uncover, 350) } }

    private fun inClaude() = try { svc.rootInActiveWindow?.packageName?.toString() == ClaudeNavButtons.CLAUDE_PKG } catch (_: Exception) { false }

    private fun typing(): Boolean = try {
        val f = svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        f != null && f.isEditable && !f.isShowingHintText && !f.text.isNullOrBlank()
    } catch (_: Exception) { false }

    private fun poll(until: Long, fromSettings: Boolean, hidden: Boolean) {
        main.postDelayed({
            when {
                readScreen() -> {
                    reading = false; render()
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    if (!fromSettings) main.postDelayed({ leaveSettings() }, 450) else doneSoon()
                }
                System.currentTimeMillis() < until && (view != null || hidden) -> poll(until, fromSettings, hidden)
                hidden -> {
                    reading = false; render(); failed("not found")
                    // 使用状況の画面に居る時だけ戻る
                    if (inClaude() && screenTexts().any { it.trim() == "使用状況" || it.trim() == "Usage" })
                        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    main.postDelayed({ leaveSettings() }, 450)
                }
                else -> { reading = false; render(); Diag.log(svc, "usage screen not found"); manual() }
            }
        }, 120)
    }

    /** 「戻る」1回だと設定画面で止まることがあるので、もう1回戻す。アプリごと閉じた時は開き直す */
    private fun leaveSettings() {
        if (!inClaude() || !UsageParser.isSettings(screenTexts())) { doneSoon(); return }
        Diag.log(svc, "usage: stopped at settings -> back again")
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        main.postDelayed({
            if (!inClaude()) try {
                svc.packageManager.getLaunchIntentForPackage(ClaudeNavButtons.CLAUDE_PKG)?.let { svc.startActivity(it) }
                Diag.log(svc, "usage: reopened Claude")
            } catch (e: Throwable) { Diag.log(svc, "usage reopen ERR ${e.message}") }
            doneSoon()
        }, 600)
    }

    private fun manual() = toast("自動で開けませんでした。Claudeの設定→使用状況 を開くと、数字が更新されます")
}
