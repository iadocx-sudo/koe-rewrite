package jp.himmel.claudebtn

import android.app.Activity
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES as ENABLED
import android.widget.Toast

/**
 * PayPayを使う間は、自作アプリ（jp.himmel.*）のユーザー補助を本当にOFFにし、離れたら元に戻す。
 * PayPayが求めている「設定をOFFにする」を代わりに行うだけで、ONのまま隠すことはしない。
 */
object Pause {
    const val PAYPAY = "jp.ne.paypay.android.app"
    /** 休止中の目印。サイトブロック等の「自動復帰」が、PayPay利用中に勝手にONへ戻さないため */
    private const val FLAG = "himmel_a11y_pause_until"

    private fun sp(c: Context) = c.getSharedPreferences("pause", Context.MODE_PRIVATE)
    private fun enabled(c: Context) =
        (Settings.Secure.getString(c.contentResolver, ENABLED) ?: "").split(':').filter { it.isNotBlank() }
    private fun saved(c: Context) = (sp(c).getString("list", "") ?: "").split(':').filter { it.isNotBlank() }

    fun active(c: Context) = Settings.Global.getLong(c.contentResolver, FLAG, 0L) > System.currentTimeMillis()
    fun pending(c: Context) = saved(c).isNotEmpty()
    fun touch(c: Context) { Settings.Global.putLong(c.contentResolver, FLAG, System.currentTimeMillis() + 90_000) }

    fun begin(c: Context): Boolean {
        if (!Keeper.canWrite(c)) return false
        return try {
            touch(c)
            c.startForegroundService(Intent(c, PauseService::class.java))
            val now = enabled(c)
            val mine = now.filter { it.startsWith("jp.himmel.") }
            if (mine.isNotEmpty()) {
                sp(c).edit().putString("list", (saved(c) + mine).distinct().joinToString(":")).commit()
                Settings.Secure.putString(c.contentResolver, ENABLED, (now - mine.toSet()).joinToString(":"))
            }
            guard(c)
            Diag.log(c, "pause for PayPay: ${mine.size}")
            true
        } catch (e: Throwable) { Diag.log(c, "ERR pause: " + Diag.trace(e)); false }
    }

    fun end(c: Context) {
        try {
            val back = saved(c)
            if (back.isNotEmpty()) {
                Settings.Secure.putString(c.contentResolver, ENABLED, (enabled(c) + back).distinct().joinToString(":"))
                Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }
            sp(c).edit().remove("list").commit()
            Settings.Global.putLong(c.contentResolver, FLAG, 0L)
            Diag.log(c, "resume after PayPay: ${back.size}")
            c.getSystemService(android.app.AlarmManager::class.java).cancel(alarm(c))
            if (back.isNotEmpty()) try {
                Toast.makeText(c.applicationContext, "PayPayを離れたので、ボタンを再開しました", Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {}
        } catch (e: Throwable) { Diag.log(c, "ERR resume: " + Diag.trace(e)) }
        c.stopService(Intent(c, PauseService::class.java))
    }

    private fun alarm(c: Context) = android.app.PendingIntent.getBroadcast(
        c, 7, Intent(c, PauseCheck::class.java), android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)

    /** 見張り役が端末に止められても、必ず元に戻すための予備（3分ごと、休止中だけ） */
    fun guard(c: Context) {
        c.getSystemService(android.app.AlarmManager::class.java).setAndAllowWhileIdle(
            android.app.AlarmManager.ELAPSED_REALTIME, android.os.SystemClock.elapsedRealtime() + 180_000, alarm(c))
    }

    /** いま前面がPayPayか（直近1時間の記録から判断） */
    fun payInFront(c: Context): Boolean {
        if (!canSeeApps(c)) return false
        val now = System.currentTimeMillis()
        val ev = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - 3600_000, now) ?: return false
        val e = UsageEvents.Event(); var pkg = ""
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) pkg = e.packageName }
        return pkg == PAYPAY
    }

    fun canSeeApps(c: Context): Boolean = try {
        c.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) { false }
}

class PauseCheck : android.content.BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        if (!Pause.pending(c)) return
        if (PauseService.alive || Pause.payInFront(c)) { Pause.touch(c); Pause.guard(c) } else Pause.end(c)
    }
}

/** PayPay利用中だけ動く。離れて20秒たったら元に戻す（銀行アプリ等への一時的な移動で戻さないため） */
class PauseService : Service() {
    companion object { @Volatile var alive = false }
    private val h = Handler(Looper.getMainLooper())
    private var from = 0L
    private var seen = false
    private var front = false
    private var claude = false
    private var leftAt = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("pause", "PayPay利用中の休止", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "pause").setSmallIcon(R.drawable.ic_fg)
            .setContentTitle("PayPay利用中：ボタンを休止しています").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(2, n)
        alive = true
        from = System.currentTimeMillis() - 5000
        leftAt = 0L; seen = false; front = false; claude = false
        h.removeCallbacks(tick); h.postDelayed(tick, 2000)
        return START_NOT_STICKY
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (!Pause.canSeeApps(this@PauseService)) {
                // 使用状況へのアクセスが無い時は、5分で戻す
                if (now - from > 5 * 60_000) { Pause.end(this@PauseService); return }
            } else {
                look(now)
                // Claudeへ移ったら、もう支払いの途中ではないので待たずに戻す
                if (seen && claude) { Pause.end(this@PauseService); return }
                if (front) leftAt = 0L else if (leftAt == 0L) leftAt = now
                if (!front && now - leftAt > (if (seen) 20_000 else 40_000)) { Pause.end(this@PauseService); return }
            }
            Pause.touch(this@PauseService)
            h.postDelayed(this, 3000)
        }
    }

    private var cursor = 0L
    private fun look(now: Long) {
        val ev = getSystemService(UsageStatsManager::class.java).queryEvents(maxOf(from, cursor), now) ?: return
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                front = e.packageName == Pause.PAYPAY
                claude = e.packageName == ClaudeNavButtons.CLAUDE_PKG
                if (front) seen = true
                cursor = e.timeStamp + 1
            }
        }
    }

    override fun onDestroy() { alive = false; h.removeCallbacksAndMessages(null); super.onDestroy() }
}

/**
 * 補助をOFFにしてからPayPayを見せる。
 * ・ホーム画面の「PayPayを開く」から：OFFにして、PayPayを起動する
 * ・普段のPayPayアイコンから（EXTRA_OVER）：開いたPayPayの上に一瞬かぶさり、OFFにしてから退く。
 *   PayPayは「戻ってきた」と認識して確認し直すので、制限画面が残らない。開いていた画面（支払いなど）も保つ
 */
class PayPayActivity : Activity() {
    companion object { const val EXTRA_OVER = "over" }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val over = intent.getBooleanExtra(EXTRA_OVER, false)
        setContentView(android.widget.TextView(this).apply {
            text = "PayPayを開いています…\n（ボタン類は自動で休止します）"
            textSize = 16f; gravity = android.view.Gravity.CENTER
            setTextColor(0xFF444444.toInt()); setBackgroundColor(0xFFFFFFFF.toInt())
        })
        val go = packageManager.getLaunchIntentForPackage(Pause.PAYPAY)
        if (go == null) { toast("PayPayが見つかりません"); finish(); return }
        if (!Pause.begin(this)) toast("PCでの初回設定がまだのため、補助をOFFにできませんでした")
        Handler(Looper.getMainLooper()).postDelayed({
            if (!over) try { startActivity(go) } catch (_: Exception) {}
            finish()
            if (over) overridePendingTransition(0, 0)
        }, if (over) 1300 else 700)
    }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}
