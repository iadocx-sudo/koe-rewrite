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
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * スクショを撮った直後に「コピー」「PCへ」を数秒だけ出す。標準の表示（スクロール・送信）にはボタンを足せないため、別に重ねる。
 * ほかの場所に触ったらすぐ消す（「スクロール」で長いスクショを撮る時に写り込まないように）。
 */
class ShotBar(private val s: AccessibilityService) {
    companion object {
        fun on(c: Context) = c.getSharedPreferences("cam", Context.MODE_PRIVATE).getBoolean("shotbar", true)
        private const val SHOW = 7000L
        private val IMAGES: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private val h = Handler(Looper.getMainLooper())
    private val wm = s.getSystemService(WindowManager::class.java)
    private var seen = 0L
    private var view: View? = null
    private val look = Runnable { check() }
    private val close = Runnable { hide() }
    private val obs = object : ContentObserver(h) {
        override fun onChange(self: Boolean) { h.removeCallbacks(look); h.postDelayed(look, 120) }
    }

    fun start() {
        seen = newest()?.first ?: 0L
        try { s.contentResolver.registerContentObserver(IMAGES, true, obs) } catch (e: Exception) { Log.w(TAG, "bar", e) }
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        try { s.contentResolver.unregisterContentObserver(obs) } catch (_: Exception) {}
        hide()
    }

    private fun allowed() = s.checkSelfPermission(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** 一番新しいスクショの番号と、撮ってからの秒数 */
    private fun newest(): Pair<Long, Long>? = try {
        if (!allowed()) null else s.contentResolver.query(IMAGES, arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED),
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.IS_PENDING}=0", arrayOf("%Screenshots%"),
            "${MediaStore.Images.Media._ID} DESC")?.use {
            if (it.moveToFirst()) it.getLong(0) to (System.currentTimeMillis() / 1000 - it.getLong(1)) else null
        }
    } catch (e: Exception) { Log.w(TAG, "bar q", e); null }

    private fun check() {
        val (id, age) = newest() ?: return
        if (id <= seen) return
        seen = id
        if (age > 20 || !on(s)) return
        show(ContentUris.withAppendedId(IMAGES, id))
    }

    private fun show(u: Uri) {
        hide()
        val d = s.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
        val row = LinearLayout(s).apply {
            gravity = Gravity.CENTER_VERTICAL; background = round(0xF0202124.toInt(), 30); setPadding(dp(8), dp(8), dp(4), dp(8)); elevation = dp(6).toFloat()
        }
        fun btn(t: String, bg: Int, fg: Int, w: Int, f: () -> Unit) = TextView(s).apply {
            text = t; textSize = 16f; setTextColor(fg); gravity = Gravity.CENTER; background = round(bg, 24); isSoundEffectsEnabled = false
            setOnClickListener { hide(); f() }
            row.addView(this, LinearLayout.LayoutParams(dp(w), dp(48)).apply { marginEnd = dp(6) })
        }
        fun go(pc: Boolean) = try {
            s.startActivity(Intent(s, BarAction::class.java).setData(u).putExtra("pc", pc)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        } catch (e: Exception) { Log.w(TAG, "bar go", e) }
        val a = btn("コピー", 0xFF3D6FE0.toInt(), Color.WHITE, 104) { go(false) }
        val b = btn("PCへ", 0xFFFFC629.toInt(), Color.BLACK, 104) { go(true) }
        btn("×", Color.TRANSPARENT, 0xFFBDBDBD.toInt(), 40) {}
        row.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { hide(); true } else false }
        val p = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(96); title = "ShotBar" }
        try { wm.addView(row, p); view = row } catch (e: Exception) { Log.w(TAG, "bar add", e); return }
        h.postDelayed(close, SHOW)
        row.post {
            fun at(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }.let { "${it[0] + v.width / 2} ${it[1] + v.height / 2}" }
            Log.i(TAG, "BAR copy=${at(a)} pc=${at(b)}")
        }
    }

    private fun hide() {
        h.removeCallbacks(close)
        view?.let { try { wm.removeViewImmediate(it) } catch (_: Exception) {} }
        view = null
    }
}
