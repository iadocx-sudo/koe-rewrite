package jp.himmel.siteblock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class BlockService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastHit = 0L
    private val check = Runnable { runCheck() }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val p = e?.packageName?.toString() ?: return
        if (!p.startsWith("com.opera")) return
        handler.removeCallbacks(check)
        handler.postDelayed(check, 200)
    }

    override fun onInterrupt() {}

    private fun runCheck() {
        val list = Prefs.load(this)
        if (list.isEmpty()) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString()?.startsWith("com.opera") != true) return
        val host = findHost(root) ?: return
        val hit = Sites.match(host, list) ?: return
        val now = SystemClock.uptimeMillis()
        if (now - lastHit < 1500) return
        lastHit = now
        // ページを戻してから、ブロック画面を前面に出す
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("site", hit)
            )
        }, 150)
    }

    /** Operaのアドレスバーから表示中のドメインを取り出す（入力中は無視） */
    private fun findHost(root: AccessibilityNodeInfo): String? {
        var fallback: String? = null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var n = 0
        while (stack.isNotEmpty() && n < 800) {
            val node = stack.removeLast()
            n++
            val cls = node.className?.toString() ?: ""
            if (cls == "android.webkit.WebView") continue // ページ本文は見ない
            val id = node.viewIdResourceName?.lowercase() ?: ""
            val txt = node.text?.toString()
            if (txt != null && !node.isFocused) {
                if (id.contains("url") || id.contains("address") || id.contains("omnibox")) {
                    Sites.normalize(txt)?.let { return it }
                } else if (fallback == null && cls.endsWith("EditText")) {
                    fallback = Sites.normalize(txt)
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { stack.add(it) }
        }
        return fallback
    }
}
