package jp.himmel.claudebtn

import android.app.Application
import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 落ちた原因・動作の記録を残す（アプリ画面に表示して原因を特定するため） */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            Diag.log(this, "CRASH: " + Diag.trace(e))
            prev?.uncaughtException(t, e)
        }
        Diag.log(this, "process start")
        // 旧版(v26/v27)のログイン情報を端末から消す
        try {
            java.io.File(applicationInfo.dataDir, "app_webview").deleteRecursively()
            getSharedPreferences("usage", MODE_PRIVATE).edit().clear().apply()
        } catch (_: Throwable) {}
    }
}

object Diag {
    fun trace(e: Throwable): String {
        val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
        return sw.toString().lines().take(8).joinToString("\n")
    }

    fun log(c: Context, msg: String) {
        try {
            val sp = c.getSharedPreferences("diag", Context.MODE_PRIVATE)
            val ts = SimpleDateFormat("MM/dd HH:mm:ss", Locale.JAPAN).format(Date())
            val all = ("$ts $msg\n" + (sp.getString("log", "") ?: "")).take(4000)
            sp.edit().putString("log", all).commit()
        } catch (_: Throwable) {}
    }

    fun read(c: Context) = c.getSharedPreferences("diag", Context.MODE_PRIVATE).getString("log", "") ?: ""
}
