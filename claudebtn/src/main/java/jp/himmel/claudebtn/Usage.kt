package jp.himmel.claudebtn

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** claude.ai の「5時間枠」の使用率を取得する（Claudeアプリを開いている間だけ呼ばれる） */
object UsageFetcher {
    private const val BASE = "https://claude.ai"

    fun ua(ctx: Context): String {
        val d = try { WebSettings.getDefaultUserAgent(ctx) } catch (_: Throwable) { "" }
        return d.replace("; wv)", ")").replace(Regex("Version/[0-9.]+ "), "").ifBlank {
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
    }

    fun loggedIn(): Boolean {
        val c = try { CookieManager.getInstance().getCookie(BASE) } catch (_: Throwable) { null } ?: return false
        return c.contains("sessionKey=")
    }

    private fun get(ctx: Context, path: String): String {
        val con = URL(BASE + path).openConnection() as HttpURLConnection
        con.connectTimeout = 8000; con.readTimeout = 8000
        con.setRequestProperty("Cookie", CookieManager.getInstance().getCookie(BASE) ?: "")
        con.setRequestProperty("User-Agent", ua(ctx))
        con.setRequestProperty("Accept", "application/json")
        con.setRequestProperty("anthropic-client-platform", "web_claude_ai")
        val code = con.responseCode
        val body = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        return body
    }

    /** 戻り値：使用率(0-100) と リセット時刻文字列。失敗時は例外 */
    fun fetch(ctx: Context): Pair<Int, String> {
        val sp = ctx.getSharedPreferences("usage", Context.MODE_PRIVATE)
        var org = sp.getString("org", "") ?: ""
        if (org.isEmpty()) {
            val arr = JSONArray(get(ctx, "/api/organizations"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val caps = o.optJSONArray("capabilities")?.toString() ?: ""
                if (org.isEmpty() || caps.contains("chat")) org = o.getString("uuid")
                if (caps.contains("chat")) break
            }
            sp.edit().putString("org", org).apply()
        }
        val j = try { JSONObject(get(ctx, "/api/organizations/$org/usage")) } catch (e: Exception) {
            sp.edit().remove("org").apply(); throw e
        }
        val fh = j.optJSONObject("five_hour") ?: throw RuntimeException("no five_hour")
        val pct = fh.optDouble("utilization", 0.0).toInt()
        val reset = fh.optString("resets_at", "")
        return pct to reset
    }

    fun logout(ctx: Context) {
        try { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() } catch (_: Throwable) {}
        ctx.getSharedPreferences("usage", Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/** ナビバーの右上（↑ボタンの上）に出す小さな表示。タップで即更新 */
class UsageBadge(private val svc: android.accessibilityservice.AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = svc.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private var lastFetch = 0L
    private var lastText = "5h …"
    private var busy = false
    private val periodic = object : Runnable {
        override fun run() { refresh(false); main.postDelayed(this, 120_000) }
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), svc.resources.displayMetrics).toInt()

    private fun screen(): Pair<Int, Int> = if (Build.VERSION.SDK_INT >= 30) {
        val b = wm.maximumWindowMetrics.bounds; b.width() to b.height()
    } else { val m = android.util.DisplayMetrics(); @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m); m.widthPixels to m.heightPixels }

    private fun navH(): Int {
        val id = svc.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val h = if (id > 0) svc.resources.getDimensionPixelSize(id) else 0
        return if (h > dp(20)) h else dp(48)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (!UsageFetcher.loggedIn()) { hide(); return }
        val (sw, sh) = screen()
        val w = dp(72); val h = dp(26)
        val lp = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = sw - w - dp(6); y = sh - navH() - h - dp(10)
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        if (view == null) {
            val v = TextView(svc).apply {
                text = lastText; textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(Color.parseColor("#CC5A4A44")) }
                setOnClickListener { refresh(true) }
            }
            try { wm.addView(v, lp); view = v } catch (_: Exception) {}
            main.removeCallbacks(periodic); main.post(periodic)
        } else try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
    }

    fun hide() {
        main.removeCallbacks(periodic)
        view?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        view = null
    }

    private fun color(p: Int) = when { p >= 90 -> "#E0C0392B"; p >= 70 -> "#E0D68910"; else -> "#CC5A4A44" }

    fun refresh(force: Boolean) {
        if (busy || view == null) return
        if (!force && System.currentTimeMillis() - lastFetch < 60_000) return
        busy = true
        Thread {
            val r = try { UsageFetcher.fetch(svc) } catch (e: Throwable) { Diag.log(svc, "usage ERR ${e.message}"); null }
            main.post {
                busy = false; lastFetch = System.currentTimeMillis()
                val v = view ?: return@post
                if (r != null) {
                    lastText = "5h ${r.first}%"
                    v.text = lastText
                    (v.background as? GradientDrawable)?.setColor(Color.parseColor(color(r.first)))
                } else v.text = "5h ?"
                if (force) Toast.makeText(svc, if (r != null) "5時間枠 ${r.first}% 使用" else "取得失敗（設定でログインし直してください）", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}

/** claude.ai にログインして、使用率を読めるようにする画面 */
class LoginActivity : Activity() {
    private lateinit var bar: TextView
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        bar = TextView(this).apply {
            text = "読み込み中…"
            setPadding(30, 40, 30, 30); textSize = 15f; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#D97757"))
        }
        val hint = "メールアドレスでログイン → 終わったらここをタップ（完了）／長押しで再読み込み"
        web = WebView(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            userAgentString = UsageFetcher.ua(this@LoginActivity)
            javaScriptCanOpenWindowsAutomatically = true; setSupportMultipleWindows(false)
            loadWithOverviewMode = true; useWideViewPort = true
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, p: Int) {
                bar.text = if (p < 100) "読み込み中… $p%" else hint
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, req: WebResourceRequest?) = false
            override fun onReceivedError(view: WebView?, req: WebResourceRequest?, err: WebResourceError?) {
                if (req?.isForMainFrame == true) bar.text = "読み込み失敗（${err?.description}）長押しで再読み込み"
            }
            override fun onReceivedHttpError(view: WebView?, req: WebResourceRequest?, res: WebResourceResponse?) {
                if (req?.isForMainFrame == true) bar.text = "エラー ${res?.statusCode}。長押しで再読み込み"
            }
        }
        web.loadUrl("https://claude.ai/login")
        bar.setOnLongClickListener { web.reload(); true }
        bar.setOnClickListener {
            cm.flush()
            bar.text = "確認中…"
            Thread {
                val r = try { UsageFetcher.fetch(this) } catch (e: Throwable) { null }
                runOnUiThread {
                    bar.text = hint
                    Toast.makeText(this, if (r != null) "接続OK：5時間枠 ${r.first}%" else "まだ取得できません。ログインを完了してください", Toast.LENGTH_LONG).show()
                    if (r != null) finish()
                }
            }.start()
        }
        col.addView(bar)
        col.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(col)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }
}
