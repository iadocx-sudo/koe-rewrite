package jp.himmel.koerewrite

import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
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
    private const val BASE = "https://github.com/iadocx-sudo/koe-rewrite/releases/download/koe-rewrite-latest/"

    private fun open(name: String) = (URL(BASE + name).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000; useCaches = false
    }

    /** 戻り値：画面に出す結果。通信するので別スレッドから呼ぶ */
    fun run(c: Context): String = try {
        val latest = open("version.txt").inputStream.bufferedReader().use { it.readText().trim().toLong() }
        val mine = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode
        when {
            latest <= mine -> "最新版です"
            !c.packageManager.canRequestPackageInstalls() -> "新しい版があります（自動更新の許可がありません）"
            else -> { install(c); "新しい版に更新中です" }
        }
    } catch (e: Exception) {
        Log.w("KoeRewrite", "update", e)
        "更新を確認できませんでした"
    }

    private fun install(c: Context) {
        val apk = open("koe-rewrite.apk").inputStream.use { it.readBytes() }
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
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("KoeRewrite", "install status=$st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
}

class UpdateJob : JobService() {
    companion object {
        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(android.app.job.JobScheduler::class.java) ?: return
                if (js.getPendingJob(2) != null) return
                js.schedule(android.app.job.JobInfo.Builder(2, android.content.ComponentName(c, UpdateJob::class.java))
                    .setPeriodic(6 * 3600_000L).setPersisted(true)
                    .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY).build())
            } catch (e: Throwable) { Log.w("KoeRewrite", "schedule", e) }
        }
    }

    override fun onStartJob(p: JobParameters?): Boolean {
        // 入力中に入れ替わらないよう、画面が消えている時だけ更新する。点いていれば後でやり直す
        if (getSystemService(android.os.PowerManager::class.java).isInteractive) { thread { jobFinished(p, true) }; return true }
        thread { Updater.run(applicationContext); jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters?) = false
}
