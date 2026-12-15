package il.knesset.presence

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    // ---- palette ----
    private val NAVY = 0xFF0A3542.toInt()
    private val GOLD = 0xFFC8963E.toInt()
    private val INK = 0xFF15232B.toInt()
    private val SUB = 0xFF5B6B75.toInt()
    private val LINE = 0xFFE3E7EC.toInt()
    private val CARD = Color.WHITE
    private val GREEN = 0xFF2E8B57.toInt()
    private val ABSENT = 0xFFD5DAE0.toInt()
    private val ABSENT_TEXT = 0xFF8A97A0.toInt()

    private lateinit var regular: Typeface
    private lateinit var medium: Typeface
    private lateinit var bold: Typeface

    private val main = Handler(Looper.getMainLooper())
    private var data: Snapshot? = null
    private var loading = false
    private var lastError: String? = null

    // UI state
    private var byFaction = true
    private var filter = 0 // 0 all, 1 present, 2 absent
    private var query = ""
    private var pieFaction: Int? = null
    private val expanded = HashSet<Int>()

    // views
    private lateinit var status: TextView
    private lateinit var refreshBtn: TextView
    private lateinit var spinner: ProgressBar
    private lateinit var pie: PieView
    private lateinit var seatsView: HemicycleView
    private lateinit var viewSeg: LinearLayout
    private lateinit var hint: TextView
    private lateinit var coalRow: LinearLayout
    private var showSeats = true
    private lateinit var legend: LinearLayout
    private lateinit var statsRow: LinearLayout
    private lateinit var tabSeg: LinearLayout
    private lateinit var filterSeg: LinearLayout
    private lateinit var search: EditText
    private lateinit var listBox: LinearLayout
    private lateinit var countLabel: TextView
    private lateinit var versionText: TextView
    private lateinit var updateBtn: TextView
    private lateinit var updateBar: ProgressBar
    private lateinit var scroll: ScrollView

    private val autoRefresh = object : Runnable {
        override fun run() {
            refresh(silent = true)
            main.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        regular = resources.getFont(R.font.heebo_regular)
        medium = resources.getFont(R.font.heebo_medium)
        bold = resources.getFont(R.font.heebo_bold)
        setContentView(buildUi())
        data = KnessetApi.load(this)
        render()
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(autoRefresh)
        main.post(autoRefresh)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(autoRefresh)
    }

    // ======================================================================
    // Data
    // ======================================================================

    private fun refresh(silent: Boolean = false) {
        if (loading) return
        loading = true
        spinner.visibility = View.VISIBLE
        refreshBtn.visibility = View.INVISIBLE
        Thread {
            try {
                val raw = KnessetApi.fetchRaw()
                val now = System.currentTimeMillis()
                var coal = KnessetApi.loadCoalition(this)
                if (coal == null || KnessetApi.coalitionStale(this)) {
                    try { val c = KnessetApi.fetchCoalition(); KnessetApi.saveCoalition(this, c); coal = c } catch (_: Exception) {}
                }
                val snap = KnessetApi.parse(raw, now).withCoalition(coal)
                KnessetApi.save(this, raw, now)
                main.post {
                    ImageLoader.retryFailed()
                    data = snap; lastError = null; loading = false
                    render()
                    if (!silent) toast("הנתונים עודכנו")
                }
            } catch (e: Exception) {
                main.post {
                    loading = false
                    lastError = e.message ?: e.toString()
                    android.util.Log.w("KnessetPresence", "refresh failed", e)
                    render()
                    if (!silent) toast("לא ניתן להתחבר לאתר הכנסת")
                }
            }
        }.start()
    }

    // ======================================================================
    // Layout
    // ======================================================================

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(0xFFF3F5F8.toInt())
        }

        // ---- header ----
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(NAVY)
            setPadding(dp(18), dp(14), dp(12), dp(14))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text("נוכחות חברי הכנסת", 20f, Color.WHITE, bold))
        status = text("", 13f, 0xFFB9CAD1.toInt(), regular)
        titles.addView(status)
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val refreshHolder = FrameLayout(this)
        refreshBtn = text("⟳  רענון", 14f, NAVY, medium).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            background = pill(GOLD, dp(18))
            setOnClickListener { refresh() }
            contentDescription = "רענון נתונים"
        }
        refreshHolder.addView(refreshBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))
        spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(GOLD)
            visibility = View.GONE
        }
        refreshHolder.addView(spinner, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        header.addView(refreshHolder)
        root.addView(header)

        // ---- scrolling body ----
        scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // summary card: seat map / pie + stats + legend
        val summary = card()
        viewSeg = segmented(listOf("מפת מושבים", "עוגה")) { i ->
            showSeats = i == 0
            getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("seats", showSeats).apply()
            applyView()
        }
        summary.addView(viewSeg, lp(top = 0))
        seatsView = HemicycleView(this, bold, regular)
        seatsView.onSeat = { mk ->
            if (mk != null) { pieFaction = mk.factionId; byFaction = true; expanded.add(mk.factionId) } else pieFaction = null
            renderList(); renderSegments()
        }
        summary.addView(seatsView, lp(top = 12))
        pie = PieView(this, bold, regular)
        pie.onSelect = { i ->
            val d = data
            pieFaction = if (d != null && i in d.factions.indices) d.factions[i].id else null
            if (pieFaction != null) { byFaction = true; expanded.add(pieFaction!!) }
            renderList(); renderSegments()
        }
        summary.addView(pie, lp(top = 12))
        hint = text("", 12f, SUB, regular).apply { gravity = Gravity.CENTER }
        summary.addView(hint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        statsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        summary.addView(statsRow, lp(top = 12))
        coalRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        summary.addView(coalRow, lp(top = 8))
        legend = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        summary.addView(legend, lp(top = 10))
        body.addView(summary)
        showSeats = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("seats", true)
        applyView()

        // tabs: by faction / by name
        tabSeg = segmented(listOf("לפי סיעות", "רשימה שמית")) { i ->
            byFaction = i == 0; renderSegments(); renderList()
        }
        body.addView(tabSeg, lp(top = 16))

        // search
        search = EditText(this).apply {
            hint = "חיפוש לפי שם או סיעה"
            setHintTextColor(ABSENT_TEXT)
            setTextColor(INK)
            typeface = regular
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textDirection = View.TEXT_DIRECTION_RTL
            background = rounded(CARD, dp(14), LINE)
            setPadding(dp(16), 0, dp(16), 0)
            setCompoundDrawablesRelative(null, null, null, null)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim() ?: ""
                    renderList()
                }
            })
            setOnEditorActionListener { v, _, _ ->
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                true
            }
        }
        body.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })

        filterSeg = segmented(listOf("הכל", "נוכחים", "לא נוכחים")) { i ->
            filter = i; renderSegments(); renderList()
        }
        body.addView(filterSeg, lp(top = 10))

        countLabel = text("", 13f, SUB, medium)
        body.addView(countLabel, lp(top = 12).apply { marginStart = dp(4) })

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, lp(top = 4))

        // app update card (GitHub)
        val upd = card()
        upd.addView(text("עדכון גרסה", 16f, INK, medium))
        versionText = text("גרסה מותקנת: " + Updater.currentVersionName(this), 13f, SUB, regular)
        upd.addView(versionText, lp(top = 2))
        updateBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(GOLD)
            visibility = View.GONE
        }
        upd.addView(updateBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(8) })
        updateBtn = button("בדיקת עדכונים ב-GitHub", outline = true) { checkUpdate() }
        upd.addView(updateBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(10) })
        body.addView(upd, lp(top = 18))

        body.addView(text("הנתונים נמשכים מאתר הכנסת ומתעדכנים אוטומטית כל חצי דקה. הקואליציה מזוהה לפי הסיעות שיש להן חברים בממשלה.", 12f, ABSENT_TEXT, regular).apply {
            gravity = Gravity.CENTER
        }, lp(top = 14))

        return root
    }

    // ======================================================================
    // Rendering
    // ======================================================================

    private fun render() {
        val d = data
        val time = d?.let { SimpleDateFormat("HH:mm", Locale("he")).format(Date(it.fetchedAt)) }
        status.text = when {
            d == null && loading -> "טוען נתונים…"
            d == null && lastError != null -> "אין חיבור לאתר הכנסת"
            d == null -> "טוען נתונים…"
            lastError != null -> "עודכן ב-$time · החיבור האחרון נכשל"
            else -> "עודכן ב-$time · מתעדכן כל חצי דקה"
        }
        if (!loading) { spinner.visibility = View.GONE; refreshBtn.visibility = View.VISIBLE }

        if (d == null) {
            pie.set(emptyList(), "—", "אין נתונים")
            statsRow.removeAllViews(); legend.removeAllViews(); coalRow.removeAllViews()
            renderSegments(); renderList()
            return
        }

        val slices = d.factions.map {
            PieView.Slice(it.present, it.color, it.shortName, "${it.present}/${it.total}")
        } + PieView.Slice(d.total - d.present, ABSENT, "לא נוכחים", "${d.total - d.present}")
        pie.set(slices, "${d.present}", "נוכחים מתוך ${d.total}")
        seatsView.set(d)

        coalRow.removeAllViews()
        if (d.coalitionKnown) {
            val coal = d.factions.filter { it.coalition }
            val opp = d.factions.filter { !it.coalition }
            coalRow.addView(blocTile("קואליציה", coal.sumOf { it.present }, coal.sumOf { it.total }),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            coalRow.addView(blocTile("אופוזיציה", opp.sumOf { it.present }, opp.sumOf { it.total }),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        }

        statsRow.removeAllViews()
        val pct = if (d.total > 0) Math.round(d.present * 100f / d.total) else 0
        statsRow.addView(stat("${d.present}", "נוכחים", GREEN), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statsRow.addView(stat("${d.total - d.present}", "לא נוכחים", ABSENT_TEXT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        statsRow.addView(stat("$pct%", "נוכחות", NAVY), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })

        // legend in two columns
        legend.removeAllViews()
        d.factions.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { f -> row.addView(legendItem(f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            legend.addView(row)
        }
        renderSegments()
        renderList()
    }

    private fun legendItem(f: Faction): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(5), dp(4), dp(5))
            background = ripple()
            setOnClickListener {
                byFaction = true; pieFaction = f.id; expanded.add(f.id)
                renderSegments(); renderList()
                scroll.post { scroll.smoothScrollTo(0, tabSeg.top) }
            }
        }
        row.addView(View(this).apply { background = pill(f.color, dp(5)) }, LinearLayout.LayoutParams(dp(10), dp(10)))
        row.addView(text(f.shortName, 13f, INK, regular).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        row.addView(text("${f.present}/${f.total}", 13f, SUB, medium), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(8) })
        return row
    }

    private fun matchesQuery(m: Mk): Boolean {
        if (query.isEmpty()) return true
        val q = norm(query)
        return norm(m.fullName).contains(q) || norm("${m.last} ${m.first}").contains(q) ||
            norm(m.factionName).contains(q) || norm(KnessetApi.shortName(m.factionName)).contains(q)
    }

    private fun matchesFilter(m: Mk) = when (filter) { 1 -> m.present; 2 -> !m.present; else -> true }

    private fun norm(s: String) = s.replace("\"", "").replace("'", "").replace("״", "").replace("׳", "")
        .replace("-", " ").lowercase(Locale.ROOT).trim()

    private fun renderList() {
        listBox.removeAllViews()
        val d = data
        if (d == null) {
            countLabel.text = ""
            listBox.addView(emptyCard(if (lastError != null) "לא הצלחתי להתחבר לאתר הכנסת. בדוק את החיבור ולחץ על רענון." else "טוען נתונים מאתר הכנסת…"))
            return
        }
        if (byFaction) {
            var factions = d.factions
            pieFaction?.let { id -> factions = factions.filter { it.id == id } }
            var shownMembers = 0
            var lastBloc: Boolean? = null
            factions.forEach { f ->
                val members = f.members.filter { matchesQuery(it) && matchesFilter(it) }
                val factionHit = query.isNotEmpty() && norm(f.name).contains(norm(query))
                if (query.isNotEmpty() && members.isEmpty() && !factionHit) return@forEach
                if (filter != 0 && members.isEmpty()) return@forEach
                shownMembers += members.size
                if (d.coalitionKnown && pieFaction == null && lastBloc != f.coalition) {
                    lastBloc = f.coalition
                    val bloc = d.factions.filter { it.coalition == f.coalition }
                    listBox.addView(text((if (f.coalition) "קואליציה" else "אופוזיציה") +
                        " · ${bloc.sumOf { it.present }} מתוך ${bloc.sumOf { it.total }} במשכן", 15f, NAVY, bold),
                        lp(top = if (listBox.childCount == 0) 6 else 18).apply { marginStart = dp(4) })
                }
                listBox.addView(factionCard(f, members, forceOpen = query.isNotEmpty() || pieFaction != null))
            }
            countLabel.text = buildString {
                if (pieFaction != null) append("סיעה אחת נבחרה · ")
                append("$shownMembers חברי כנסת")
            }
            if (pieFaction != null) {
                listBox.addView(button("הצג את כל הסיעות", outline = true) {
                    pieFaction = null; pie.clearSelection(); seatsView.clearSelection(); renderList()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(10) })
            }
            if (listBox.childCount == 0) listBox.addView(emptyCard("לא נמצאו תוצאות"))
        } else {
            val list = d.mks.filter { matchesQuery(it) && matchesFilter(it) }
            countLabel.text = "${list.size} חברי כנסת"
            if (list.isEmpty()) { listBox.addView(emptyCard("לא נמצאו תוצאות")); return }
            val colors = d.factions.associate { it.id to it.color }
            val box = card().apply { setPadding(0, dp(4), 0, dp(4)) }
            list.forEachIndexed { i, m ->
                if (i > 0) box.addView(divider())
                box.addView(mkRow(m, showFaction = true, factionColor = colors[m.factionId] ?: SUB))
            }
            listBox.addView(box, lp(top = 6))
        }
    }

    private fun factionCard(f: Faction, members: List<Mk>, forceOpen: Boolean): View {
        val c = card().apply { setPadding(0, 0, 0, 0) }
        val open = forceOpen || expanded.contains(f.id)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = ripple()
            setOnClickListener {
                if (!expanded.add(f.id)) expanded.remove(f.id)
                renderList()
            }
        }
        head.addView(View(this).apply { background = pill(f.color, dp(3)) }, LinearLayout.LayoutParams(dp(5), dp(38)))
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(text(f.shortName, 16f, INK, medium).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (f.shortName != f.name) mid.addView(text(f.name, 11.5f, ABSENT_TEXT, regular).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = f.total; progress = f.present
            progressTintList = ColorStateList.valueOf(f.color)
            progressBackgroundTintList = ColorStateList.valueOf(LINE)
        }
        mid.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(6) })
        head.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        val nums = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        nums.addView(text("${f.present}/${f.total}", 18f, NAVY, bold).apply { gravity = Gravity.CENTER })
        nums.addView(text("נוכחים", 11f, SUB, regular).apply { gravity = Gravity.CENTER })
        head.addView(nums, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        head.addView(text(if (open) "▴" else "▾", 16f, SUB, regular), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        c.addView(head)

        if (open) {
            if (members.isEmpty()) {
                c.addView(divider())
                c.addView(text("אין חברי כנסת שמתאימים לסינון", 13f, SUB, regular).apply { setPadding(dp(16), dp(10), dp(16), dp(12)) })
            } else members.forEach { m ->
                c.addView(divider())
                c.addView(mkRow(m, showFaction = false, factionColor = f.color))
            }
        }
        return c.also { it.layoutParams = lp(top = 8) }
    }

    private fun mkRow(m: Mk, showFaction: Boolean, factionColor: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(14), dp(10))
        }
        row.addView(avatar(m, factionColor), LinearLayout.LayoutParams(dp(46), dp(46)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(m.fullName, 15f, if (m.present) INK else 0xFF6B7880.toInt(), if (m.present) medium else regular))
        if (showFaction) {
            col.addView(text(KnessetApi.shortName(m.factionName), 12f, darken(factionColor), regular).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        val tag = text(if (m.present) "נוכח/ת" else "לא נוכח/ת", 12f, if (m.present) GREEN else ABSENT_TEXT, medium).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pill(if (m.present) 0xFFE5F3EC.toInt() else 0xFFF0F2F4.toInt(), dp(12))
        }
        row.addView(tag)
        return row
    }

    /** Round portrait with the MK's initials underneath until it loads, and a presence dot. */
    private fun avatar(m: Mk, factionColor: Int): View {
        val box = FrameLayout(this)
        val initials = (m.first.take(1) + m.last.take(1)).ifBlank { "?" }
        box.addView(text(initials, 15f, Color.WHITE, medium).apply {
            gravity = Gravity.CENTER
            background = pill(factionColor, dp(21))
        }, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = pill(LINE, dp(21))
            clipToOutline = true
            visibility = View.INVISIBLE
            if (!m.present) {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                imageAlpha = 150
            }
        }
        box.addView(img, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        ImageLoader.load(this, m.imageUrl, img) { img.visibility = View.VISIBLE }
        box.addView(View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (m.present) GREEN else ABSENT)
                setStroke(dp(2), Color.WHITE)
            }
        }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.BOTTOM or Gravity.START))
        return box
    }

    private fun applyView() {
        seatsView.visibility = if (showSeats) View.VISIBLE else View.GONE
        pie.visibility = if (showSeats) View.GONE else View.VISIBLE
        hint.text = if (showSeats) "כל עיגול הוא חבר כנסת: מלא – במשכן, ריק – לא. לחיצה על עיגול מציגה את השם"
                    else "לחיצה על פרוסה מציגה את הסיעה"
        paintSegments(viewSeg, if (showSeats) 0 else 1)
    }

    private fun blocTile(label: String, present: Int, total: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(0xFFF5F7F9.toInt(), dp(14))
        setPadding(dp(12), dp(10), dp(12), dp(10))
        val top = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text(label, 13f, SUB, medium), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text("$present/$total", 17f, NAVY, bold))
        addView(top)
        addView(ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = total.coerceAtLeast(1); progress = present
            progressTintList = ColorStateList.valueOf(NAVY)
            progressBackgroundTintList = ColorStateList.valueOf(LINE)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(6) })
    }

    private fun renderSegments() {
        paintSegments(tabSeg, if (byFaction) 0 else 1)
        paintSegments(filterSeg, filter)
    }

    // ======================================================================
    // GitHub update
    // ======================================================================

    private var pending: Updater.Release? = null

    private fun checkUpdate() {
        val r = pending
        if (r != null) { install(r); return }
        updateBtn.isEnabled = false
        updateBtn.text = "בודק…"
        Updater.check { rel, err ->
            updateBtn.isEnabled = true
            when {
                err != null -> { updateBtn.text = "בדיקת עדכונים ב-GitHub"; toast("הבדיקה נכשלה: $err") }
                rel != null && rel.versionCode > Updater.currentVersionCode(this) -> {
                    pending = rel
                    updateBtn.text = "עדכון עכשיו ל-${rel.name}"
                    styleButton(updateBtn, outline = false)
                }
                else -> { updateBtn.text = "בדיקת עדכונים ב-GitHub"; toast("מותקנת הגרסה העדכנית ביותר") }
            }
        }
    }

    private fun install(r: Updater.Release) {
        if (!Updater.canInstall(this)) {
            toast("יש לאשר התקנה מהאפליקציה הזו, ואז ללחוץ שוב")
            Updater.openInstallPermissionSettings(this)
            return
        }
        updateBtn.isEnabled = false
        updateBar.visibility = View.VISIBLE
        updateBar.progress = 0
        updateBtn.text = "מוריד…"
        Updater.downloadAndInstall(this, r) { pct, err ->
            if (pct < 0) {
                updateBar.visibility = View.GONE
                updateBtn.isEnabled = true
                updateBtn.text = "עדכון עכשיו ל-${r.name}"
                toast("ההורדה נכשלה: $err")
            } else {
                updateBar.progress = pct
                if (pct >= 100) { updateBtn.text = "מתקין…"; updateBtn.isEnabled = true }
            }
        }
    }

    // ======================================================================
    // Small view helpers
    // ======================================================================

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lp(top: Int = 0) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun text(s: String, sp: Float, color: Int, tf: Typeface) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = tf
        textDirection = View.TEXT_DIRECTION_RTL
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun pill(color: Int, radius: Int) = rounded(color, radius)

    private fun ripple() = RippleDrawable(ColorStateList.valueOf(0x220A3542), null, rounded(Color.WHITE, dp(12)))

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, dp(18))
        elevation = dp(1).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
        clipToOutline = true
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(0xFFEEF1F4.toInt())
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) }
    }

    private fun emptyCard(msg: String) = card().apply {
        addView(text(msg, 14f, SUB, regular).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(14)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layoutParams = lp(top = 8)
    }

    private fun stat(value: String, label: String, color: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = rounded(0xFFF5F7F9.toInt(), dp(14))
        setPadding(dp(6), dp(10), dp(6), dp(10))
        addView(text(value, 22f, color, bold).apply { gravity = Gravity.CENTER })
        addView(text(label, 12f, SUB, regular).apply { gravity = Gravity.CENTER })
    }

    private fun button(label: String, outline: Boolean, onClick: () -> Unit) = text(label, 14f, NAVY, medium).apply {
        gravity = Gravity.CENTER
        setOnClickListener { onClick() }
        styleButton(this, outline)
    }

    private fun styleButton(b: TextView, outline: Boolean) {
        if (outline) {
            b.background = RippleDrawable(ColorStateList.valueOf(0x220A3542), rounded(CARD, dp(22), NAVY), null)
            b.setTextColor(NAVY)
        } else {
            b.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(NAVY, dp(22)), null)
            b.setTextColor(Color.WHITE)
        }
    }

    private fun segmented(labels: List<String>, onPick: (Int) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = rounded(0xFFE6EAEE.toInt(), dp(22))
        setPadding(dp(4), dp(4), dp(4), dp(4))
        labels.forEachIndexed { i, l ->
            addView(text(l, 14f, INK, medium).apply {
                gravity = Gravity.CENTER
                setOnClickListener { onPick(i) }
            }, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
    }

    private fun paintSegments(seg: LinearLayout, selected: Int) {
        for (i in 0 until seg.childCount) {
            val t = seg.getChildAt(i) as TextView
            if (i == selected) {
                t.background = rounded(NAVY, dp(19)); t.setTextColor(Color.WHITE)
            } else {
                t.background = null; t.setTextColor(INK)
            }
        }
    }

    /** A darker shade of a faction colour, readable as text on white. */
    private fun darken(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] = hsv[2] * 0.72f
        return Color.HSVToColor(hsv)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
