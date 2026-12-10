package il.knesset.presence

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Donut chart: one slice per faction's present members, plus a grey slice for those absent. */
class PieView(ctx: Context, private val bold: Typeface, private val regular: Typeface) : View(ctx) {

    data class Slice(val value: Int, val color: Int, val label: String, val detail: String)

    private var slices: List<Slice> = emptyList()
    private var centerBig = ""
    private var centerSmall = ""
    private var selected = -1
    var onSelect: ((Int) -> Unit)? = null

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF0A3542.toInt() }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF5B6B75.toInt() }
    private val oval = RectF()
    private val d = resources.displayMetrics.density

    fun set(slices: List<Slice>, big: String, small: String) {
        this.slices = slices
        centerBig = big
        centerSmall = small
        if (selected >= slices.size) selected = -1
        invalidate()
    }

    fun clearSelection() { selected = -1; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val s = min(w, (240 * d).toInt())
        setMeasuredDimension(w, s)
    }

    private fun geometry(): Triple<Float, Float, Float> {
        val size = min(width, height).toFloat()
        val stroke = size * 0.16f
        return Triple(width / 2f, height / 2f, size / 2f - stroke / 2f - 6 * d)
    }

    override fun onDraw(c: Canvas) {
        val total = slices.sumOf { it.value }
        val (cx, cy, r) = geometry()
        val stroke = min(width, height) * 0.16f
        if (total > 0) {
            var start = -90f
            slices.forEachIndexed { i, s ->
                if (s.value <= 0) return@forEachIndexed
                val sweep = 360f * s.value / total
                val rr = if (i == selected) r + 4 * d else r
                oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
                arcPaint.color = s.color
                arcPaint.strokeWidth = if (i == selected) stroke + 8 * d else stroke
                // a hairline gap between slices
                val gap = if (sweep > 2f) 0.8f else 0f
                c.drawArc(oval, start + gap / 2, sweep - gap, false, arcPaint)
                start += sweep
            }
        }
        val big: String
        val small: String
        if (selected in slices.indices) {
            big = slices[selected].detail
            small = slices[selected].label
        } else {
            big = centerBig; small = centerSmall
        }
        bigPaint.typeface = bold
        bigPaint.textSize = r * 0.42f
        smallPaint.typeface = regular
        smallPaint.textSize = r * 0.17f
        // keep the label inside the hole
        val maxW = (r - stroke / 2) * 1.7f
        while (smallPaint.measureText(small) > maxW && smallPaint.textSize > 8 * d) smallPaint.textSize -= d
        c.drawText(big, cx, cy + bigPaint.textSize * 0.25f, bigPaint)
        c.drawText(small, cx, cy + bigPaint.textSize * 0.25f + smallPaint.textSize * 1.6f, smallPaint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action != MotionEvent.ACTION_UP) return super.onTouchEvent(e)
        val (cx, cy, r) = geometry()
        val stroke = min(width, height) * 0.16f
        val dist = hypot(e.x - cx, e.y - cy)
        val total = slices.sumOf { it.value }
        if (total == 0 || dist < r - stroke || dist > r + stroke) {
            selected = -1; invalidate(); onSelect?.invoke(-1); return true
        }
        var ang = Math.toDegrees(atan2((e.y - cy).toDouble(), (e.x - cx).toDouble())).toFloat() + 90f
        if (ang < 0) ang += 360f
        var acc = 0f
        var hit = -1
        for (i in slices.indices) {
            acc += 360f * slices[i].value / total
            if (ang <= acc) { hit = i; break }
        }
        selected = if (hit == selected) -1 else hit
        invalidate()
        onSelect?.invoke(selected)
        performClick()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
