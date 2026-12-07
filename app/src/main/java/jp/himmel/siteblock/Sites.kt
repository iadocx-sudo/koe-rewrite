package jp.himmel.siteblock

import android.content.Context

object Sites {
    /** "https://www.youtube.com/watch?v=1" → "youtube.com"。ドメインでなければ null */
    fun normalize(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty() || s.contains(' ')) return null
        s = s.substringAfter("://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        s = s.removePrefix("www.")
        if (!s.contains('.') || s.startsWith('.') || s.endsWith('.')) return null
        return s
    }

    /** サブドメイン（m.youtube.com 等）も一致扱い */
    fun match(host: String, list: List<String>): String? =
        list.firstOrNull { host == it || host.endsWith(".$it") }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("siteblock", Context.MODE_PRIVATE)

    fun load(c: Context): List<String> =
        (sp(c).getString("sites", "") ?: "").split("\n").filter { it.isNotBlank() }

    fun save(c: Context, list: List<String>) {
        sp(c).edit().putString("sites", list.joinToString("\n")).apply()
    }
}
