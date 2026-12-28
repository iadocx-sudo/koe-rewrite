package jp.himmel.claudebtn

/** Claudeアプリの画面の上の部品から、「使用状況」を安全に開ける道を選ぶ（説明は Usage.kt の先頭） */
object UsagePath {
    /** 画面の上から、この割合までを「上の部品」とみなす */
    const val TOP = 0.13f

    class Part(val label: String, val x: Int, val y: Int, val ref: Any? = null)

    private val NUM = Regex("^\\d{1,3}\\s*[%％]?$")
    private val USE = listOf("使用状況", "使用量", "使用率", "使用済み", "利用状況", "利用制限", "使用制限", "usage", "limit used")
    private val BACK = listOf("戻る", "back", "navigate up")
    private val MENU = listOf("メニュー", "サイドバー", "ナビゲーション", "ドロワー", "menu", "sidebar", "drawer", "navigation")

    /** 使用率の輪。右半分にある、数字だけの部品か「使用量」などの名前が付いた部品（チャット名と間違えないよう、長い名前は除く） */
    fun ring(parts: List<Part>, sw: Int, sh: Int): Part? {
        val a = parts.filter { it.y > sh * 0.03f && it.y < sh * TOP && it.x > sw * 0.4f && it.x < sw * 0.95f && it.label.length <= 60 }
        return a.firstOrNull { p -> USE.any { p.label.lowercase().contains(it) } } ?: a.firstOrNull { NUM.matches(it.label) }
    }

    /** ホーム（新規チャットの画面）か。左上が「戻る」ならチャットの中。はっきりしない時は false（＝動かない） */
    fun isHome(parts: List<Part>, sw: Int, sh: Int): Boolean {
        val a = parts.filter { it.y > sh * 0.03f && it.y < sh * TOP && it.x < sw * 0.2f && it.label.length <= 40 }.map { it.label.lowercase() }
        return a.none { l -> BACK.any { l.contains(it) } } && a.any { l -> MENU.any { l.contains(it) } }
    }
}
