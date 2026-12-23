package jp.himmel.claudebtn

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class UsageParserTest {
    private fun at(h: Int, m: Int) = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 22, h, m, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    // 実際のスクショ（12:39）と同じ並び
    private val shot = listOf("使用状況", "2 倍の使用量と無料リセット", "1月3日 16:00 GMT-8まで最大 2 倍", "完全リセット",
        "無料でリセット", "現在のセッション", "40% 使用済み", "午後1:10にリセットされます", "週間制限", "すべてのモデル", "6% 使用済み", "午前9:00 (火)にリセットされます")

    @Test fun screenshot() {
        val r = UsageParser.parse(shot, at(12, 39))!!
        assertEquals(40, r.pct); assertEquals(at(13, 10), r.resetAt)
    }
    @Test fun mergedNode() = assertEquals(40, UsageParser.parse(listOf("現在のセッション, 40% 使用済み, 午後1:10にリセットされます"), at(12, 39))!!.pct)
    @Test fun overMidnight() {
        val r = UsageParser.parse(listOf("現在のセッション", "5% 使用済み", "午前1:10にリセットされます"), at(22, 0))!!
        assertEquals(at(22, 0) + (3 * 60 + 10) * 60_000L, r.resetAt)
    }
    @Test fun english() = assertEquals(at(13, 10), UsageParser.parse(listOf("Current session", "40% used", "Resets 1:10 PM", "Weekly limits"), at(12, 39))!!.resetAt)
    @Test fun weeklyIsNotUsed() = assertNull(UsageParser.parse(listOf("現在のセッション", "週間制限", "6% 使用済み"), at(12, 0)))
    @Test fun otherScreen() = assertNull(UsageParser.parse(listOf("チャット", "売上40%"), at(12, 0)))

    private fun label(t: List<String>, mode: Int, now: Long) =
        UsageParser.parse(t, now)!!.let { UsageParser.label(it.pct, it.week, it.resetAt, it.resetKnown, mode, now, now) }
    @Test fun weekLabel() = assertEquals("40% 週6%", label(shot, 0, at(12, 39)))
    @Test fun minutesLabel() = assertEquals("40%\n残り31分", label(shot, 1, at(12, 39)))
    @Test fun lastMinute() = assertEquals("40%\n残り1分", label(shot, 1, at(13, 9) + 59_000))
    @Test fun unknownIsNotGuessed() {
        val t = listOf("現在のセッション", "0% 使用済み")
        assertEquals("0%\n残り?", label(t, 1, at(12, 0))); assertEquals("0% 週?", label(t, 0, at(12, 0)))
    }
    @Test fun hours() {
        val m = 60_000L
        assertEquals("1時25分", UsageParser.remain(85 * m)); assertEquals("3時42分", UsageParser.remain(222 * m))
        assertEquals("1時間", UsageParser.remain(60 * m)); assertEquals("59分", UsageParser.remain(59 * m)); assertEquals("5時間", UsageParser.remain(300 * m))
    }
    @Test fun oldNumber() {
        val n = at(12, 0); val a = n - 25 * 60_000L
        assertEquals("40% 週6%\n25分前", UsageParser.label(40, 6, n + 85 * 60_000L, true, 0, a, n))
        assertEquals("40% 25分前\n残り1時25分", UsageParser.label(40, 6, n + 85 * 60_000L, true, 1, a, n))
    }
    @Test fun ageLabel() {
        val n = at(12, 0)
        assertEquals("", UsageParser.age(n - 9 * 60_000L, n)); assertEquals("", UsageParser.age(0, n))
        assertEquals(" 25分前", UsageParser.age(n - 25 * 60_000L, n)); assertEquals(" 2時間前", UsageParser.age(n - 130 * 60_000L, n))
    }
    @Test fun settingsScreen() {
        assertTrue(UsageParser.isSettings(listOf("設定", "Pro", "アカウント", "請求", "使用状況", "19", "外観", "プライバシー")))
        assertFalse(UsageParser.isSettings(shot))
        assertFalse(UsageParser.isSettings(listOf("設定→請求と使用状況、プライバシーを確認してください")))
    }
}
