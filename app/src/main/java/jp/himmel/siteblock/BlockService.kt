package jp.himmel.siteblock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Operaからの通知だけを受け取り（accessibility.xml の packageNames）、アドレス欄が登録サイトなら覆って戻す。
 * Operaを使っていない間は呼ばれないので、何も処理しない。
 */
class BlockService : AccessibilityService() {
    companion object {
        const val TAG = "SiteBlock"
        @Volatile var instance: BlockService? = null
        private val BAR_IDS = setOf(
            "url_field", "url_bar", "url_text", "address_bar", "address_field", "omnibar", "omnibox", "location_bar"
        )
        fun isOpera(p: CharSequence?) = p?.startsWith("com.opera.") == true
    }

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var barId: String? = null
    private var overlay: View? = null
    private var shownAt = 0L
    private var gone = 0

    override fun onServiceConnected() {
        instance = this
        Keeper.schedule(this)
        Log.i(TAG, "connected")
        request(300)
    }

    override fun onDestroy() {
        hide()
        handler.removeCallbacksAndMessages(null)
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (!isOpera(e?.packageName)) return
        request(if (e?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 80 else 300)
    }

    /** まとめて判定。待ち時間は延長しない（動画などで通知が続いても必ず判定する） */
    private fun request(delay: Long) {
        if (pending || overlay != null) return
        pending = true
        handler.postDelayed({ pending = false; check() }, delay)
    }

    private fun check() {
        if (overlay != null) return
        val hit = currentHit() ?: return
        Log.i(TAG, "BLOCK $hit")
        show(hit)
        goBack(2)
    }

    private fun currentHit(): String? {
        val root = operaRoot() ?: return null
        val host = findHost(root) ?: return null
        return Sites.match(host, Prefs.load(this))
    }

    private fun operaRoot(): AccessibilityNodeInfo? {
        rootInActiveWindow?.let { if (isOpera(it.packageName)) return it }
        return try {
            windows.firstNotNullOfOrNull { w -> w.root?.takeIf { isOpera(it.packageName) } }
        } catch (_: Exception) { null }
    }

    /** 登録サイトのページから抜けるまで「戻る」を行う */
    private fun goBack(left: Int) {
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            if (overlay != null && left > 1 && currentHit() != null) goBack(left - 1)
        }, 1000)
    }

    // ---- アドレス欄の読み取り ----

    private fun findHost(root: AccessibilityNodeInfo): String? {
        barId?.let { id ->
            root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { return read(it) }
        }
        var edit: AccessibilityNodeInfo? = null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var n = 0
        while (stack.isNotEmpty() && n++ < 600) {
            val node = stack.removeLast()
            val cls = node.className?.toString() ?: ""
            if (cls == "android.webkit.WebView") continue // ページ本文は見ない
            val id = node.viewIdResourceName
            if (id != null && id.substringAfterLast('/').lowercase() in BAR_IDS && !node.text.isNullOrEmpty()) {
                barId = id
                return read(node)
            }
            if (edit == null && cls.endsWith("EditText")) edit = node
            for (i in 0 until node.childCount) node.getChild(i)?.let { stack.add(it) }
        }
        return edit?.let { read(it) }
    }

    /** 入力中（フォーカスあり）は判定しない */
    private fun read(n: AccessibilityNodeInfo): String? =
        if (n.isFocused) null else n.text?.toString()?.let { Sites.host(it) }

    // ---- ブロック画面 ----

    private fun show(site: String) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setPadding(dp(28), 0, dp(28), 0)
            isClickable = true
        }
        box.addView(TextView(this).apply {
            text = "このサイトは見れません"; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = site; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FFCDD2")); setPadding(0, dp(12), 0, dp(36))
        })
        fun button(label: String, f: () -> Unit) = box.addView(Button(this).apply {
            text = label; textSize = 16f; isAllCaps = false
            setOnClickListener { f() }
        }, LinearLayout.LayoutParams(dp(240), dp(56)).apply { bottomMargin = dp(12) })
        button("Operaに戻る") { backToOpera() }
        button("ホーム画面へ") { performGlobalAction(GLOBAL_ACTION_HOME); hide() }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        try {
            getSystemService(WindowManager::class.java).addView(box, lp)
        } catch (e: Exception) {
            Log.e(TAG, "overlay", e)
            return
        }
        overlay = box
        shownAt = SystemClock.uptimeMillis()
        gone = 0
        handler.postDelayed(watch, 500)
    }

    /** Operaが前面から消えたら、ブロック画面も片付ける（表示中だけ動く） */
    private val watch = object : Runnable {
        override fun run() {
            if (overlay == null) return
            gone = if (operaRoot() == null) gone + 1 else 0
            if (gone >= 2 && SystemClock.uptimeMillis() - shownAt > 2500) { hide(); return }
            handler.postDelayed(this, 500)
        }
    }

    /** まだ登録サイトのままなら、別タブでGoogleを開いて抜ける */
    private fun backToOpera() {
        val root = operaRoot()
        if (root != null && currentHit() != null) {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/"))
                        .setPackage(root.packageName.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) { Log.e(TAG, "open", e) }
            handler.postDelayed({ hide(); request(700) }, 900)
        } else {
            hide()
            request(300)
        }
    }

    private fun hide() {
        handler.removeCallbacks(watch)
        overlay?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }
        overlay = null
    }
}
