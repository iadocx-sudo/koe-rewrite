package jp.himmel.siteblock

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.provider.Settings.Secure.ACCESSIBILITY_ENABLED
import android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES as ENABLED

/** 止まったユーザー補助の自動復帰（PCから WRITE_SECURE_SETTINGS を一度付与しておく） */
object Keeper {
    fun canWrite(c: Context) =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** PayPay利用中（Claudeボタンが補助をまとめてOFFにしている間）は戻さない */
    fun paused(c: Context) =
        Settings.Global.getLong(c.contentResolver, "himmel_a11y_pause_until", 0L) > System.currentTimeMillis()

    fun running() = BlockService.instance != null

    private fun others(c: Context) = (Settings.Secure.getString(c.contentResolver, ENABLED) ?: "")
        .split(':').filter { it.isNotBlank() && !it.startsWith(c.packageName + "/") }

    /** 一度外して入れ直すと、システムが起動し直す。他アプリの設定はそのまま残す */
    fun revive(c: Context, done: () -> Unit = {}): Boolean {
        if (!canWrite(c) || paused(c)) return false
        val cr = c.contentResolver
        val h = Handler(Looper.getMainLooper())
        return try {
            Settings.Secure.putString(cr, ENABLED, others(c).joinToString(":"))
            h.postDelayed({
                try {
                    val me = ComponentName(c, BlockService::class.java).flattenToString()
                    Settings.Secure.putString(cr, ENABLED, (others(c) + me).joinToString(":"))
                    Settings.Secure.putInt(cr, ACCESSIBILITY_ENABLED, 1)
                } catch (_: Exception) {}
                h.postDelayed({ done() }, 1200)
            }, 400)
            true
        } catch (_: Exception) { false }
    }

    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(1) == null) js.schedule(
            JobInfo.Builder(1, ComponentName(c, WatchJob::class.java))
                .setPeriodic(15 * 60_000L).setPersisted(true).build()
        )
        if (js.getPendingJob(2) == null) js.schedule(
            JobInfo.Builder(2, ComponentName(c, UpdateJob::class.java))
                .setPeriodic(24 * 3600_000L).setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        )
        trigger(c)
    }

    const val TRIGGER = 20
    /**
     * 標準カメラが開くと、HyperOSはほかのアプリをまとめて止める（ログに camopt_kill_event）。
     * その時に必ず変わる「画面の書き換え速度」の設定を合図にして、数秒で戻す。合図の予約は、アプリが止められても残る。
     * 無音カメラも同じ合図（3秒後）で戻る。設定の書き換えが重ならないよう、こちらは少し遅らせる。
     */
    fun trigger(c: Context, again: Boolean = false) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (!again && js.getPendingJob(TRIGGER) != null) return
        try {
            val b = JobInfo.Builder(TRIGGER, ComponentName(c, WatchJob::class.java))
                .setTriggerContentUpdateDelay(5000).setTriggerContentMaxDelay(10000)
            for (t in listOf("system", "secure")) for (k in listOf("miui_refresh_rate", "user_refresh_rate"))
                b.addTriggerContentUri(JobInfo.TriggerContentUri(android.net.Uri.parse("content://settings/$t/$k"), 0))
            js.schedule(b.build())
        } catch (_: Exception) {}
    }

    /** 登録画面を離れるたびに見回りを予約する。「最近のアプリ」からスワイプで閉じると、アプリごと止められるため */
    fun soon(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        longArrayOf(4, 12, 35, 95).forEachIndexed { n, s ->
            try {
                js.schedule(JobInfo.Builder(10 + n, ComponentName(c, WatchJob::class.java))
                    .setMinimumLatency(s * 1000).setOverrideDeadline(s * 1000 + 1500).build())
            } catch (_: Exception) {}
        }
    }
}

class WatchJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        val end = {
            if (p?.jobId == Keeper.TRIGGER) Keeper.trigger(applicationContext, true)
            jobFinished(p, false)
        }
        if (Keeper.running() || !Keeper.revive(this, end)) end()
        return true
    }
    override fun onStopJob(p: JobParameters?) = false
}

/** 端末の再起動後と、アプリ更新後 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        Keeper.schedule(c)
        if (i?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val r = goAsync()
            Handler(Looper.getMainLooper()).postDelayed({
                if (Keeper.running() || !Keeper.revive(c) { r.finish() }) r.finish()
            }, 3000)
        }
    }
}
