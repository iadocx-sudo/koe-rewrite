package jp.himmel.claudebtn

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/**
 * Claudeアプリ表示中だけナビバー左右にボタンを出す。定期処理なし。
 * 待機中は「Claudeアプリの画面切替」以外のイベントを一切受け取らない（＝Claudeを開いた時だけ起きる）。
 * 表示中だけ全アプリの画面切替を受け取り、Claudeから離れたら消して再び眠る。
 */
class NavService : AccessibilityService() {

    companion object {
        @Volatile var instance: NavService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var nav: ClaudeNavButtons? = null
    private val upd = Runnable { refresh() }
    private val updLate = Runnable { refresh() }
    private var watchingAll = false

    private fun refresh() {
        val n = nav ?: return
        n.update()
        setWatchAll(n.isShowing)
    }

    /** false = Claudeのイベントだけ（省電力待機） / true = 全アプリ（離脱検知用） */
    private fun setWatchAll(all: Boolean) {
        if (all == watchingAll) return
        val info = serviceInfo ?: return
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        info.packageNames = if (all) null else arrayOf(ClaudeNavButtons.CLAUDE_PKG)
        info.notificationTimeout = 150
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = info
        watchingAll = all
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) { nav?.hide(); setWatchAll(false) } else kick()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        nav = ClaudeNavButtons(this).also { it.enabled = getSharedPreferences("cb", MODE_PRIVATE).getBoolean("on", true) }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        })
        kick()
    }

    fun setOn(on: Boolean) {
        getSharedPreferences("cb", MODE_PRIVATE).edit().putBoolean("on", on).apply()
        main.post { nav?.enabled = on; refresh() }
    }

    private fun kick() {
        main.removeCallbacks(upd); main.postDelayed(upd, 120)
        main.removeCallbacks(updLate); main.postDelayed(updLate, 700)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { if (event != null) kick() }

    override fun onInterrupt() {}

    override fun onDestroy() {
        try { unregisterReceiver(screen) } catch (_: Exception) {}
        nav?.hide()
        instance = null
        super.onDestroy()
    }
}
