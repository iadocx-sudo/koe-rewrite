package jp.himmel.silentcamera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

/** 三分割の線 */
class GridLines(c: Context) : View(c) {
    private val p = Paint().apply { color = 0x88FFFFFF.toInt(); strokeWidth = resources.displayMetrics.density }
    override fun onDraw(c: Canvas) {
        for (i in 1..2) {
            c.drawLine(width * i / 3f, 0f, width * i / 3f, height.toFloat(), p)
            c.drawLine(0f, height * i / 3f, width.toFloat(), height * i / 3f, p)
        }
    }
}

/** ドキュメントの四隅を指で直す画面 */
class CropView(c: Context, private val bmp: Bitmap, val pts: Array<PointF>) : View(c) {
    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC94D.toInt(); strokeWidth = 2.5f * d; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFC94D }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()
    private var hold = -1

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val m = 24 * d
        val k = min((w - 2 * m) / bmp.width, (h - 2 * m) / bmp.height)
        val x = (w - bmp.width * k) / 2; val y = (h - bmp.height * k) / 2
        r.set(x, y, x + bmp.width * k, y + bmp.height * k)
    }
    private fun at(i: Int) = PointF(r.left + pts[i].x * r.width(), r.top + pts[i].y * r.height())

    override fun onDraw(c: Canvas) {
        c.drawBitmap(bmp, null, r, img)
        val q = Path()
        for (i in 0..3) { val a = at(i); if (i == 0) q.moveTo(a.x, a.y) else q.lineTo(a.x, a.y) }
        q.close(); c.drawPath(q, fill); c.drawPath(q, line)
        for (i in 0..3) { val a = at(i); c.drawCircle(a.x, a.y, 10 * d, dot); c.drawCircle(a.x, a.y, 10 * d, line) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                hold = (0..3).minByOrNull { val a = at(it); hypot(a.x - e.x, a.y - e.y) }!!
                val a = at(hold); if (hypot(a.x - e.x, a.y - e.y) > 60 * d) hold = -1
            }
            MotionEvent.ACTION_MOVE -> if (hold >= 0) {
                pts[hold].set(((e.x - r.left) / r.width()).coerceIn(0f, 1f), ((e.y - r.top) / r.height()).coerceIn(0f, 1f))
                invalidate()
            }
            else -> hold = -1
        }
        return true
    }
}
