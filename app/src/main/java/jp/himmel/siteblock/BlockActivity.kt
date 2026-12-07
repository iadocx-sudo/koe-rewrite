package jp.himmel.siteblock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class BlockActivity : Activity() {
    private lateinit var siteView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B71C1C"))
            setPadding((24 * d).toInt(), 0, (24 * d).toInt(), 0)
        }
        root.addView(TextView(this).apply {
            text = "🚫"; textSize = 72f; gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "このサイトは見れません"; textSize = 26f
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        siteView = TextView(this).apply {
            textSize = 16f; setTextColor(Color.parseColor("#FFCDD2")); gravity = Gravity.CENTER
            setPadding(0, (12 * d).toInt(), 0, (32 * d).toInt())
        }
        root.addView(siteView)
        root.addView(Button(this).apply {
            text = "ホームに戻る"
            setOnClickListener { goHome() }
        })
        setContentView(root)
        showSite(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showSite(intent)
    }

    private fun showSite(i: Intent?) {
        siteView.text = i?.getStringExtra("site") ?: ""
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        goHome()
    }

    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        finish()
    }
}
