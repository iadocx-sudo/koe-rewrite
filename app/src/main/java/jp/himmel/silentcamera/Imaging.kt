package jp.himmel.silentcamera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object Imaging {
    val FILTERS = listOf("なし", "鮮やか", "暖かい", "涼しい", "モノクロ", "セピア", "くっきり")

    fun matrix(name: String): ColorMatrix? = when (name) {
        "鮮やか" -> ColorMatrix().apply { setSaturation(1.45f) }
        "暖かい" -> ColorMatrix(floatArrayOf(1.1f,0f,0f,0f,6f, 0f,1.02f,0f,0f,2f, 0f,0f,0.86f,0f,0f, 0f,0f,0f,1f,0f))
        "涼しい" -> ColorMatrix(floatArrayOf(0.88f,0f,0f,0f,0f, 0f,1f,0f,0f,2f, 0f,0f,1.12f,0f,8f, 0f,0f,0f,1f,0f))
        "モノクロ" -> ColorMatrix().apply { setSaturation(0f) }
        "セピア" -> ColorMatrix().apply {
            setSaturation(0f)
            postConcat(ColorMatrix(floatArrayOf(1.08f,0f,0f,0f,12f, 0f,0.96f,0f,0f,4f, 0f,0f,0.76f,0f,0f, 0f,0f,0f,1f,0f)))
        }
        "くっきり" -> contrast(1.25f, -26f)
        else -> null
    }

    private fun contrast(k: Float, o: Float) =
        ColorMatrix(floatArrayOf(k,0f,0f,0f,o, 0f,k,0f,0f,o, 0f,0f,k,0f,o, 0f,0f,0f,1f,0f))

    /** 向きを直して読む。maxPx（総画素）を超えるなら縮める */
    fun load(f: File, maxPx: Long): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth.toLong() * o.outHeight / (s.toLong() * s) > maxPx) s *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
            ?: throw IllegalStateException("画像を読めません")
        val e = ExifInterface(f.path)
        if (e.rotationDegrees == 0 && !e.isFlipped) return b
        val m = Matrix()
        if (e.isFlipped) m.postScale(-1f, 1f)
        m.postRotate(e.rotationDegrees.toFloat())
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).also { if (it !== b) b.recycle() }
    }

    private val KEEP = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF
    )

    /** 書き終わってから置き換えるので、途中で失敗しても元の写真は残る */
    fun save(b: Bitmap, f: File, q: Int = 96) {
        val old = try { ExifInterface(f.path) } catch (_: Exception) { null }
        val t = File(f.path + ".tmp")
        t.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
        if (old != null) try {
            val n = ExifInterface(t.path)
            KEEP.forEach { k -> old.getAttribute(k)?.let { n.setAttribute(k, it) } }
            n.saveAttributes()
        } catch (_: Exception) {}
        if (!t.renameTo(f)) throw IllegalStateException("保存できません")
    }

    fun filter(f: File, name: String) {
        val m = matrix(name) ?: return
        val src = load(f, 26_000_000)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        save(out, f)
    }

    /** 人物を切り抜いて背景をぼかす。人が写っていなければfalse（写真はそのまま） */
    fun portrait(f: File): Boolean {
        val src = load(f, 26_000_000)
        val k = 640f / max(src.width, src.height)
        val small = Bitmap.createScaledBitmap(src, (src.width * k).roundToInt(), (src.height * k).roundToInt(), true)
        val seg = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
        )
        val mask = try { Tasks.await(seg.process(InputImage.fromBitmap(small, 0)), 20, TimeUnit.SECONDS) } finally { seg.close() }
        val buf = mask.buffer.apply { rewind() }
        val px = IntArray(mask.width * mask.height)
        var hit = 0
        for (i in px.indices) {
            val c = ((buf.float - 0.35f) / 0.4f).coerceIn(0f, 1f)
            if (c > 0.5f) hit++
            px[i] = (c * 255).toInt() shl 24
        }
        if (hit < px.size * 0.02) return false
        val alpha = Bitmap.createBitmap(px, mask.width, mask.height, Bitmap.Config.ARGB_8888)
        val bg = blur(small, max(4, small.width / 60))
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val all = Rect(0, 0, src.width, src.height)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(bg, null, all, p)
        c.saveLayer(RectF(all), null)
        c.drawBitmap(src, 0f, 0f, null)
        c.drawBitmap(alpha, null, all, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        c.restore()
        save(out, f)
        return true
    }

    /** 箱ぼかしを3回（ガウスに近い） */
    private fun blur(b: Bitmap, r: Int): Bitmap {
        val w = b.width; val h = b.height
        var a = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        var t = IntArray(w * h)
        fun pass(s: IntArray, d: IntArray, n: Int, lines: Int, step: Int, line: Int) {
            for (y in 0 until lines) {
                val o = y * line
                var sr = 0; var sg = 0; var sb = 0
                for (i in -r..r) { val c = s[o + i.coerceIn(0, n - 1) * step]; sr += c shr 16 and 255; sg += c shr 8 and 255; sb += c and 255 }
                val q = 2 * r + 1
                for (x in 0 until n) {
                    d[o + x * step] = (255 shl 24) or (sr / q shl 16) or (sg / q shl 8) or (sb / q)
                    val i = s[o + min(x + r + 1, n - 1) * step]; val e = s[o + max(x - r, 0) * step]
                    sr += (i shr 16 and 255) - (e shr 16 and 255); sg += (i shr 8 and 255) - (e shr 8 and 255); sb += (i and 255) - (e and 255)
                }
            }
        }
        repeat(3) { pass(a, t, w, h, 1, w); pass(t, a, h, w, w, 1) }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }

    /** 明るい紙の四隅を推定（左上・右上・右下・左下、0〜1）。自信がなければ少し内側の枠 */
    fun corners(src: Bitmap): Array<PointF> {
        val def = arrayOf(PointF(.06f, .06f), PointF(.94f, .06f), PointF(.94f, .94f), PointF(.06f, .94f))
        val k = 260f / max(src.width, src.height)
        val w = max(8, (src.width * k).toInt()); val h = max(8, (src.height * k).toInt())
        val px = IntArray(w * h)
        Bitmap.createScaledBitmap(src, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
        val g = IntArray(px.size) { val c = px[it]; ((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10 }
        val hist = IntArray(256); g.forEach { hist[it]++ }
        // 大津の方法で、紙と背景を分ける明るさを決める
        var sum = 0.0; for (i in 0..255) sum += i.toDouble() * hist[i]
        var wb = 0; var sb = 0.0; var best = 0.0; var th = 128
        for (i in 0..255) {
            wb += hist[i]; if (wb == 0) continue
            val wf = g.size - wb; if (wf == 0) break
            sb += i.toDouble() * hist[i]
            val d = sb / wb - (sum - sb) / wf
            val v = wb.toDouble() * wf * d * d
            if (v > best) { best = v; th = i }
        }
        val seen = BooleanArray(g.size); val q = IntArray(g.size)
        var res: Array<PointF>? = null; var top = 0
        for (st in g.indices) {
            if (seen[st] || g[st] <= th) continue
            var a = 0; var z = 0; q[z++] = st; seen[st] = true
            val e = IntArray(4) { st }
            while (a < z) {
                val i = q[a++]; val x = i % w; val y = i / w
                if (x + y < e[0] % w + e[0] / w) e[0] = i
                if (x - y > e[1] % w - e[1] / w) e[1] = i
                if (x + y > e[2] % w + e[2] / w) e[2] = i
                if (x - y < e[3] % w - e[3] / w) e[3] = i
                if (x > 0 && !seen[i - 1] && g[i - 1] > th) { seen[i - 1] = true; q[z++] = i - 1 }
                if (x < w - 1 && !seen[i + 1] && g[i + 1] > th) { seen[i + 1] = true; q[z++] = i + 1 }
                if (y > 0 && !seen[i - w] && g[i - w] > th) { seen[i - w] = true; q[z++] = i - w }
                if (y < h - 1 && !seen[i + w] && g[i + w] > th) { seen[i + w] = true; q[z++] = i + w }
            }
            if (z > top) {
                top = z
                val c = e.map { PointF((it % w).toFloat(), (it / w).toFloat()) }
                var ar = 0f
                for (i in 0..3) { val n = c[(i + 1) % 4]; ar += c[i].x * n.y - n.x * c[i].y }
                ar = Math.abs(ar) / 2
                res = if (ar > g.size * 0.12f && z > ar * 0.7f && z < ar * 1.35f)
                    Array(4) { PointF(c[it].x / (w - 1), c[it].y / (h - 1)) } else null
            }
        }
        return res ?: def
    }

    /** 四隅を長方形に引き伸ばして、斜めから撮った書類を正面にする */
    fun flatten(src: Bitmap, c: Array<PointF>, mono: Boolean): Bitmap {
        val p = c.map { PointF(it.x * src.width, it.y * src.height) }
        fun d(a: PointF, b: PointF) = hypot(a.x - b.x, a.y - b.y)
        var w = max(d(p[0], p[1]), d(p[3], p[2])); var h = max(d(p[0], p[3]), d(p[1], p[2]))
        val k = min(1f, 3500f / max(w, h)); w = max(16f, w * k); h = max(16f, h * k)
        val m = Matrix()
        m.setPolyToPoly(
            floatArrayOf(p[0].x, p[0].y, p[1].x, p[1].y, p[2].x, p[2].y, p[3].x, p[3].y), 0,
            floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, 4
        )
        val out = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val cm = if (mono) ColorMatrix().apply { setSaturation(0f); postConcat(contrast(1.6f, -50f)) } else contrast(1.15f, -8f)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) })
        }
        return out
    }

    /** 複数枚を1枚にまとめる（相手が複数枚を受け取れないとき用） */
    fun join(files: List<File>, out: File) {
        val cols = if (files.size <= 2) files.size else 2
        val cw = 1400; val gap = 16
        val b = files.map { f ->
            val s = load(f, 4_000_000)
            Bitmap.createScaledBitmap(s, cw, s.height * cw / s.width, true)
        }
        val rows = b.chunked(cols)
        val o = Bitmap.createBitmap(cols * cw + (cols - 1) * gap, rows.sumOf { r -> r.maxOf { it.height } + gap } - gap, Bitmap.Config.ARGB_8888)
        val c = Canvas(o).apply { drawColor(Color.WHITE) }
        var y = 0
        rows.forEach { r ->
            r.forEachIndexed { i, x -> c.drawBitmap(x, (i * (cw + gap)).toFloat(), y.toFloat(), null) }
            y += r.maxOf { it.height } + gap
        }
        out.outputStream().use { o.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }
}
