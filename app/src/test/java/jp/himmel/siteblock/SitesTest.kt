package jp.himmel.siteblock

import org.junit.Assert.*
import org.junit.Test

class SitesTest {
    private fun hit(shown: String, vararg reg: String) =
        Sites.host(shown)?.let { h -> Sites.match(h, reg.mapNotNull { Sites.entry(it) }) } != null

    @Test fun entry() {
        assertEquals("youtube.com", Sites.entry("https://m.youtube.com/watch?v=1&t=2"))
        assertEquals("youtube.com", Sites.entry(" WWW.YouTube.com/ "))
        assertEquals("youtube.com", Sites.entry("面白い動画 https://www.youtube.com/shorts/a"))
        assertEquals("m.co", Sites.entry("m.co"))
        assertEquals("youtube", Sites.entry("youtube"))
        assertNull(Sites.entry("")); assertNull(Sites.entry("a")); assertNull(Sites.entry("猫 動画"))
    }

    @Test fun variants() {
        for (u in listOf("youtube.com", "m.youtube.com", "https://www.youtube.com/watch?v=x", "music.youtube.com:443/a", "\u200eyoutube.com"))
            assertTrue(u, hit(u, "https://www.youtube.com/watch?v=abc"))
        assertTrue(hit("youtube-nocookie.com", "youtube"))
        assertTrue(hit("example.com"))
    }

    @Test fun notBlocked() {
        for (u in listOf("notyoutube.com", "youtube.com.evil.net", "google.com/search?q=youtube.com", "youtube 猫", "検索またはアドレスを入力"))
            assertFalse(u, hit(u, "youtube.com"))
        assertFalse(hit("netflix.com", "x.com"))
    }
}
