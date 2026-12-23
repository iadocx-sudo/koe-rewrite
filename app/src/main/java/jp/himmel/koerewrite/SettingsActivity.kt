package jp.himmel.koerewrite

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private var refreshVersion: () -> Unit = {}
    private lateinit var statusView: TextView
    private lateinit var keyEdit: EditText
    private lateinit var key2Edit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var ruleEdit: EditText
    private lateinit var testView: TextView

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(28), dp(18), dp(40))
            setBackgroundColor(Color.parseColor("#FFF8F6"))
        }

        col.addView(TextView(this).apply {
            text = "こえリライト"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#D9534F"))
        })
        col.addView(note("Gboardで入力 → 浮遊ボタンを押す → AIが文章を整えて置き換えます。音声入力も同じボタンから使えます。"))

        // バージョンと更新
        val ver = note("")
        val showVer = { ver.text = "バージョン " + packageManager.getPackageInfo(packageName, 0).versionName +
            (if (packageManager.canRequestPackageInstalls()) "（自動更新：ON）" else "（自動更新：OFF → 下のボタンで許可）") }
        showVer(); refreshVersion = showVer
        col.addView(ver)
        col.addView(btn("更新を確認／自動更新を許可") {
            if (!packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } else {
                ver.text = "確認中…"
                Thread { val r = Updater.run(applicationContext); runOnUiThread { showVer(); ver.append("\n$r") } }.start()
            }
        })

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.parseColor("#FBE3DE")) }
        }
        col.addView(statusView, lpTop(12))

        // master ON/OFF for the floating button
        val master = android.widget.Switch(this).apply {
            text = "こえリライト ボタン"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            isChecked = prefs.floatButton
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#FFFFFF")) }
            setOnCheckedChangeListener { _, b ->
                prefs.floatButton = b
                ScreenTextService.instance?.refreshBubble()
                toast(if (b) "ONにしました（キーボード表示時にボタンが出ます）" else "OFFにしました（ボタンを出しません）")
            }
        }
        col.addView(master, lpTop(12))
        col.addView(note("通知パネルのクイック設定「こえリライト」タイルからもON/OFFできます。"))

        // which function is on tap
        col.addView(head("ボタンの割り当て"))
        val rbR = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = "リライト優先（タップ=✨リライト／長押し=🎤音声）" }
        val rbV = android.widget.RadioButton(this).apply { id = View.generateViewId(); text = "音声優先（タップ=🎤音声／長押し=✨リライト）" }
        col.addView(android.widget.RadioGroup(this).apply {
            addView(rbR); addView(rbV)
            check(if (prefs.tapRewrite) rbR.id else rbV.id)
            setOnCheckedChangeListener { _, id ->
                prefs.tapRewrite = id == rbR.id
                ScreenTextService.instance?.refreshBubble()
            }
        })

        // 1 API key
        col.addView(head("① Gemini APIキー（無料）"))
        keyEdit = EditText(this).apply {
            hint = "AQ. で始まるキー"
            setText(prefs.apiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
        }
        col.addView(keyEdit)
        col.addView(note("予備キー（任意）：上のキーがGoogleに拒否された時だけ自動で使います。無料枠の上限はプロジェクト単位のため、枠は増えません。"))
        key2Edit = EditText(this).apply {
            hint = "予備キー（空欄でも可）"
            setText(prefs.apiKey2)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
        }
        col.addView(key2Edit)
        col.addView(btn("APIキーを取得（Google AI Studio）") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        col.addView(btn("保存") { save(); toast("保存しました") })
        col.addView(btn("接続テスト（APIキーとモデルの確認）") { runTest() })
        testView = note("")
        col.addView(testView)

        // 2 mic
        col.addView(head("② マイクを許可"))
        col.addView(btn("マイクを許可する") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        })

        // 3 keyboard
        col.addView(head("③ キーボードを有効にする"))
        col.addView(note("「こえリライト（AI音声）」をONにしてください。"))
        col.addView(btn("キーボード設定を開く") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        col.addView(note("Gboard側：Gboard設定 → 言語 → 「他の入力方法に切り替える」をON。これで地球儀キーが出ます。英語を別言語で追加していると2回押しになるので、英語は「あa」キーで切り替えるのがおすすめ。"))
        col.addView(btn("Gboardの設定を開く") {
            try {
                startActivity(Intent().setComponent(ComponentName("com.google.android.inputmethod.latin",
                    "com.google.android.apps.inputmethod.libs.framework.core.LauncherActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        })

        // 4 accessibility
        col.addView(head("④ 画面読み取り（LINEの会話を踏まえる・任意）"))
        col.addView(note("ユーザー補助 →「こえリライト 画面読み取り」をON。グレーで押せない場合は、下の「アプリ情報」→ 右上︙ →「制限付き設定を許可」を押してから再度ON。"))
        col.addView(btn("ユーザー補助設定を開く") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(btn("アプリ情報を開く（制限付き設定の許可）") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        col.addView(note("Xiaomi/Redmi等：アプリ情報で「自動起動」をON、バッテリーを「制限なし」にすると読み取りが止まりにくくなります。"))

        // 4.5 keep alive
        col.addView(head("④-2 ✨ボタンを常に出すための設定（重要）"))
        col.addView(note("スマホが裏でこのアプリを止めると、キーボードを開いても✨ボタンが出なくなります。下の3つを設定してください。"))
        col.addView(btn("1. バッテリー制限を解除") {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
            }
        })
        col.addView(btn("2. 自動起動を許可（Xiaomi）") {
            try {
                startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        col.addView(btn("3. 通知を許可（待機中の表示）") {
            if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            else toast("この端末では不要です")
        })
        col.addView(note("さらに確実にするには：アプリ履歴（■ボタン）でこえリライトを長押し →🔒ロック。\n止まってしまった時は、このアプリを開くか、通知パネルのクイック設定に「こえリライト起動」タイルを追加してタップすると復帰します。"))

        // 5 options
        col.addView(head("⑤ 動作"))
        col.addView(check("キーボードを開いたら自動で録音開始", prefs.autoStart) { prefs.autoStart = it })
        col.addView(check("入力後、自動でGboardに戻る", prefs.autoReturn) { prefs.autoReturn = it })
        col.addView(check("画面の会話を文脈に使う", prefs.useScreen) { prefs.useScreen = it })
        col.addView(check("音声入力の最後に「エンター」と言うと送信まで行う", prefs.voiceEnter) { prefs.voiceEnter = it })
        col.addView(check("キーボード表示中にボタンを出す　④が必要", prefs.floatButton) {
            prefs.floatButton = it
            ScreenTextService.instance?.refreshBubble()
        })
        col.addView(note("浮遊ボタンはドラッグで好きな位置に動かせます（位置は記憶）。"))
        col.addView(check("Claudeアプリ表示中だけ、ナビバー左に☰（サイドバー開閉）・右に送信ボタンを出す ④が必要", prefs.claudeNav) {
            prefs.claudeNav = it
            ScreenTextService.instance?.refreshNav()
        })
        col.addView(note("単独アプリ「Claudeボタン」を有効にしている場合は、二重表示を避けてこちらは自動で出しません。"))

        col.addView(head("追加ルール（任意）"))
        ruleEdit = EditText(this).apply {
            hint = "例：絵文字は控えめ。語尾は「〜です」より「〜だよ」寄り。"
            setText(prefs.extraRule)
            minLines = 2
        }
        col.addView(ruleEdit)

        col.addView(head("モデル（通常は変更不要）"))
        modelEdit = EditText(this).apply {
            setText(prefs.model)
            isSingleLine = true
        }
        col.addView(modelEdit)
        col.addView(btn("保存") { save(); toast("保存しました") })

        // test
        col.addView(head("テスト"))
        col.addView(note("ここをタップ → 地球儀で切り替えて試せます。"))
        col.addView(EditText(this).apply { hint = "ここで試す"; minLines = 3 })

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        refreshVersion()
        UpdateJob.schedule(this)
        refresh()
    }

    override fun onPause() {
        // an accidentally emptied field must not erase a working key (press 保存 to really clear it)
        save(keepKeyIfBlank = true)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    private fun save(keepKeyIfBlank: Boolean = false) {
        val old = prefs.apiKey + "|" + prefs.apiKey2
        val k = keyEdit.text.toString()
        if (k.isNotBlank() || !keepKeyIfBlank) prefs.apiKey = k
        prefs.apiKey2 = key2Edit.text.toString()
        if (old != prefs.apiKey + "|" + prefs.apiKey2) Gemini.resetBlocks()
        prefs.model = modelEdit.text.toString()
        prefs.extraRule = ruleEdit.text.toString()
        refresh()
    }

    private fun refresh() {
        if (!::statusView.isInitialized) return
        val imm = getSystemService(InputMethodManager::class.java)
        val imeOn = imm.enabledInputMethodList.any { it.packageName == packageName }
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val a11y = ScreenTextService.instance != null
        val batt = try {
            getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        } catch (e: Exception) { false }
        fun mark(b: Boolean) = if (b) "✅" else "⬜"
        statusView.text = "${mark(prefs.apiKey.isNotBlank())} APIキー\n" +
            "${mark(mic)} マイク許可\n" +
            "${mark(imeOn)} キーボード有効\n" +
            "${mark(a11y)} 画面読み取り・✨ボタン稼働中\n" +
            "${mark(batt)} バッテリー制限なし（常駐に必要）" +
            (if (prefs.apiKey.startsWith("AIza")) "\n\n⚠ 旧形式のキー（AIza…）です。Googleが廃止を進めているため、①で新しいキー（AQ.…）を取得して貼り替えてください" else "") +
            (if (prefs.lastOk.isNotBlank()) "\n\nGemini 最終成功: ${prefs.lastOk}" else "") +
            (if (prefs.lastFail.isNotBlank()) "\n\nGemini 直近の失敗: ${prefs.lastFail}"
            else if (prefs.lastError.isNotBlank()) "\n\n直近のエラー: ${prefs.lastError}" else "")
    }

    private fun runTest() {
        save()
        val keys = listOf("キー" to prefs.apiKey, "予備キー" to prefs.apiKey2).filter { it.second.isNotBlank() }
        if (keys.isEmpty()) { testView.text = "APIキーが空です"; return }
        testView.text = "テスト中…"
        val model = prefs.model
        Gemini.resetBlocks()
        Thread {
            val msg = keys.joinToString("\n\n") { (name, key) ->
                val t0 = System.currentTimeMillis()
                try {
                    val r = Gemini.test(key, model)
                    "✅ $name 成功（${System.currentTimeMillis() - t0}ms）: $r"
                } catch (e: Throwable) {
                    "❌ $name 失敗: ${e.message}\n${(e as? GeminiException)?.detail.orEmpty()}"
                }
            }
            runOnUiThread { testView.text = msg; refresh() }
        }.start()
    }

    private fun lpTop(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }

    private fun head(t: String) = TextView(this).apply {
        text = t
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#3A2A28"))
        setPadding(0, dp(22), 0, dp(4))
    }

    private fun note(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(Color.parseColor("#6A5A58"))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(t: String, onClick: () -> Unit): View = TextView(this).apply {
        text = t
        textSize = 15f
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.parseColor("#FA8072")) }
        setOnClickListener { onClick() }
        layoutParams = lpTop(8)
    }

    private fun check(t: String, v: Boolean, onChange: (Boolean) -> Unit) = CheckBox(this).apply {
        text = t
        isChecked = v
        setOnCheckedChangeListener { _, b -> onChange(b) }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
