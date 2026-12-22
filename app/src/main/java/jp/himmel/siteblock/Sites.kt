package jp.himmel.siteblock

import android.content.Context

object Sites {
    /** 動作テスト用に常にブロックするサイト（IANAの例示用ドメイン） */
    const val TEST = "example.com"

    private val HOST = Regex("""^[\p{L}\p{N}]([\p{L}\p{N}_-]*[\p{L}\p{N}])?(\.[\p{L}\p{N}]([\p{L}\p{N}_-]*[\p{L}\p{N}])?)+$""")
    private val KEYWORD = Regex("""^[\p{L}\p{N}][\p{L}\p{N}-]{2,}$""")
    private val PREFIX = Regex("""^(www\d*|m|mobile|sp|touch|amp)\.(?=.+\.)""")

    /** アドレス欄の文字 → ホスト名。ドメインでなければ null */
    fun host(raw: String): String? {
        // 不可視の方向制御文字などを除く
        var s = raw.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }.trim().lowercase()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        s = s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfterLast('@').substringBefore(':').removeSuffix(".")
        return if (HOST.matches(s)) s else null
    }

    /**
     * 登録用。URLを丸ごと貼ってもサイト名だけにする（https://m.youtube.com/watch?v=1 → youtube.com）。
     * ドットの無い語（例: youtube）は「その語を含むサイト全部」として扱う
     */
    fun entry(raw: String): String? {
        val url = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(raw)?.value ?: raw
        host(url)?.let { return PREFIX.replace(it, "") }
        val k = url.trim().lowercase()
        return if (KEYWORD.matches(k)) k else null
    }

    fun match(host: String, list: List<String>): String? =
        (list + TEST).firstOrNull {
            if (it.contains('.')) host == it || host.endsWith(".$it") else host.contains(it)
        }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("siteblock", Context.MODE_PRIVATE)

    fun load(c: Context): List<String> =
        (sp(c).getString("sites", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun save(c: Context, list: List<String>) {
        sp(c).edit().putString("sites", list.joinToString("\n")).apply()
    }
}
