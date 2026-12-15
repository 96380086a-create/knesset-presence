package il.knesset.presence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The plenum as a half circle of 120 seats. Each seat is one MK in his or her faction's colour:
 * a full dot when in the building, an empty ring when not. Opposition on the left, coalition on
 * the right. Seats whose state changed since the last update pulse for a few seconds.
 */
class HemicycleView(ctx: Context, private val bold: Typeface, private val regular: Typeface) : View(ctx) {

    private class Seat(val x: Float, val y: Float, val angle: Float)

    private val d = resources.displayMetrics.density
    private var seats: List<Seat> = emptyList()
    private var dotR = 0f
    private var cx = 0f
    private var baseY = 0f
    private var outerR = 0f

    private var order: List<Mk> = emptyList()          // MK sitting in seat i
    private var colorOf: Map<Int, Int> = emptyMap()     // faction id -> colour
    private var nameOf: Map<Int, String> = emptyMap()   // faction id -> short name
    private var leftLabel = ""
    private var rightLabel = ""
    private var present = 0
    private var total = 0
    private var selectedId = -1

    private val lastState = HashMap<Int, Boolean>()
    private val changed = HashSet<Int>()
    private var pulse = 0f
    private var animator: ValueAnimator? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF0A3542.toInt() }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF5B6B75.toInt() }
    private val side = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5B6B75.toInt() }

    fun set(snap: Snapshot) {
        val f = snap.factions
        colorOf = f.associate { it.id to it.color }
        nameOf = f.associate { it.id to it.shortName }
        // left to right: opposition (largest first), then coalition (largest at the far right)
        val ordered = if (snap.coalitionKnown) {
            f.filter { !it.coalition }.sortedByDescending { it.total } + f.filter { it.coalition }.sortedBy { it.total }
        } else f
        order = ordered.flatMap { fa -> fa.members.sortedWith(compareByDescending<Mk> { it.present }.thenBy { it.last }) }
        present = snap.present
        total = snap.total
        if (snap.coalitionKnown) {
            val coal = snap.mks.filter { m -> f.any { it.id == m.factionId && it.coalition } }
            val opp = snap.mks.filter { m -> f.any { it.id == m.factionId && !it.coalition } }
            leftLabel = "אופוזיציה ${opp.count { it.present }}/${opp.size}"
            rightLabel = "קואליציה ${coal.count { it.present }}/${coal.size}"
        } else { leftLabel = ""; rightLabel = "" }

        // seats whose presence changed since the previous update
        changed.clear()
        if (lastState.isNotEmpty()) snap.mks.forEach { m -> lastState[m.id]?.let { if (it != m.present) changed += m.id } }
        lastState.clear(); snap.mks.forEach { lastState[it.id] = it.present }
        if (changed.isNotEmpty()) startPulse()
        layoutSeats()
        invalidate()
    }

    fun clearSelection() { selectedId = -1; invalidate() }

    fun selectedMk(): Mk? = order.firstOrNull { it.id == selectedId }
    var onSeat: ((Mk?) -> Unit)? = null

    private fun startPulse() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400
            repeatCount = 4
            addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { changed.clear(); pulse = 0f; invalidate() }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() { animator?.cancel(); super.onDetachedFromWindow() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (w * 0.52f + 34 * d).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutSeats() }

    /** Rows of seats on concentric arcs; seats per row proportional to the row's length. */
    private fun layoutSeats() {
        val n = order.size.takeIf { it > 0 } ?: 120
        if (width == 0) return
        val rows = when { n > 150 -> 8; n > 90 -> 6; n > 40 -> 4; else -> 3 }
        cx = width / 2f
        outerR = min(width / 2f - 6 * d, (height - 34 * d) - 6 * d)
        baseY = 6 * d + outerR
        val innerR = outerR * 0.42f
        val radii = (0 until rows).map { innerR + (outerR - innerR) * it / (rows - 1f) }
        val sum = radii.sum()
        val counts = radii.map { (n * it / sum).roundToInt() }.toMutableList()
        var diff = n - counts.sum()
        var i = rows - 1
        while (diff != 0) { counts[i] += if (diff > 0) 1 else -1; diff += if (diff > 0) -1 else 1; i = (i - 1 + rows) % rows }
        val list = ArrayList<Seat>(n)
        radii.forEachIndexed { r, radius ->
            val k = counts[r]
            for (j in 0 until k) {
                val a = if (k == 1) PI / 2 else PI - j * PI / (k - 1)
                list += Seat((cx + radius * cos(a)).toFloat(), (baseY - radius * sin(a)).toFloat(), a.toFloat())
            }
        }
        // left to right by angle; nearer rows first on ties so wedges stay neat
        seats = list.sortedWith(compareByDescending<Seat> { it.angle }.thenBy { hypot(it.x - cx, it.y - baseY) })
        val rowGap = (outerR - innerR) / (rows - 1f)
        val arcGap = (PI * outerR / (counts.last() - 1)).toFloat()
        dotR = min(rowGap, arcGap) * 0.42f
    }

    override fun onDraw(c: Canvas) {
        if (seats.isEmpty() || order.isEmpty()) return
        ring.strokeWidth = dotR * 0.32f
        for (i in seats.indices) {
            val s = seats[i]
            val m = order.getOrNull(i) ?: continue
            val col = colorOf[m.factionId] ?: Color.GRAY
            if (m.id in changed) {
                fill.color = col
                fill.alpha = ((1f - pulse) * 120).toInt()
                c.drawCircle(s.x, s.y, dotR * (1.2f + pulse * 1.3f), fill)
                fill.alpha = 255
            }
            if (m.present) {
                fill.color = col
                c.drawCircle(s.x, s.y, dotR, fill)
            } else {
                fill.color = Color.WHITE
                c.drawCircle(s.x, s.y, dotR, fill)
                ring.color = col; ring.alpha = 150
                c.drawCircle(s.x, s.y, dotR - ring.strokeWidth / 2, ring)
                ring.alpha = 255
            }
            if (m.id == selectedId) {
                ring.color = 0xFF0A3542.toInt()
                c.drawCircle(s.x, s.y, dotR * 1.55f, ring)
            }
        }
        // centre text
        val sel = selectedMk()
        if (sel != null) {
            big.typeface = bold; big.textSize = outerR * 0.11f
            small.typeface = regular; small.textSize = outerR * 0.085f
            fit(big, sel.fullName, outerR * 0.78f)
            c.drawText(sel.fullName, cx, baseY - outerR * 0.17f, big)
            val line = (nameOf[sel.factionId] ?: "") + " · " + if (sel.present) "במשכן" else "לא במשכן"
            fit(small, line, outerR * 0.8f)
            c.drawText(line, cx, baseY - outerR * 0.02f, small)
        } else {
            big.typeface = bold; big.textSize = outerR * 0.24f
            small.typeface = regular; small.textSize = outerR * 0.085f
            c.drawText("$present", cx, baseY - outerR * 0.1f, big)
            c.drawText("נוכחים מתוך $total", cx, baseY + small.textSize * 0.4f, small)
        }
        // coalition / opposition under each wing
        if (leftLabel.isNotEmpty()) {
            side.typeface = bold; side.textSize = 13 * d * resources.configuration.fontScale.coerceAtMost(1.2f)
            val y = baseY + 24 * d
            side.textAlign = Paint.Align.LEFT
            c.drawText(leftLabel, cx - outerR, y, side)
            side.textAlign = Paint.Align.RIGHT
            c.drawText(rightLabel, cx + outerR, y, side)
        }
    }

    private fun fit(p: Paint, s: String, maxW: Float) {
        while (p.measureText(s) > maxW && p.textSize > 9 * d) p.textSize -= d
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action != MotionEvent.ACTION_UP) return super.onTouchEvent(e)
        var best = -1
        var bestD = dotR * 2.2f
        for (i in seats.indices) {
            val dd = hypot(e.x - seats[i].x, e.y - seats[i].y)
            if (dd < bestD) { bestD = dd; best = i }
        }
        val mk = order.getOrNull(best)
        selectedId = if (mk == null || mk.id == selectedId) -1 else mk.id
        invalidate()
        onSeat?.invoke(selectedMk())
        performClick()
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
