package jp.himmel.koerewrite

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * 1) Reads visible text of the app behind the keyboard, only when the IME asks.
 * 2) Shows a floating mic bubble while another keyboard (Gboard) is open;
 *    tapping it switches directly to こえリライト.
 */
class ScreenTextService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenTextService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var bubble: View? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private lateinit var prefs: Prefs
    private var kbTop = 0
    private val updater = Runnable { updateBubble() }
    private var nav: ClaudeNavButtons? = null

    /** 単独アプリ「Claudeボタン」が動いていれば、二重表示を避けてこちらは出さない */
    private fun navAllowed(): Boolean {
        if (!::prefs.isInitialized || !prefs.claudeNav) return false
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return !on.contains("jp.himmel.claudebtn/")
    }

    fun refreshNav() {
        main.post { nav?.enabled = navAllowed() }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        wm = getSystemService(WindowManager::class.java)
        nav = ClaudeNavButtons(this).also { it.enabled = navAllowed() }
        startKeepAlive()
        UpdateJob.schedule(this)
        try {
            registerReceiver(screenRx, android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_SCREEN_OFF)
                addAction(android.content.Intent.ACTION_SCREEN_ON)
            })
        } catch (_: Throwable) {}
        main.removeCallbacks(poller)
        main.post(poller)
    }

    /** Screen off: stop all checks. Screen on: resume. */
    private val screenRx = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: android.content.Intent?) {
            if (i?.action == android.content.Intent.ACTION_SCREEN_OFF) {
                main.removeCallbacks(poller)
                main.removeCallbacks(updater)
                main.removeCallbacks(updaterLate1)
                main.removeCallbacks(updaterLate2)
                hideBubble()
            } else {
                main.removeCallbacks(poller)
                main.post(poller)
            }
        }
    }

    /** Checks every second whether a keyboard is showing, so the button never depends on a missed event. */
    private val poller = object : Runnable {
        override fun run() {
            val pm = try { getSystemService(android.os.PowerManager::class.java) } catch (_: Throwable) { null }
            if (pm != null && !pm.isInteractive) return   // screen off: stop until SCREEN_ON
            try { updateBubble() } catch (_: Throwable) {}
            if (!prefs.floatButton) return   // button OFF: nothing to check until it is switched ON
            main.postDelayed(this, if (bubble != null) 1000L else 3000L)
        }
    }

    /** Foreground notification so the system (esp. Xiaomi) is less likely to kill the process. */
    private fun startKeepAlive() {
        try {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel(
                "keep", "常駐（✨ボタン）", android.app.NotificationManager.IMPORTANCE_MIN))
            val n = android.app.Notification.Builder(this, "keep")
                .setSmallIcon(R.drawable.ic_fg)
                .setContentTitle("こえリライト 待機中")
                .setContentText("キーボード表示時に✨ボタンを出します")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(1, n)
            }
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        main.removeCallbacks(poller)
        try { unregisterReceiver(screenRx) } catch (_: Throwable) {}
        hideBubble()
        nav?.hide()
        instance = null
        super.onDestroy()
    }

    private val updaterLate1 = Runnable { updateBubble() }
    private val updaterLate2 = Runnable { updateBubble() }

    private val navUpd = Runnable { nav?.let { it.enabled = navAllowed(); it.update() } }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            main.removeCallbacks(navUpd)
            main.postDelayed(navUpd, 150)
        }
        main.removeCallbacks(updater)
        main.postDelayed(updater, 120)
        main.removeCallbacks(updaterLate1)
        main.postDelayed(updaterLate1, 700)
    }

    override fun onInterrupt() {}

    // ---------------- floating bubble ----------------

    fun refreshBubble() {
        main.removeCallbacks(updater)
        main.post {
            hideBubble()   // rebuilt so that a changed tap / long-press setting shows at once
            main.removeCallbacks(poller)
            poller.run()
        }
    }

    private fun ourImeId(): String? {
        val imm = getSystemService(InputMethodManager::class.java) ?: return null
        return imm.enabledInputMethodList.firstOrNull { it.packageName == packageName }?.id
    }

    private fun updateBubble() {
        if (!::prefs.isInitialized || !prefs.floatButton) { hideBubble(); return }
        val wins = try { windows } catch (e: Exception) { emptyList<AccessibilityWindowInfo>() }
        val ime = wins.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (ime == null) { hideBubble(); return }
        val cur = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        if (cur.startsWith(packageName)) { hideBubble(); return }
        val r = Rect()
        ime.getBoundsInScreen(r)
        if (r.height() < dp(80)) { hideBubble(); return }
        kbTop = r.top
        if (bubble == null) Gemini.prewarm(prefs.apiKey)
        showBubble()
    }

    private fun bubbleW() = dp(58)
    private fun bubbleH() = dp(86)

    private fun positionLp(lp: WindowManager.LayoutParams) {
        val screenW = resources.displayMetrics.widthPixels
        val right = if (prefs.bubbleRight >= 0) prefs.bubbleRight else dp(10)
        val above = if (prefs.bubbleAbove >= 0) prefs.bubbleAbove else dp(70)
        lp.x = (screenW - right - bubbleW()).coerceIn(0, screenW - bubbleW())
        lp.y = (kbTop - above - bubbleH()).coerceAtLeast(0)
    }

    private fun idleLabel() = if (prefs.tapRewrite) "✨" else "🎤"
    private fun rewriteGesture() = if (prefs.tapRewrite) "タップ" else "長押し"
    private fun runAction(tap: Boolean) { if (tap == prefs.tapRewrite) onBubbleTap() else switchToVoice() }

    private var dragging = false

    /** One button: big icon = tap action, small strip = long-press action (chosen in the settings). */
    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val w = wm ?: return
        val existing = bubble
        val lp0 = bubbleLp
        if (existing != null && lp0 != null) {
            if (dragging) return
            val ox = lp0.x; val oy = lp0.y
            positionLp(lp0)
            if (lp0.x == ox && lp0.y == oy) return   // nothing moved: no redraw
            try { w.updateViewLayout(existing, lp0) } catch (_: Exception) {}
            return
        }
        val lp = WindowManager.LayoutParams(
            bubbleW(), bubbleH(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        positionLp(lp)

        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor(if (busy) "#BDBDBD" else "#FA8072"))
                setStroke(dp(2), Color.WHITE)
            }
        }
        val rw = TextView(this).apply {
            text = if (busy) "…" else idleLabel()
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        val div = View(this).apply { setBackgroundColor(Color.parseColor("#CCFFFFFF")) }
        val hint = TextView(this).apply {
            text = if (prefs.tapRewrite) "長押し🎤" else "長押し✨"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        box.addView(rw, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(div, android.widget.LinearLayout.LayoutParams(-1, dp(1)).apply { leftMargin = dp(8); rightMargin = dp(8) })
        box.addView(hint, android.widget.LinearLayout.LayoutParams(-1, dp(28)))

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
        var moved = false; var longFired = false
        val longPress = Runnable {
            if (!moved) {
                longFired = true
                box.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                box.alpha = 1f
                dragging = false
                runAction(tap = false)
            }
        }
        box.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                    moved = false; longFired = false; dragging = true
                    box.alpha = 0.7f
                    main.postDelayed(longPress, 450)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!moved && (abs(dx) > dp(10) || abs(dy) > dp(10))) {
                        moved = true
                        main.removeCallbacks(longPress)
                    }
                    if (moved && !longFired) {
                        lp.x = (startX + dx).toInt()
                        lp.y = (startY + dy).toInt().coerceAtLeast(0)
                        try { w.updateViewLayout(box, lp) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    box.alpha = 1f
                    dragging = false
                    if (longFired) {
                        // already handled
                    } else if (moved) {
                        val screenW = resources.displayMetrics.widthPixels
                        prefs.bubbleRight = (screenW - lp.x - bubbleW()).coerceAtLeast(0)
                        prefs.bubbleAbove = (kbTop - lp.y - bubbleH()).coerceAtLeast(0)
                    } else runAction(tap = true)
                    true
                }
                MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(longPress); box.alpha = 1f; dragging = false; true }
                else -> false
            }
        }
        try {
            w.addView(box, lp)
            bubble = box
            bubbleLp = lp
            rewriteBtn = rw
        } catch (e: Exception) {
            bubble = null
            bubbleLp = null
        }
    }

    private fun hideBubble() {
        val v = bubble ?: return
        dragging = false
        bubble = null
        bubbleLp = null
        rewriteBtn = null
        try { wm?.removeView(v) } catch (_: Exception) {}
    }

    // ---- rewrite the whole input field in place ----

    private var busy = false
    private var undoOriginal: String? = null
    private var undoRewritten: String? = null
    private var undoUntil = 0L

    private var rewriteBtn: TextView? = null

    private fun setBubbleLook(label: String, color: String) {
        val v = rewriteBtn ?: return
        v.text = label
        (bubble?.background as? GradientDrawable)?.setColor(Color.parseColor(color))
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val n = try { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
        return if (n != null && n.isEditable) n else null
    }

    private fun fieldText(n: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= 26 && n.isShowingHintText) return ""
        return n.text?.toString() ?: ""
    }

    private fun setFieldText(n: AccessibilityNodeInfo, text: String): Boolean {
        val b = android.os.Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
        if (ok) {
            val sel = android.os.Bundle()
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        }
        return ok
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun onBubbleTap() {
        if (busy) return
        val node = focusedEditable()
        val text = node?.let { fieldText(it) }.orEmpty()
        if (node == null || text.isBlank()) {
            toast("入力欄に文章がある状態で${rewriteGesture()}するとAIリライトします")
            return
        }
        // undo within 15s
        val now = System.currentTimeMillis()
        if (undoOriginal != null && now < undoUntil && text == undoRewritten) {
            setFieldText(node, undoOriginal!!)
            undoOriginal = null
            toast("元に戻しました")
            return
        }
        if (prefs.apiKey.isBlank()) { toast("こえリライトの設定でAPIキーを登録してください"); return }

        busy = true
        setBubbleLook("…", "#BDBDBD")
        val screen = if (prefs.useScreen) try { captureText(2500) } catch (e: Exception) { null } else null
        val apiKey = prefs.apiKey
        val model = prefs.model
        val extra = prefs.extraRule
        val t0 = System.currentTimeMillis()
        Thread {
            val result = try {
                Result.success(Gemini.rewriteText(apiKey, model, text, screen, extra))
            } catch (e: Throwable) { Result.failure(e) }
            main.post {
                busy = false
                setBubbleLook(idleLabel(), "#FA8072")
                result.onSuccess { out ->
                    val target = focusedEditable() ?: node
                    if (setFieldText(target, out)) {
                        undoOriginal = text
                        undoRewritten = out
                        undoUntil = System.currentTimeMillis() + 15000
                        prefs.lastError = ""
                        toast("リライトしました（${(System.currentTimeMillis() - t0) / 1000}秒）。15秒以内にもう一度${rewriteGesture()}で元に戻す")
                    } else {
                        val cm = getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("rewrite", out))
                        toast("この欄には直接入れられないため、コピーしました。貼り付けてください")
                    }
                }
                result.onFailure {
                    prefs.lastError = it.message ?: it.javaClass.simpleName
                    toast("失敗: ${it.message}")
                }
            }
        }.start()
    }

    /** switch to the voice keyboard */
    private fun switchToVoice() {
        val id = ourImeId()
        if (id == null) {
            toast("こえリライトのキーボードを有効にしてください")
            return
        }
        // remember the current keyboard (Gboard) so we can return to it exactly
        val cur = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        if (cur.isNotEmpty() && !cur.startsWith(packageName)) prefs.prevIme = cur
        var ok = false
        if (Build.VERSION.SDK_INT >= 30) {
            ok = try { softKeyboardController.switchToInputMethod(id) } catch (e: Exception) { false }
        }
        if (ok) hideBubble()
        else try { getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() } catch (_: Exception) {}
    }

    /** Return to the previous keyboard from outside the IME (used as a fallback). */
    fun switchBack(): Boolean {
        val id = prefs.prevIme
        if (id.isEmpty() || Build.VERSION.SDK_INT < 30) return false
        return try { softKeyboardController.switchToInputMethod(id) } catch (e: Exception) { false }
    }

    /** Replace the last occurrence of raw with out in the focused field (used after the IME is gone). */
    fun replaceInField(raw: String, out: String): Boolean {
        val n = focusedEditable() ?: return false
        val t = fieldText(n)
        val i = t.lastIndexOf(raw)
        if (i < 0) return false
        val nt = t.substring(0, i) + out + t.substring(i + raw.length)
        return setFieldText(n, nt)
    }

    // ---------------- screenshot ----------------

    /** Takes a screenshot (Android 11+), returns JPEG bytes (width <= 720) or null. Callback on main thread. */
    fun takeShot(cb: (ByteArray?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { cb(null); return }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    Thread {
                        val bytes = try {
                            val hb = result.hardwareBuffer
                            val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                            val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hb.close()
                            if (sw == null) null else {
                                val scaled = if (sw.width > 720)
                                    Bitmap.createScaledBitmap(sw, 720, (sw.height * 720f / sw.width).toInt(), true)
                                else sw
                                val out = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
                                out.toByteArray()
                            }
                        } catch (e: Throwable) { null }
                        main.post { cb(bytes) }
                    }.start()
                }

                override fun onFailure(errorCode: Int) {
                    main.post { cb(null) }
                }
            })
        } catch (e: Throwable) {
            cb(null)
        }
    }

    // ---------------- send button ----------------

    /** Finds the app's send button (label 送信 / Send) and clicks it. */
    fun clickSend(): Boolean {
        val root = findAppRoot() ?: return false
        var best: AccessibilityNodeInfo? = null
        var bestBottom = -1
        val rect = Rect()
        walk(root, 0) { n ->
            if (!n.isVisibleToUser || n.isEditable) return@walk
            val label = ((n.contentDescription ?: "").toString() + " " + (n.text ?: "").toString()).trim()
            if (label.isEmpty() || label.length > 20) return@walk
            val l = label.lowercase()
            val ng = listOf("取消", "取り消", "予約", "済", "履歴", "先", "unsend", "cancel", "feedback", "フィードバック")
            val hit = (l.contains("送信") || l == "send" || l.startsWith("send ") || l.contains("send message")) &&
                ng.none { l.contains(it) }
            if (!hit) return@walk
            var c: AccessibilityNodeInfo? = n
            var d = 0
            while (c != null && !c.isClickable && d < 3) { c = c.parent; d++ }
            if (c == null || !c.isClickable || !c.isEnabled) return@walk
            c.getBoundsInScreen(rect)
            if (rect.bottom > bestBottom) { bestBottom = rect.bottom; best = c }
        }
        return best?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    // ---------------- screen text ----------------

    fun captureText(maxChars: Int = 4000): String? {
        val root = findAppRoot() ?: return null
        val width = resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val lines = ArrayList<String>()
        val rect = Rect()
        walk(root, 0) { node ->
            if (node.isEditable) return@walk
            if (!node.isVisibleToUser) return@walk
            val t = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
            if (t.isEmpty() || t.length > 1500) return@walk
            node.getBoundsInScreen(rect)
            val cx = rect.centerX().toFloat() / width
            val side = when {
                rect.width() > width * 0.8f -> "[中]"
                cx < 0.45f -> "[左]"
                cx > 0.55f -> "[右]"
                else -> "[中]"
            }
            val line = "$side $t"
            if (lines.isEmpty() || lines.last() != line) lines.add(line)
        }
        if (lines.isEmpty()) return null
        val sb = StringBuilder()
        for (i in lines.indices.reversed()) {
            if (sb.length + lines[i].length + 1 > maxChars) break
            sb.insert(0, lines[i] + "\n")
        }
        return sb.toString().trim()
    }

    private fun findAppRoot(): AccessibilityNodeInfo? {
        val wins = try { windows } catch (e: Exception) { emptyList<AccessibilityWindowInfo>() }
        val apps = wins.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val target = apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused } ?: apps.firstOrNull()
        return target?.root ?: try { rootInActiveWindow } catch (e: Exception) { null }
    }

    private fun walk(node: AccessibilityNodeInfo?, depth: Int, visit: (AccessibilityNodeInfo) -> Unit) {
        if (node == null || depth > 60) return
        visit(node)
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), depth + 1, visit)
        }
    }
}
