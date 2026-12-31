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

    private var badge: UsageBadge? = null
    private var mic: MicGuard? = null

    private fun refresh() {
        val n = nav ?: return
        try {
            n.update()
            val b = badge ?: UsageBadge(this).also { badge = it }
            if (n.isShowing) b.show() else b.hide()
            setWatchAll(n.isShowing)
            mic?.front(n.isShowing)
        } catch (e: Throwable) { Diag.log(this, "ERR refresh: " + Diag.trace(e)) }
    }

    /** false = Claudeのイベントだけ（省電力待機） / true = 全アプリ（離脱検知用） */
    private fun setWatchAll(all: Boolean) {
        if (all == watchingAll) return
        val info = serviceInfo ?: return
        // 表示中はキーボードの開閉も知る（使用率の自動更新のきっかけ）
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            (if (all) AccessibilityEvent.TYPE_WINDOWS_CHANGED else 0)
        info.packageNames = if (all) null else arrayOf(ClaudeNavButtons.CLAUDE_PKG, Pause.PAYPAY)
        info.notificationTimeout = 150
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = info
        watchingAll = all
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == Intent.ACTION_SCREEN_OFF) { nav?.hide(); badge?.hide(); mic?.stopNow(); setWatchAll(false) } else kick()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Diag.log(this, "service connected")
        step("keepAlive") { startKeepAlive() }
        step("schedule") { Keeper.schedule(this) }
        step("buttons") { nav = ClaudeNavButtons(this).also { n -> n.logger = { m -> Diag.log(this, m) }; n.enabled = getSharedPreferences("cb", MODE_PRIVATE).getBoolean("on", true) } }
        step("mic") { mic = MicGuard.create(this) }
        step("receiver") {
            registerReceiver(screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
            })
        }
        kick()
    }

    private inline fun step(name: String, f: () -> Unit) {
        try { f() } catch (e: Throwable) { Diag.log(this, "ERR $name: " + Diag.trace(e)) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Diag.log(this, "service unbound")
        return super.onUnbind(intent)
    }

    fun setOn(on: Boolean) {
        getSharedPreferences("cb", MODE_PRIVATE).edit().putBoolean("on", on).apply()
        main.post { nav?.enabled = on; refresh() }
    }

    private fun kick() {
        main.removeCallbacks(upd); main.postDelayed(upd, 120)
        main.removeCallbacks(updLate); main.postDelayed(updLate, 700)
    }

    /** 常駐扱いにして、Xiaomiに止められにくくする（通知はOFFでも効果あり） */
    private fun startKeepAlive() {
        try {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel(
                "keep", "常駐", android.app.NotificationManager.IMPORTANCE_MIN))
            val n = android.app.Notification.Builder(this, "keep")
                .setSmallIcon(R.drawable.ic_fg)
                .setContentTitle("Claudeボタン 待機中")
                .setOngoing(true)
                .build()
            if (android.os.Build.VERSION.SDK_INT >= 34)
                startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(1, n)
        } catch (_: Throwable) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName == Pause.PAYPAY && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            nav?.hide(); badge?.hide(); mic?.stopNow()
            if (Keeper.canWrite(this) && !Pause.pending(this)) {
                try {
                    startActivity(Intent(this, PayPayActivity::class.java).putExtra(PayPayActivity.EXTRA_OVER, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                } catch (e: Throwable) { Diag.log(this, "ERR over: " + Diag.trace(e)) }
                // 上の画面が出せなかった場合でもOFFにはする
                main.postDelayed({ if (!Pause.pending(this)) Pause.begin(this) }, 600)
                return
            }
            if (Pause.begin(this)) return
        }
        if (event != null) try { kick() } catch (e: Throwable) { Diag.log(this, "ERR event: " + Diag.trace(e)) }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        Diag.log(this, "service destroyed")
        try { unregisterReceiver(screen) } catch (_: Exception) {}
        nav?.hide()
        badge?.hide()
        mic?.stopNow()
        instance = null
        super.onDestroy()
    }
}
