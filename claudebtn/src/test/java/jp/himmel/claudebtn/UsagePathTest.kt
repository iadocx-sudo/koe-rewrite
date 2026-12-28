package jp.himmel.claudebtn

import org.junit.Assert.*
import org.junit.Test

class UsagePathTest {
    private fun p(l: String, x: Int, y: Int = 228) = UsagePath.Part(l, x, y)
    private fun ring(vararg a: UsagePath.Part) = UsagePath.ring(a.toList(), 1220, 2712)?.label
    private fun home(vararg a: UsagePath.Part) = UsagePath.isHome(a.toList(), 1220, 2712)

    @Test fun ringByNumber() = assertEquals("91", ring(p("戻る", 77), p("2026", 500), p("91", 646), p("その他", 1130)))
    @Test fun ringByName() = assertEquals("使用量 91%", ring(p("12", 600), p("使用量 91%", 760)))
    @Test fun noRing() = assertNull(ring(p("戻る", 77), p("理事会の議事録", 300), p("91", 200), p("91", 646, 1500), p("6:29", 60, 70)))
    @Test fun homeOnly() { assertTrue(home(p("メニューを開く", 77))); assertFalse(home(p("戻る", 77))); assertFalse(home(p("ナビゲーションを戻る", 77))); assertFalse(home(p("?", 77))); assertFalse(home()) }
}
