package com.opera.browser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** アドレス欄と、動画のように更新され続ける本文だけを持つ */
class Fake : Activity() {
    private val history = ArrayDeque<String>()
    private lateinit var bar: EditText
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        bar = EditText(this).apply { id = R.id.url_field }
        val body = TextView(this).apply { textSize = 30f; setPadding(20, 200, 20, 20) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            addView(bar); addView(body)
            requestFocus()
        })
        val h = Handler(Looper.getMainLooper())
        h.post(object : Runnable { var n = 0; override fun run() { body.text = "frame ${n++}"; h.postDelayed(this, 50) } })
        go(intent)
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); go(i) }
    private fun go(i: Intent) { history.addLast(i.data?.host ?: "start"); draw() }
    private fun draw() { bar.setText(history.last()); Log.i("FakeOpera", "AT ${history.last()}") }
    @Deprecated("") override fun onBackPressed() {
        if (history.size > 1) { history.removeLast(); draw() } else { Log.i("FakeOpera", "EXIT"); finish() }
    }
}
