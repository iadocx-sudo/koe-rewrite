package jp.himmel.claudebtn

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

/**
 * 止まったユーザー補助を自分で起こし直す仕組み。
 * 自動で起こすには一度だけPCから WRITE_SECURE_SETTINGS を付与しておく必要がある（無ければ設定画面へ案内）。
 */
object Keeper {
    fun me(c: Context) = ComponentName(c, NavService::class.java).flattenToString()

    fun canWrite(c: Context) =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    fun running() = NavService.instance != null

    private fun list(c: Context): MutableList<String> =
        (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').filter { it.isNotBlank() }.toMutableList()

    private const val SITE = "jp.himmel.siteblock/jp.himmel.siteblock.BlockService"

    /** サイトブロックの補助が切れていたらONにする（PCのセキュリティ設定なしで済む）。設定でOFFにできる */
    fun ensureSiteBlock(c: Context): Boolean {
        if (!canWrite(c) || Pause.active(c) || Pause.pending(c)) return false
        if (!c.getSharedPreferences("cb", Context.MODE_PRIVATE).getBoolean("site", true)) return false
        return try {
            c.packageManager.getPackageInfo("jp.himmel.siteblock", 0)
            val l = list(c)
            if (l.none { it.startsWith("jp.himmel.siteblock/") }) {
                l.add(SITE)
                Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, l.joinToString(":"))
                Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                Diag.log(c, "siteblock on")
            }
            true
        } catch (_: Throwable) { false }
    }

    /** 設定から一度外して入れ直す＝システムに再起動させる。done は約1秒後に呼ばれる */
    fun revive(c: Context, done: (() -> Unit)? = null): Boolean {
        if (!canWrite(c)) return false
        val cr = c.contentResolver
        val mine = me(c)
        return try {
            val l = list(c)
            l.removeAll { it.equals(mine, true) || it.startsWith(c.packageName + "/") }
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, l.joinToString(":"))
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    val l2 = list(c)
                    if (l2.none { it.equals(mine, true) }) l2.add(mine)
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, l2.joinToString(":"))
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                } catch (_: Throwable) {}
                Handler(Looper.getMainLooper()).postDelayed({ done?.invoke() }, 900)
            }, 400)
            true
        } catch (_: Throwable) { false }
    }

    /** 15分ごとに生存確認（止まっていれば起こす）。軽い処理なので電池への影響はごく小さい */
    fun schedule(c: Context) = try { schedule0(c) } catch (e: Throwable) { Diag.log(c, "ERR job: " + Diag.trace(e)) }

    private fun schedule0(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(2) == null) js.schedule(
            JobInfo.Builder(2, ComponentName(c, UpdateJob::class.java))
                .setPeriodic(24 * 3600_000L).setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        )
        if (js.getPendingJob(1) != null) return
        js.schedule(
            JobInfo.Builder(1, ComponentName(c, WatchJob::class.java))
                .setPeriodic(15 * 60 * 1000L)
                .setPersisted(true)
                .build()
        )
    }
}

class WatchJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        if (Pause.active(this)) return false          // PayPay利用中は戻さない
        if (Pause.pending(this)) { Pause.end(this); return false }   // 休止の途中で止められていた場合
        Keeper.ensureSiteBlock(this)
        val on = getSharedPreferences("cb", MODE_PRIVATE).getBoolean("on", true)
        if (!on || Keeper.running() || !Keeper.canWrite(this)) return false
        val started = Keeper.revive(this) { jobFinished(p, false) }
        return started
    }

    override fun onStopJob(p: JobParameters?) = false
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        // 起動直後はシステムが自然に立ち上げるので、見回りの予約だけ行う
        Keeper.schedule(c)
        if (Pause.pending(c)) Pause.end(c)
        if (i?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val r = goAsync()
            Handler(Looper.getMainLooper()).postDelayed({
                if (Keeper.running() || !Keeper.revive(c) { r.finish() }) r.finish()
            }, 3000)
        }
    }
}
