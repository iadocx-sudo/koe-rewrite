package jp.himmel.claudebtn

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
    const val BASE = "https://github.com/iadocx-sudo/koe-rewrite/releases/download/claude-button-latest/"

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
        Log.w("ClaudeBtn", "update", e)
        "更新を確認できませんでした"
    }

    private fun install(c: Context) {
        val apk = open("claude-button.apk").inputStream.use { it.readBytes() }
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
        Log.i("ClaudeBtn", "install status=$st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        c.getSharedPreferences("upd", Context.MODE_PRIVATE).edit().putBoolean("refused",
            st != PackageInstaller.STATUS_SUCCESS && st != PackageInstaller.STATUS_PENDING_USER_ACTION).apply()
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }
}

class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        thread { Updater.run(applicationContext); jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters?) = false
}
