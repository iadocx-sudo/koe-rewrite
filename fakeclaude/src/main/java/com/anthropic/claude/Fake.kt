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
    override fun onCreate(b: Bundle?) { super.onCreate(b); t = TextView(this).apply { textSize = 24f }; setContentView(t); take(intent) }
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
