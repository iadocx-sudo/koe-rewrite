package jp.himmel.claudebtn

import java.util.Calendar

/** Claudeアプリの「使用状況」画面に出ている文字から、現在のセッション（5時間枠）の値だけを取り出す */
object UsageParser {
    data class Result(val pct: Int, val resetAt: Long)

    private val START = listOf("現在のセッション", "Current session")
    private val END = listOf("週間制限", "すべてのモデル", "Weekly limits", "All models")
    private val PCT = Regex("(\\d{1,3})\\s*[%％]")
    private val TIME = Regex("(午前|午後)?\\s*(\\d{1,2}):(\\d{2})\\s*(AM|PM)?", RegexOption.IGNORE_CASE)
    const val WINDOW = 5 * 60 * 60 * 1000L

    fun parse(texts: List<String>, now: Long): Result? {
        val all = texts.joinToString("\n")
        val s = START.map { all.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: return null
        val e = END.map { all.indexOf(it, s, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: all.length
        val part = all.substring(s, e)
        val pct = PCT.find(part)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        return Result(pct, resetTime(part, now))
    }

    /** 「午後1:10」→ 次に来るその時刻。読めない・5時間より先なら、最長の5時間後とみなす */
    private fun resetTime(part: String, now: Long): Long {
        val m = TIME.find(part) ?: return now + WINDOW
        var h = m.groupValues[2].toInt()
        val mark = (m.groupValues[1] + m.groupValues[4]).uppercase()
        if (mark == "午後" || mark == "PM") { if (h < 12) h += 12 } else if ((mark == "午前" || mark == "AM") && h == 12) h = 0
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m.groupValues[3].toInt())
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        return if (c.timeInMillis - now > WINDOW + 60_000) now + WINDOW else c.timeInMillis
    }
}
