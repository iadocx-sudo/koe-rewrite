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
import kotlin.concurrent.thread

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
        /**
         * 合図が届いた間隔の上限。少しゆっくり押すと（0.3秒超）、HyperOSは1回目で画面を消すが、それも2回押しとして開く。
         * 「直前に画面が消えていたら開かない」という誤起動対策は、本物の2回押しを弾いたので入れない（12/25）。
         */
        private const val GAP = 600L

        /** 本人がスマホの設定で標準カメラに戻したら、こちらは動かない */
        fun chosen(c: Context) = try { Settings.System.getString(c.contentResolver, KEY) == OURS } catch (_: Exception) { false }
    }

    private var last = 0L
    private var bar: ShotBar? = null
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
        bar?.stop(); bar = ShotBar(this).also { it.start() }
        instance = this
        Log.i(TAG, "POWER ready chosen=${chosen(this)}")
    }

    private fun off() {
        instance = null
        bar?.stop(); bar = null
        try { unregisterReceiver(rx) } catch (_: Exception) {}
    }
    override fun onUnbind(i: Intent?): Boolean { off(); return super.onUnbind(i) }
    override fun onDestroy() { off(); super.onDestroy() }
    /** スクショの表示が出た合図として使うだけ。中身は読まない */
    override fun onAccessibilityEvent(e: AccessibilityEvent?) { bar?.kick() }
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

    private var busy = false

    /**
     * HyperOSは、「最近のアプリ」からスワイプで閉じるとアプリごと止め、補助サービスも戻さない（SwipeUpClean）。
     * 画面を離れるたびに見回りを予約しておく。予約は、アプリが止められても残る。
     */
    fun soon(c: Context) {
        val js = c.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        if (!PowerButton.chosen(c)) return
        longArrayOf(3, 10, 30, 90, 300).forEachIndexed { n, s ->
            try {
                js.schedule(android.app.job.JobInfo.Builder(10 + n, ComponentName(c, WatchJob::class.java))
                    .setMinimumLatency(s * 1000).setOverrideDeadline(s * 1000 + 1500).build())
            } catch (e: Exception) { Log.w(TAG, "soon", e) }
        }
    }

    const val TRIGGER = 20
    /**
     * 標準カメラが開くと、HyperOSはほかのアプリをまとめて止める（ログに camopt_kill_event）。
     * その時に必ず変わる「画面の書き換え速度」の設定を合図にして、数秒で戻す。合図の予約は、アプリが止められても残る。
     */
    fun trigger(c: Context, again: Boolean = false) {
        val js = c.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        if (!PowerButton.chosen(c)) { js.cancel(TRIGGER); return }
        if (!again && js.getPendingJob(TRIGGER) != null) return
        try {
            val b = android.app.job.JobInfo.Builder(TRIGGER, ComponentName(c, WatchJob::class.java))
                .setTriggerContentUpdateDelay(3000).setTriggerContentMaxDelay(8000)
            for (t in listOf("system", "secure")) for (k in listOf("miui_refresh_rate", "user_refresh_rate"))
                b.addTriggerContentUri(android.app.job.JobInfo.TriggerContentUri(android.net.Uri.parse("content://settings/$t/$k"), 0))
            js.schedule(b.build())
        } catch (e: Exception) { Log.w(TAG, "trigger", e) }
    }

    fun check(c: Context, done: () -> Unit = {}) {
        if (busy || PowerButton.instance != null || !PowerButton.chosen(c) || !canWrite(c) || paused(c)) { done(); return }
        val r = c.contentResolver
        fun others() = (Settings.Secure.getString(r, LIST) ?: "").split(':').filter { it.isNotBlank() && !it.startsWith(c.packageName + "/") }
        val h = Handler(Looper.getMainLooper())
        busy = true
        try {
            Settings.Secure.putString(r, LIST, others().joinToString(":"))
            h.postDelayed({
                try {
                    val me = ComponentName(c, PowerButton::class.java).flattenToString()
                    Settings.Secure.putString(r, LIST, (others() + me).joinToString(":"))
                    Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    Log.i(TAG, "POWER revived")
                } catch (e: Exception) { Log.w(TAG, "revive", e) }
                h.postDelayed({ busy = false; done() }, 1500)
            }, 400)
        } catch (e: Exception) { Log.w(TAG, "revive", e); busy = false; done() }
    }
}

/** どんなきっかけで動き出しても（タイル、更新の確認など）、2回押しの見張りが止まっていれば戻す */
class App : android.app.Application(), androidx.camera.core.CameraXConfig.Provider {
    /** 一覧に出てこない超広角（0.6倍）を足した設定で、カメラを使う */
    override fun getCameraXConfig() = Hidden.config(this)

    override fun onCreate() {
        super.onCreate()
        thread { Link.front(this); Link.schedule(this) }
        Handler(Looper.getMainLooper()).postDelayed({ Keeper.trigger(this); Keeper.check(this) }, 2500)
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
        Keeper.check(applicationContext) {
            if (p?.jobId == Keeper.TRIGGER) Keeper.trigger(applicationContext, true)
            jobFinished(p, false)
        }
        return true
    }
    override fun onStopJob(p: android.app.job.JobParameters?) = false
}
