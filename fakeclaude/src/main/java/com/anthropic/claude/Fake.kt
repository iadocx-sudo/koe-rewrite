package com.anthropic.claude

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.TextView

/** 共有・貼り付けされた画像を実際に開いて、枚数と大きさをログに出す */
class Fake : Activity() {
    private lateinit var t: TextView
    override fun onCreate(b: Bundle?) { super.onCreate(b); t = TextView(this).apply { textSize = 24f }; setContentView(t); if (intent.action == "slowshot") slow() else take(intent) }
    /** HyperOSのスクショと同じ順番で保存する：仮の名前で書き、3.5秒後に正式にする */
    private fun slow() {
        val n = "Screenshot_slow_${System.currentTimeMillis()}.jpg"
        val v = android.content.ContentValues().apply { put("_display_name", n); put("mime_type", "image/jpeg"); put("relative_path", "DCIM/Screenshots"); put("is_pending", 1) }
        val u = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        contentResolver.openOutputStream(u)!!.use { android.graphics.Bitmap.createBitmap(1220, 2712, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        say("SLOW written"); finish()
        android.os.Handler(mainLooper).postDelayed({ contentResolver.update(u, android.content.ContentValues().apply { put("is_pending", 0) }, null, null); Log.i("FakeClaude", "SLOW published") }, 3500)
    }
    private fun size(u: Uri) = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }; "${o.outWidth}x${o.outHeight}"
    } catch (e: Exception) { "ERR $e" }
    @Suppress("DEPRECATION")
    private fun take(i: Intent) {
        val l = when (i.action) {
            Intent.ACTION_SEND -> listOf(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!)
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!
            else -> emptyList()
        }
        if (l.isNotEmpty()) say("GOT ${l.size} " + l.joinToString { size(it) })
    }
    override fun onWindowFocusChanged(f: Boolean) {
        if (!f || intent.action != "paste") return
        val c = getSystemService(ClipboardManager::class.java).primaryClip
        say("PASTE ${c?.itemCount ?: 0} " + (0 until (c?.itemCount ?: 0)).joinToString { size(c!!.getItemAt(it).uri) })
    }
    private fun say(s: String) { t.text = s; Log.i("FakeClaude", s) }
}
