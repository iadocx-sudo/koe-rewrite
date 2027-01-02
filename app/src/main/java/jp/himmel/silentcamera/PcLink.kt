package jp.himmel.silentcamera

import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * PCの「パッとスクショ」へ画像を送る。中継は、本人のGitHubの非公開Gist（回線を問わない。PCが切れていても待てる）。
 * ・中身は暗号化して置く。鍵はトークンから作るので、PCとスマホに同じトークンがあれば合う
 * ・PCは受け取ったらGistごと消す
 * ・送る画像はアプリ内の控え（Shots、3日）を使い、送り終わるまで outbox に目印を残す。失敗したら回線が戻った時に送り直す
 * パッとスクショ側の PcLink と形式を必ずそろえる。
 */
object Link {
    private const val API = "https://api.github.com"
    private const val PART = 3_000_000
    private const val MAX = 9_000_000
    const val JOB = 30
    private val lock = Any()

    private fun conf(c: Context) = File(c.noBackupFilesDir, "link") // バックアップの対象外
    private fun read(c: Context) = try { conf(c).readLines() } catch (_: Exception) { emptyList() }
    fun token(c: Context) = read(c).getOrNull(0)?.trim().orEmpty()
    private fun base(c: Context) = read(c).getOrNull(1)?.trim()?.ifEmpty { null } ?: API
    fun set(c: Context, token: String, base: String? = null) = conf(c).writeText(token.trim() + "\n" + (base ?: ""))

    private fun box(c: Context) = File(c.filesDir, "outbox").apply { mkdirs() }
    fun waiting(c: Context, f: File) = File(box(c), f.name).exists()
    fun count(c: Context) = box(c).list()?.size ?: 0

    fun seal(token: String, plain: ByteArray): ByteArray {
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(token.toCharArray(), "pattoshot-link-v1".toByteArray(), 10_000, 512)).encoded
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val ct = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, 0, 32, "AES"), IvParameterSpec(iv)) }.doFinal(plain)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, 32, 32, "HmacSHA256")) }.run { update(iv); doFinal(ct) }
        return iv + ct + mac
    }

    /** 送る列に入れて、すぐ送り始める */
    fun enqueue(c: Context, files: List<File>) {
        files.forEach { File(box(c), it.name).createNewFile() }
        schedule(c)
        val a = c.applicationContext
        if (token(a).isEmpty()) { say(a, "まだPCとつながっていません。画像は預かり、つながったら送ります"); return }
        say(a, "PCへ送っています…")
        thread { say(a, if (flush(a)) "PCへ送りました" else "いまは送れませんでした。電波が戻ったら自動で送ります") }
    }

    fun schedule(c: Context) {
        if (count(c) == 0) return
        try {
            c.getSystemService(JobScheduler::class.java)?.schedule(JobInfo.Builder(JOB, ComponentName(c, SendJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(20_000)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).setPersisted(true).build())
        } catch (e: Exception) { Log.w(TAG, "link job", e) }
    }

    /** 残っている分を古い順に送る。全部送れたら true */
    fun flush(c: Context): Boolean = synchronized(lock) {
        val t = token(c)
        if (t.isEmpty()) return count(c) == 0
        for (m in box(c).listFiles().orEmpty().sortedBy { it.name }) {
            val f = File(Shots.dir(c), m.name)
            if (!f.exists()) { m.delete(); continue }
            try { post(c, t, f); m.delete(); Log.i(TAG, "LINK sent ${f.name} ${f.length()}") }
            catch (e: Exception) { Log.w(TAG, "LINK fail ${e.javaClass.simpleName} ${e.message}"); return false }
        }
        true
    }

    private fun post(c: Context, token: String, f: File) {
        var raw = f.readBytes()
        if (raw.size > MAX) raw = jpeg(ImageDecoder.createSource(f), 90)
        val b64 = Base64.encodeToString(seal(token, raw), Base64.NO_WRAP)
        val parts = b64.chunked(PART)
        val files = JSONObject()
        val id = System.currentTimeMillis()
        parts.forEachIndexed { i, s -> files.put("pshot_${id}_${i + 1}of${parts.size}.txt", JSONObject().put("content", s)) }
        val body = JSONObject().put("description", "パッとスクショへの受け渡し（暗号化済み・届いたら自動で消えます）").put("public", false).put("files", files).toString().toByteArray()
        val h = (URL(base(c) + "/gists").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("User-Agent", "SilentCamera")
            setFixedLengthStreamingMode(body.size)
        }
        try {
            h.outputStream.use { it.write(body) }
            if (h.responseCode !in 200..299) throw java.io.IOException("HTTP ${h.responseCode}")
        } finally { h.disconnect() }
    }

    fun jpeg(s: ImageDecoder.Source, q: Int): ByteArray {
        val b = ImageDecoder.decodeBitmap(s) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
        return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
    }

    /** ほかのアプリから受け取った画像を、アプリ内の控えにする。PNGとJPEGはそのまま、それ以外はJPEGにする */
    fun take(c: Context, s: InputStream, n: Int): File {
        val b = s.use { it.readBytes() }
        fun at(i: Int) = b[i].toInt() and 255
        if (b.size < 16) throw java.io.IOException("empty")
        val png = at(0) == 0x89 && at(1) == 0x50
        val jpg = at(0) == 0xFF && at(1) == 0xD8
        val f = File(Shots.dir(c), "SCR_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + "_$n" + if (png) ".png" else ".jpg")
        f.writeBytes(if (png || jpg) b else jpeg(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b)), 95))
        return f
    }

    fun clip(c: Context, l: List<File>) {
        val d = ClipData.newUri(c.contentResolver, "photo", Shots.uri(c, l[0]))
        l.drop(1).forEach { d.addItem(ClipData.Item(Shots.uri(c, it))) }
        c.getSystemService(ClipboardManager::class.java).setPrimaryClip(d)
    }

    fun say(c: Context, s: String) { Handler(Looper.getMainLooper()).post { Toast.makeText(c.applicationContext, s, Toast.LENGTH_SHORT).show() } }

    private const val FRONT = "nearby_sharing_component"
    private fun me(c: Context) = ComponentName(c, PcShare::class.java)
    fun frontOn(c: Context) = c.getSharedPreferences("cam", Context.MODE_PRIVATE).getBoolean("front", true)

    /**
     * 共有画面の一覧の先頭に「パッとスクショ」を出す。HyperOSの画面に並べ替えは無いが、
     * 共有画面（MiIntentResolver）は、この設定に書かれた入口を必ず先頭に置く。普段はQuick Shareが入っている。
     * 端末やGoogleの更新で戻されることがあるので、アプリが動き出すたびに確かめる。
     */
    fun front(c: Context) {
        if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            val r = c.contentResolver; val p = c.getSharedPreferences("cam", Context.MODE_PRIVATE)
            val now = Settings.Secure.getString(r, FRONT).orEmpty()
            val mine = ComponentName.unflattenFromString(now) == me(c)
            if (frontOn(c) && !mine) {
                p.edit().putString("front_before", now).apply()
                Settings.Secure.putString(r, FRONT, me(c).flattenToString())
                Log.i(TAG, "FRONT on (before=$now)")
            } else if (!frontOn(c) && mine) {
                Settings.Secure.putString(r, FRONT, p.getString("front_before", "")!!.ifEmpty { null })
                Log.i(TAG, "FRONT off")
            }
        } catch (e: Exception) { Log.w(TAG, "front", e) }
    }
}

class SendJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean {
        thread {
            val n = Link.count(applicationContext)
            val ok = Link.flush(applicationContext)
            if (ok && n > 0) Link.say(applicationContext, "PCへ送りました")
            // トークンが未登録の間は、登録された時に送るので、くり返さない
            jobFinished(p, !ok && Link.token(applicationContext).isNotEmpty())
        }
        return true
    }
    override fun onStopJob(p: JobParameters?) = true
}

/** PCのUSB接続（adb）からだけ呼べる。パッとスクショと同じトークンを受け取る */
class PairReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val t = i.getStringExtra("t").orEmpty()
        if (t.length < 8) { resultCode = 2; return }
        Link.set(c, t, i.getStringExtra("b"))
        Log.i(TAG, "LINK paired len=${t.length}")
        resultCode = 1
        Link.schedule(c)
    }
}

/** 画面を出さずに、受け取った画像を「PCへ送る」か「コピーする」だけの入口 */
abstract class Take : Activity() {
    abstract val pc: Boolean
    private var asked = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        overridePendingTransition(0, 0)
        if (b != null) { finish(); return }
        val path = if (intent.component?.className == BarAction::class.java.name) intent.getStringExtra("path") else null
        val own = path == null && intent.component?.className == BarAction::class.java.name // 撮影直後のボタンから（外からは呼べない）
        @Suppress("DEPRECATION")
        val u: List<Uri> = if (own) listOfNotNull(intent.data)
            else if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
        // 「共有後に削除」で元が消えても読めるよう、先に全部開いておく。自分の中のファイルは受け取らない
        val s = if (path != null) try { listOf(ShotBar.open(path)) } catch (e: Exception) { Log.w(TAG, "take path", e); emptyList() } else try {
            u.filter { it.scheme == "content" && it.authority != "jp.himmel.silentcamera.files" }.map { contentResolver.openInputStream(it)!! }
        } catch (e: Exception) { Log.w(TAG, "take", e); emptyList() }
        if (s.isEmpty() || path == null && s.size != u.size) { s.forEach { it.close() }; Link.say(this, "画像を受け取れませんでした"); finish(); return }
        thread {
            try {
                val l = s.mapIndexed { n, x -> Link.take(this, x, n) }
                runOnUiThread {
                    try {
                        if (pc) Link.enqueue(this, l) else { Link.clip(this, l); Link.say(this, if (l.size > 1) "${l.size}枚をコピーしました" else "コピーしました") }
                        Log.i(TAG, "TAKE pc=$pc n=${l.size}")
                        if (path != null) ShotBar.consumed(this, path)
                        if (own) erase(u) else finish()
                    } catch (e: Exception) { Log.w(TAG, "take2", e); Link.say(this, "できませんでした。元の画像は消していません"); finish() }
                }
            } catch (e: Throwable) { Log.w(TAG, "take3", e); Link.say(this, "画像を読めませんでした"); runOnUiThread { finish() } }
        }
    }

    /** 元のスクショを消す。「メディアの管理」が許可済みなら確認は出ない。無ければAndroidの確認が出る */
    private fun erase(u: List<Uri>) {
        if (Build.VERSION.SDK_INT < 30) { finish(); return }
        try {
            asked = true
            startIntentSenderForResult(MediaStore.createDeleteRequest(contentResolver, u).intentSender, 1, null, 0, 0, 0)
        } catch (e: Exception) { Log.w(TAG, "erase", e); finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(q: Int, r: Int, d: Intent?) { Log.i(TAG, "ERASED ${r == RESULT_OK}"); finish() }
    override fun finish() { super.finish(); overridePendingTransition(0, 0) }
}

class PcShare : Take() { override val pc = true }
class BarAction : Take() { override val pc get() = intent.getBooleanExtra("pc", false) }
