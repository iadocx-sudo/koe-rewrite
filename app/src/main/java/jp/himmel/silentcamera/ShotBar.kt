package jp.himmel.silentcamera

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.InputStream

/**
 * スクショを撮った直後に「コピー」「PCへ」を出す。標準の「スクロール」「送信」のすぐ下に、別の窓として重ねる。
 * ほかの場所に触ったらすぐ消す（「スクロール」で長いスクショを撮る時に写り込まないように）。
 *
 * HyperOSの保存の順番（2027/1/2に実機で記録）：
 *   撮って約0.4秒で「.pending-数字-名前」という仮の名前で保存 → 標準の表示が消える約3.5秒後に正式な名前にする → ギャラリーへ知らせる
 * 仮の段階では、ほかのアプリの検索には出ない。「すべてのファイル」の許可がある時だけ、場所から直接読める。
 * 消すのは、正式になってギャラリーが覚えた後。早く消すと、ギャラリーに「壊れたファイル」として残る。
 */
class ShotBar(private val s: AccessibilityService) {
    companion object {
        private const val SHOW = 7000L
        private const val SETTLE = 4000L // 正式な名前になってから消すまで
        private val IMAGES: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        private val PENDING = Regex("^\\.pending-\\d+-(.+)$")
        @Volatile private var live: ShotBar? = null

        private fun prefs(c: Context) = c.getSharedPreferences("cam", Context.MODE_PRIVATE)
        fun on(c: Context) = prefs(c).getBoolean("shotbar", true)
        fun full() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
        private fun dirs() = listOf(Environment.DIRECTORY_DCIM, Environment.DIRECTORY_PICTURES)
            .map { File(Environment.getExternalStorageDirectory(), "$it/Screenshots") }

        /** 正式な場所を渡す。まだ仮の名前なら、そちらを開く */
        fun open(path: String): InputStream {
            val f = File(path)
            repeat(20) {
                if (f.exists()) return f.inputStream()
                f.parentFile?.list()?.firstOrNull { n -> PENDING.find(n)?.groupValues?.get(1) == f.name }
                    ?.let { n -> try { return File(f.parentFile, n).inputStream() } catch (_: Exception) {} }
                Thread.sleep(100)
            }
            throw java.io.IOException("gone")
        }

        /** 渡し終えたので、落ち着いたら元を消す。途中で止められても続けられるよう、覚えておく */
        fun consumed(c: Context, path: String) {
            synchronized(this) { prefs(c).edit().putStringSet("todel", prefs(c).getStringSet("todel", emptySet())!! + path).commit() }
            live?.sweep()
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private val io = HandlerThread("shotbar").apply { start() }
    private val b = Handler(io.looper)
    private val wm = s.getSystemService(WindowManager::class.java)
    private var seen = 0L
    private var shown = ""      // ボタンを出したスクショの名前
    private var shownAt = 0L
    private var view: View? = null
    private val look = Runnable { try { check() } catch (e: Exception) { Log.w(TAG, "bar", e) } }
    private val close = Runnable { hide() }
    private val obs = object : ContentObserver(h) { override fun onChange(self: Boolean) = kick() }

    /** 何か変わった。まとめて1回だけ見る */
    fun kick() { b.removeCallbacks(look); b.postDelayed(look, 60) }

    fun start() {
        live = this
        b.post { seen = newest()?.id ?: 0L; sweepNow() }
        try { s.contentResolver.registerContentObserver(IMAGES, true, obs) } catch (e: Exception) { Log.w(TAG, "bar", e) }
    }

    fun stop() {
        if (live === this) live = null
        h.removeCallbacksAndMessages(null)
        try { s.contentResolver.unregisterContentObserver(obs) } catch (_: Exception) {}
        hide(); io.quitSafely()
    }

    private fun allowed() = s.checkSelfPermission(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private class Row(val id: Long, val age: Long, val path: String)

    /** 正式に登録された、一番新しいスクショ */
    private fun newest(): Row? = if (!allowed()) null else s.contentResolver.query(IMAGES,
        arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.DATA),
        "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.IS_PENDING}=0", arrayOf("%Screenshots%"),
        "${MediaStore.Images.Media._ID} DESC")?.use {
        if (it.moveToFirst()) Row(it.getLong(0), System.currentTimeMillis() / 1000 - it.getLong(1), it.getString(2).orEmpty()) else null
    }

    private fun check() {
        if (!on(s)) return
        if (full()) {
            val now = System.currentTimeMillis()
            for (d in dirs()) for (n in d.list().orEmpty()) {
                val name = PENDING.find(n)?.groupValues?.get(1) ?: continue
                if (name == shown || now - File(d, n).lastModified() > 5000) continue
                shown = name; shownAt = SystemClock.elapsedRealtime()
                Log.i(TAG, "SHOT early")
                h.post { show(File(d, name).path, null) }
                return
            }
        }
        val r = newest() ?: return
        if (r.id <= seen) return
        seen = r.id
        val name = File(r.path).name
        // 仮の段階で出した物は、もう出さない。6秒以上たっていれば「スクロール」で作り直された物なので、もう一度出す
        if (name == shown && SystemClock.elapsedRealtime() - shownAt < 6000) return
        if (name != shown && r.age > 60) return
        shown = name; shownAt = SystemClock.elapsedRealtime()
        h.post { show(if (full()) r.path else null, ContentUris.withAppendedId(IMAGES, r.id)) }
    }

    private fun show(path: String?, u: Uri?) {
        hide()
        val m = s.resources.displayMetrics
        fun dp(v: Int) = (v * m.density).toInt()
        fun round(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(8).toFloat(); setStroke(maxOf(1, dp(1) / 2), 0x22000000) }
        // heightPixels は下のボタン列などを除いた高さなので使わない。画面全体の大きさで計算する（標準の「送信」に重なるため）
        val (sw, sh) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() } else m.widthPixels to m.heightPixels
        val tall = sh > sw
        val box = LinearLayout(s).apply { orientation = if (tall) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        fun btn(t: String, bg: Int, fg: Int, pc: Boolean) = TextView(s).apply {
            text = t; textSize = 15f; setTextColor(fg); gravity = Gravity.CENTER; background = round(bg); isSoundEffectsEnabled = false; maxLines = 1
            setOnClickListener {
                hide()
                try {
                    s.startActivity(Intent(s, BarAction::class.java).setData(if (path == null) u else null).putExtra("path", path).putExtra("pc", pc)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                } catch (e: Exception) { Log.w(TAG, "bar go", e) }
            }
            // 標準の「スクロール」「送信」と同じ大きさ（画面の幅の約2割、高さの約3.8%）
            box.addView(this, LinearLayout.LayoutParams(if (tall) sw * 85 / 420 else dp(100), if (tall) maxOf(dp(36), sh * 35 / 934) else dp(44))
                .apply { bottomMargin = dp(4); if (!tall) marginEnd = dp(6) })
        }
        val a = btn("コピー", 0xFF3D6FE0.toInt(), Color.WHITE, false)
        val p = btn("PCへ", 0xFFFFC629.toInt(), Color.BLACK, true)
        box.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { hide(); true } else false }
        val lp = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0 // 画面の一番上から数える
            title = "ShotBar"
            if (tall) { gravity = Gravity.TOP or Gravity.END; x = sw * 13 / 420; y = sh * 302 / 934 }
            else { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(24) }
        }
        try { wm.addView(box, lp); view = box } catch (e: Exception) { Log.w(TAG, "bar add", e); return }
        h.postDelayed(close, SHOW)
        box.post {
            fun at(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { "${it[0] + v.width / 2} ${it[1] + v.height / 2}" }
            Log.i(TAG, "BAR copy=${at(a)} pc=${at(p)} path=${path != null}")
        }
    }

    private fun hide() {
        h.removeCallbacks(close)
        view?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        view = null
    }

    fun sweep() { b.post { sweepNow() } }

    /** 渡し終えた元のスクショを、正式に保存されて少したってから消す */
    private fun sweepNow() {
        val p = prefs(s)
        val all = p.getStringSet("todel", emptySet())!!.toSet()
        if (all.isEmpty() || !full()) return
        val now = System.currentTimeMillis()
        val left = HashSet<String>()
        for (path in all) {
            val f = File(path)
            val id = find(path)
            val since = p.getLong("pub:$path", 0L)
            when {
                id != null && since == 0L -> { p.edit().putLong("pub:$path", now).apply(); left += path }
                id != null && now - since < SETTLE -> left += path
                id != null -> try {
                    s.contentResolver.delete(ContentUris.withAppendedId(IMAGES, id), null, null)
                    if (f.exists()) f.delete()
                    MediaScannerConnection.scanFile(s, arrayOf(path), null, null)
                    Log.i(TAG, "ERASED later file=${f.exists()}")
                } catch (e: Exception) { Log.w(TAG, "sweep", e) }
                // まだ仮の段階。2分たっても正式にならなければあきらめる
                since == 0L -> {
                    val ask = p.getLong("ask:$path", 0L)
                    if (ask == 0L) p.edit().putLong("ask:$path", now).apply()
                    if (ask == 0L || now - ask < 120_000) left += path
                }
            }
        }
        synchronized(ShotBar) {
            val e = p.edit()
            (all - left).forEach { e.remove("pub:$it"); e.remove("ask:$it") }
            e.putStringSet("todel", p.getStringSet("todel", emptySet())!! - (all - left)).commit()
        }
        if (left.isNotEmpty()) b.postDelayed({ sweepNow() }, 700)
    }

    private fun find(path: String): Long? = s.contentResolver.query(IMAGES, arrayOf(MediaStore.Images.Media._ID),
        "${MediaStore.Images.Media.DATA}=? AND ${MediaStore.Images.Media.IS_PENDING}=0", arrayOf(path), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
}
