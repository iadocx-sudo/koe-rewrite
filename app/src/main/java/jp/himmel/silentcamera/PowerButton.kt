package jp.himmel.silentcamera

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * 電源ボタン2回押しで無音カメラを開く（HyperOS用）。
 * ・HyperOSの2回押しは標準カメラに固定。Android標準の2回押し判定は、本物のボタンを対象外にしている
 *   （handleKeyGesture が deviceId==-1 のときだけ動く）。どちらも使えない。
 * ・そこで、ボタンを離すたびに端末が流す合図（KEYCODE_POWER_UP）を数える。
 * ・HyperOS側の2回押しは、何も起きない値（google_pay）にしておく。none にすると、1回目で画面が消えてしまう。
 * ユーザー補助は、合図を受け取り続けることと、画面を開くことのためだけに使う。画面の内容は読まない。
 */
class PowerButton : AccessibilityService() {
    companion object {
        @Volatile var instance: PowerButton? = null
        const val KEY = "double_click_power_key"
        const val OURS = "google_pay"
        const val UP = "android.intent.action.KEYCODE_POWER_UP"
        private const val GAP = 500L

        /** 本人がスマホの設定で標準カメラに戻したら、こちらは動かない */
        fun chosen(c: Context) = try { Settings.System.getString(c.contentResolver, KEY) == OURS } catch (_: Exception) { false }
    }

    private var last = 0L
    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = SystemClock.elapsedRealtime()
            val gap = now - last
            if (gap > GAP) { last = now; return }
            last = 0
            if (!chosen(c)) return
            Log.i(TAG, "POWER x2 gap=$gap")
            try {
                startActivity(Intent(this@PowerButton, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { Log.w(TAG, "power", e) }
        }
    }

    override fun onServiceConnected() {
        val f = IntentFilter(UP).apply { priority = IntentFilter.SYSTEM_HIGH_PRIORITY }
        try { unregisterReceiver(rx) } catch (_: Exception) {}
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_EXPORTED) else registerReceiver(rx, f)
        instance = this
        Log.i(TAG, "POWER ready chosen=${chosen(this)}")
    }

    private fun off() { instance = null; try { unregisterReceiver(rx) } catch (_: Exception) {} }
    override fun onUnbind(i: Intent?): Boolean { off(); return super.onUnbind(i) }
    override fun onDestroy() { off(); super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}

/** 更新後や端末に止められたときの自動復帰（PCから WRITE_SECURE_SETTINGS を一度付与しておく） */
object Keeper {
    private const val LIST = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private fun canWrite(c: Context) =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
    /** PayPay利用中（Claudeボタンが補助をまとめてOFFにしている間）は戻さない */
    private fun paused(c: Context) =
        Settings.Global.getLong(c.contentResolver, "himmel_a11y_pause_until", 0L) > System.currentTimeMillis()

    fun check(c: Context, done: () -> Unit = {}) {
        if (PowerButton.instance != null || !PowerButton.chosen(c) || !canWrite(c) || paused(c)) { done(); return }
        val r = c.contentResolver
        fun others() = (Settings.Secure.getString(r, LIST) ?: "").split(':').filter { it.isNotBlank() && !it.startsWith(c.packageName + "/") }
        val h = Handler(Looper.getMainLooper())
        try {
            Settings.Secure.putString(r, LIST, others().joinToString(":"))
            h.postDelayed({
                try {
                    val me = ComponentName(c, PowerButton::class.java).flattenToString()
                    Settings.Secure.putString(r, LIST, (others() + me).joinToString(":"))
                    Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    Log.i(TAG, "POWER revived")
                } catch (e: Exception) { Log.w(TAG, "revive", e) }
                h.postDelayed({ done() }, 1500)
            }, 400)
        } catch (e: Exception) { Log.w(TAG, "revive", e); done() }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        Updater.schedule(c)
        val r = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({ Keeper.check(c.applicationContext) { r.finish() } }, 4000)
    }
}

class WatchJob : android.app.job.JobService() {
    override fun onStartJob(p: android.app.job.JobParameters?): Boolean {
        Keeper.check(applicationContext) { jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: android.app.job.JobParameters?) = false
}
