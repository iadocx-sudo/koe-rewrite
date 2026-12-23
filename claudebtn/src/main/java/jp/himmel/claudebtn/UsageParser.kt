package jp.himmel.claudebtn

import java.util.Calendar

/** Claudeアプリの「使用状況」画面に出ている文字から、現在のセッション（5時間枠）の値だけを取り出す */
object UsageParser {
    /** resetKnown=false：リセット時刻が読めず、最長の5時間後と仮置き。week：週間制限(すべてのモデル)の使用率、読めなければ-1 */
    data class Result(val pct: Int, val resetAt: Long, val resetKnown: Boolean, val week: Int)

    private val START = listOf("現在のセッション", "Current session")
    private val END = listOf("週間制限", "すべてのモデル", "Weekly limits", "All models")
    private val WEEK = listOf("すべてのモデル", "All models")
    private val PCT = Regex("(\\d{1,3})\\s*[%％]")
    private val TIME = Regex("(午前|午後)?\\s*(\\d{1,2}):(\\d{2})\\s*(AM|PM)?", RegexOption.IGNORE_CASE)
    const val WINDOW = 5 * 60 * 60 * 1000L

    fun parse(texts: List<String>, now: Long): Result? {
        val all = texts.joinToString("\n")
        val s = START.map { all.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: return null
        val e = END.map { all.indexOf(it, s, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: all.length
        val part = all.substring(s, e)
        val pct = PCT.find(part)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        val reset = resetTime(part, now)
        return Result(pct, reset ?: (now + WINDOW), reset != null, week(all, s))
    }

    private fun week(all: String, from: Int): Int {
        val w = WEEK.map { all.indexOf(it, from, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: return -1
        return PCT.find(all, w)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 } ?: -1
    }

    /** 「午後1:10」→ 次に来るその時刻。読めない・5時間より先なら null */
    private fun resetTime(part: String, now: Long): Long? {
        val m = TIME.find(part) ?: return null
        var h = m.groupValues[2].toInt()
        val mark = (m.groupValues[1] + m.groupValues[4]).uppercase()
        if (mark == "午後" || mark == "PM") { if (h < 12) h += 12 } else if ((mark == "午前" || mark == "AM") && h == 12) h = 0
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m.groupValues[3].toInt())
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_MONTH, 1)
        return if (c.timeInMillis - now > WINDOW + 60_000) null else c.timeInMillis
    }

    /** Claudeアプリの「設定」一覧画面か（チャット本文の単語で誤判定しないよう、見出しの完全一致で見る） */
    fun isSettings(texts: List<String>): Boolean {
        val t = texts.map { it.trim() }.toSet()
        return listOf(listOf("設定", "請求", "使用状況", "プライバシー"), listOf("Settings", "Billing", "Usage", "Privacy")).any { t.containsAll(it) }
    }

    /** 数字の古さ。10分未満は付けない */
    fun age(at: Long, now: Long): String {
        val m = (now - at) / 60_000
        return if (at <= 0 || m < 10) "" else if (m < 60) " ${m}分前" else " ${m / 60}時間前"
    }

    /** 回復までの残り。「1時25分」「2時間」「31分」 */
    fun remain(ms: Long): String {
        val m = (ms + 59_999) / 60_000
        return when { m < 60 -> "${m}分"; m % 60 == 0L -> "${m / 60}時間"; else -> "${m / 60}時${m % 60}分" }
    }

    /**
     * 表示文字。mode 0 = 5時間枠と週の使用率（どちらも使った量） / 1 = 5時間枠と回復までの残り時間。
     * 横に伸ばすと下のタブのアイコンに被るので、長くなる時は2行にする。
     */
    fun label(pct: Int, week: Int, resetAt: Long, resetKnown: Boolean, mode: Int, at: Long, now: Long): String {
        val old = age(at, now)
        return if (mode == 0) "$pct% 週" + (if (week >= 0) "$week%" else "?") + (if (old.isEmpty()) "" else "\n" + old.trim())
        else "$pct%$old\n残り" + (if (resetKnown) remain(resetAt - now) else "?")
    }
}
