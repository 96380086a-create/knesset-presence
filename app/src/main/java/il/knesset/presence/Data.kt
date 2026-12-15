package il.knesset.presence

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Mk(
    val id: Int,
    val first: String,
    val last: String,
    val factionId: Int,
    val factionName: String,
    val present: Boolean,
    val imageUrl: String = "",
) {
    val fullName get() = "$first $last"
}

data class Faction(
    val id: Int,
    val name: String,
    val shortName: String,
    val color: Int,
    val members: List<Mk>,
    val coalition: Boolean = false,
) {
    val total get() = members.size
    val present get() = members.count { it.present }
}

data class Snapshot(
    val mks: List<Mk>,
    val factions: List<Faction>,
    val fetchedAt: Long,
    val coalitionKnown: Boolean = false,
) {
    /** Marks the coalition factions; the coalition goes first, the rest keep their order. */
    fun withCoalition(ids: Set<Int>?): Snapshot {
        if (ids.isNullOrEmpty()) return this
        val marked = factions.map { it.copy(coalition = it.id in ids) }
        return copy(factions = marked.filter { it.coalition } + marked.filter { !it.coalition }, coalitionKnown = true)
    }

    val present get() = mks.count { it.present }
    val total get() = mks.size
}

/** Live presence data from the Knesset website (the same feed its "MK lobby" page uses). */
object KnessetApi {
    private val URLS = listOf(
        "https://www.knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData120?lang=he",
        "https://knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData120?lang=he",
        "https://www.knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData?lang=he",
    )

    // Distinct colours for the factions, assigned by size (largest first).
    private val PALETTE = intArrayOf(
        0xFF1F4E79.toInt(), 0xFFC8963E.toInt(), 0xFF2E8B57.toInt(), 0xFFB5473A.toInt(),
        0xFF6A4C93.toInt(), 0xFF2A9D8F.toInt(), 0xFFE76F51.toInt(), 0xFF457B9D.toInt(),
        0xFF8D6E63.toInt(), 0xFF9C6644.toInt(), 0xFF3D5A80.toInt(), 0xFFD4A373.toInt(),
        0xFF5E7D3A.toInt(), 0xFF7E6B71.toInt(), 0xFF264653.toInt(), 0xFFA8577E.toInt(),
    )

    fun fetchRaw(): String {
        var last: Exception? = null
        for (u in URLS) {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KnessetPresenceApp")
                c.setRequestProperty("Accept", "application/json, text/plain, */*")
                c.setRequestProperty("Referer", "https://main.knesset.gov.il/")
                c.setRequestProperty("Origin", "https://main.knesset.gov.il")
                val code = c.responseCode
                if (code !in 200..299) { c.disconnect(); throw Exception("HTTP $code") }
                val text = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                c.disconnect()
                parse(text, 0) // validate before accepting
                return text
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: Exception("no data")
    }

    fun parse(text: String, fetchedAt: Long): Snapshot {
        val t = text.trim()
        val arr: JSONArray = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).getJSONArray("mks")
        val mks = ArrayList<Mk>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            mks += Mk(
                id = o.optInt("MkId"),
                first = o.optString("Firstname").trim(),
                last = o.optString("Lastname").trim(),
                factionId = o.optInt("FactionId"),
                factionName = o.optString("FactionName").trim().ifEmpty { "ללא סיעה" },
                present = o.optBoolean("IsPresent"),
                imageUrl = o.optString("ImagePath").trim(),
            )
        }
        if (mks.isEmpty()) throw Exception("empty list")
        val groups = mks.groupBy { it.factionId }.values
            .sortedWith(compareByDescending<List<Mk>> { it.size }.thenBy { it.first().factionId })
        val factions = groups.mapIndexed { i, list ->
            val name = list.first().factionName
            Faction(
                id = list.first().factionId,
                name = name,
                shortName = shortName(name),
                color = PALETTE[i % PALETTE.size],
                members = list.sortedWith(compareBy({ it.last }, { it.first })),
            )
        }
        return Snapshot(mks.sortedWith(compareBy({ it.last }, { it.first })), factions, fetchedAt)
    }

    fun shortName(n: String): String = when {
        n.contains("הליכוד") -> "הליכוד"
        n.contains("התאחדות הספרדים") -> "ש\"ס"
        n.contains("ישראל ביתנו") -> "ישראל ביתנו"
        n.contains("עוצמה יהודית") -> "עוצמה יהודית"
        n.contains("רע\"מ") -> "רע\"מ"
        else -> {
            var s = n
            for (sep in listOf(" בראשות ", " בהנהגת ", " תנועתו ", " - ")) {
                val i = s.indexOf(sep)
                if (i > 0) s = s.substring(0, i)
            }
            s.trim()
        }
    }

    /**
     * Factions in the coalition. The site's IsCoalition flag is used when it is set; besides it,
     * any faction holding a government post (minister / deputy minister) counts as coalition.
     */
    fun fetchCoalition(): Set<Int> {
        val c = URL("https://www.knesset.gov.il/WebSiteApi/knessetapi/MkLobby/GetMkLobbyData?lang=he").openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KnessetPresenceApp")
        c.setRequestProperty("Referer", "https://main.knesset.gov.il/")
        if (c.responseCode !in 200..299) { c.disconnect(); throw Exception("HTTP ${c.responseCode}") }
        val o = JSONObject(c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        c.disconnect()
        val ids = HashSet<Int>()
        o.optJSONArray("mks")?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optBoolean("IsCoalition")) ids += it.optInt("FactionId") }
        }
        o.optJSONArray("governmentPositions")?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).optInt("FactionId", 0).let { if (it > 0) ids += it }
        }
        return ids
    }

    fun saveCoalition(ctx: Context, ids: Set<Int>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("coal", ids.joinToString(",")).putLong("coal_at", System.currentTimeMillis()).apply()
    }

    fun loadCoalition(ctx: Context): Set<Int>? {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("coal", null) ?: return null
        return s.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet().ifEmpty { null }
    }

    /** The coalition changes rarely; the large feed is read again only every 6 hours. */
    fun coalitionStale(ctx: Context): Boolean =
        System.currentTimeMillis() - ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("coal_at", 0) > 6 * 3600_000L

    // ---- offline cache: the last good answer is shown immediately on start ----
    private const val PREFS = "cache"

    fun save(ctx: Context, raw: String, at: Long) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("raw", raw).putLong("at", at).apply()
    }

    fun load(ctx: Context): Snapshot? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = p.getString("raw", null) ?: return null
        return try { parse(raw, p.getLong("at", 0)).withCoalition(loadCoalition(ctx)) } catch (e: Exception) { null }
    }
}
