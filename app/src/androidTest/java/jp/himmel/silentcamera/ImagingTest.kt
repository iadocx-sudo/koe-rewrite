package jp.himmel.silentcamera

import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ImagingTest {
    private val i = InstrumentationRegistry.getInstrumentation()
    private fun put(n: String, out: String): File {
        val f = File(i.targetContext.getExternalFilesDir(null), out)
        i.context.assets.open(n).use { a -> f.outputStream().use { a.copyTo(it) } }
        return f
    }

    @Test fun portrait() {
        val f = put("person.jpg", "portrait.jpg")
        val a = Imaging.load(f, 26_000_000)
        assertTrue(Imaging.portrait(f))
        val b = Imaging.load(f, 26_000_000)
        assertTrue(a.width == b.width && a.height == b.height)
        // 顔は変わらず、背景（右上の旗・機体）はぼける
        fun diff(x0: Int, y0: Int): Double {
            var s = 0L; var n = 0
            for (y in y0 until y0 + 200 step 3) for (x in x0 until x0 + 200 step 3) { s += abs(Color.green(a.getPixel(x, y)) - Color.green(b.getPixel(x, y))); n++ }
            return s.toDouble() / n
        }
        val face = diff(600, 250); val back = diff(1000, 60)
        Log.i("ImgTest", "face=$face back=$back")
        assertTrue(face < 4 && back > face * 1.5)
    }

    @Test fun document() {
        val f = put("doc.jpg", "doc.jpg")
        val b = Imaging.load(f, 26_000_000)
        val c = Imaging.corners(b)
        Log.i("ImgTest", c.joinToString { "%.0f,%.0f".format(it.x * 1500, it.y * 2000) })
        val w = arrayOf(420 to 350, 1230 to 470, 1330 to 1700, 250 to 1580)
        w.forEachIndexed { k, (x, y) -> assertTrue("corner $k", abs(c[k].x * 1500 - x) < 25 && abs(c[k].y * 2000 - y) < 25) }
        Imaging.save(Imaging.flatten(b, c, false), f)
    }
}
