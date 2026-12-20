package jp.himmel.koerewrite

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("koe", Context.MODE_PRIVATE)

    init {
        // v12: the default model moved to the faster "lite" family
        if (!sp.getBoolean("migV12", false)) {
            val e = sp.edit().putBoolean("migV12", true)
            if ((sp.getString("model", "") ?: "") == "gemini-flash-latest") e.putString("model", DEFAULT_MODEL)
            e.apply()
        }
        Gemini.attach(sp)
    }

    var apiKey: String
        get() = sp.getString("apiKey", "") ?: ""
        set(v) = sp.edit().putString("apiKey", cleanKey(v)).apply()

    /** used only when Google refuses the main key */
    var apiKey2: String
        get() = sp.getString("apiKey2", "") ?: ""
        set(v) = sp.edit().putString("apiKey2", cleanKey(v)).apply()

    val lastOk: String get() = sp.getString("lastOk", "") ?: ""
    val lastFail: String get() = sp.getString("lastFail", "") ?: ""

    /** true: tap = AI rewrite, long press = voice / false: the other way round */
    var tapRewrite: Boolean
        get() = sp.getBoolean("tapRewrite", true)
        set(v) = sp.edit().putBoolean("tapRewrite", v).apply()

    var model: String
        get() = (sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL).ifBlank { DEFAULT_MODEL }
        set(v) = sp.edit().putString("model", v.trim()).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("autoStart", true)
        set(v) = sp.edit().putBoolean("autoStart", v).apply()

    var autoReturn: Boolean
        get() = sp.getBoolean("autoReturn", true)
        set(v) = sp.edit().putBoolean("autoReturn", v).apply()

    var replaceField: Boolean
        get() = sp.getBoolean("replaceField", true)
        set(v) = sp.edit().putBoolean("replaceField", v).apply()

    var useScreen: Boolean
        get() = sp.getBoolean("useScreen", true)
        set(v) = sp.edit().putBoolean("useScreen", v).apply()

    var floatButton: Boolean
        get() = sp.getBoolean("floatButton", true)
        set(v) = sp.edit().putBoolean("floatButton", v).apply()

    /** bubble position: distance from screen right edge / above keyboard top, in px (-1 = default) */
    var bubbleRight: Int
        get() = sp.getInt("bubbleRight", -1)
        set(v) = sp.edit().putInt("bubbleRight", v).apply()

    var bubbleAbove: Int
        get() = sp.getInt("bubbleAbove", -1)
        set(v) = sp.edit().putInt("bubbleAbove", v).apply()

    /** Claudeアプリ表示中だけナビバー左右に ☰ / 送信 ボタンを出す */
    var claudeNav: Boolean
        get() = sp.getBoolean("claudeNav", true)
        set(v) = sp.edit().putBoolean("claudeNav", v).apply()

    var voiceEnter: Boolean
        get() = sp.getBoolean("voiceEnter", true)
        set(v) = sp.edit().putBoolean("voiceEnter", v).apply()

    /** IME that was active before switching to こえリライト (to return to it reliably) */
    var prevIme: String
        get() = sp.getString("prevIme", "") ?: ""
        set(v) = sp.edit().putString("prevIme", v).apply()

    var aiPolish: Boolean
        get() = sp.getBoolean("aiPolish", true)
        set(v) = sp.edit().putBoolean("aiPolish", v).apply()

    var alwaysShot: Boolean
        get() = sp.getBoolean("alwaysShot", false)
        set(v) = sp.edit().putBoolean("alwaysShot", v).apply()

    var lastError: String
        get() = sp.getString("lastError", "") ?: ""
        set(v) = sp.edit().putString("lastError", v).apply()

    var extraRule: String
        get() = sp.getString("extraRule", "") ?: ""
        set(v) = sp.edit().putString("extraRule", v).apply()

    companion object {
        /** removes line breaks, spaces, quotes and invisible characters picked up when copying */
        fun cleanKey(v: String) = v.filter { it in '!'..'~' && it != '"' && it != '\'' && it != '`' }

        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
        val FALLBACK_MODELS = listOf("gemini-flash-latest", "gemini-2.5-flash", "gemini-flash-lite-latest", "gemini-2.5-flash-lite")
    }
}
