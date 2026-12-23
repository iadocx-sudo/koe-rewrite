package jp.himmel.silentcamera

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** 1日1回、GitHubに新しい版があれば自分で入れ替える（署名が違うものはAndroidが拒否する） */
object Updater {
    private const val BASE = "https://github.com/iadocx-sudo/koe-rewrite/releases/download/silent-camera-latest/"

    private fun open(name: String) = (URL(BASE + name).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000; useCaches = false
    }

    /** 通信するので別スレッドから呼ぶ。auto=trueなら、カメラを使っている間は入れ替えない */
    fun run(c: Context, auto: Boolean): String = try {
        val latest = open("version.txt").inputStream.bufferedReader().use { it.readText().trim().toLong() }
        val mine = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode
        when {
            latest <= mine -> "最新版です（v$mine）"
            !c.packageManager.canRequestPackageInstalls() -> "新しい版があります。メニューの「自動更新を許可」をオンにしてください"
            auto && MainActivity.visible -> "使用中のため見送り"
            else -> { install(c, auto); "新しい版に更新中です" }
        }
    } catch (e: Exception) {
        Log.w(TAG, "update", e)
        "更新を確認できませんでした"
    }

    private fun install(c: Context, auto: Boolean) {
        val apk = open("silent-camera.apk").inputStream.use { it.readBytes() }
        if (auto && MainActivity.visible) return
        val pi = c.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        pi.openSession(id).use { s ->
            s.openWrite("apk", 0, apk.size.toLong()).use { it.write(apk); s.fsync(it) }
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            s.commit(
                PendingIntent.getBroadcast(
                    c, id, Intent(c, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable
                ).intentSender
            )
        }
    }

    fun schedule(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(1) == null) js.schedule(
            JobInfo.Builder(1, ComponentName(c, UpdateJob::class.java))
                .setPeriodic(24 * 3600_000L).setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()
        )
        // 電源ボタン2回押しを使っているときだけ、止まっていないか15分ごとに見る
        if (!PowerButton.chosen(c)) js.cancel(2)
        else if (js.getPendingJob(2) == null) js.schedule(
            JobInfo.Builder(2, ComponentName(c, WatchJob::class.java)).setPeriodic(15 * 60_000L).setPersisted(true).build()
        )
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "install status=$st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
}

class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        thread { Log.i(TAG, "job: " + Updater.run(applicationContext, true)); jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters?) = false
}
