package cz.skigroup.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private const val AGENT = "Skigroup (+https://github.com/Fojtik-Ondrej/skigroup)"

/** Neoficiální stavy z LiftRadar (CC BY 4.0). Zavřené názvy a čísla jsou bez diakritiky. */
class Status(val closedLifts: Set<String>, val closedSlopes: Set<String>, val resorts: List<String>, val sources: List<String>)

/** Server prosí nečíst soubor častěji než jednou za hodinu; bez signálu se použije poslední kopie. */
private fun cached(c: Context, url: String): String? {
    val f = File(c.filesDir, "lr-" + url.substringAfter("json/").replace("/", "-"))
    if (f.exists() && System.currentTimeMillis() - f.lastModified() < 3600_000) return f.readText()
    return runCatching {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 7_000
        con.readTimeout = 15_000
        con.setRequestProperty("User-Agent", AGENT)
        check(con.responseCode == 200)
        con.inputStream.bufferedReader().readText().also { f.writeText(it) }
    }.getOrElse { if (f.exists()) f.readText() else null }
}

private fun objects(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }

/** Volat mimo hlavní vlákno; null, když pro okolí nejsou žádné údaje. */
fun loadStatus(c: Context, at: Pos): Status? = runCatching {
    val text = cached(c, "https://liftradar.eu/json/index.json")!!
    val list = if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text).let { o ->
        o.optJSONArray("resorts") ?: JSONArray().also { a -> o.keys().forEach { k -> o.optJSONObject(k)?.let(a::put) } }
    }
    val near = objects(list).mapNotNull { r ->
        val l = r.optJSONObject("location") ?: r
        val lat = l.optDouble("lat")
        val lon = l.optDouble("lon")
        if (lat.isNaN() || lon.isNaN()) null else r to Pos(lat, lon).to(at)
    }.filter { it.second < 7000 }.sortedBy { it.second }.take(4).map { it.first }

    val lifts = HashSet<String>()
    val slopes = HashSet<String>()
    val names = ArrayList<String>()
    val sources = LinkedHashSet<String>()
    for (r in near) {
        val base = "https://liftradar.eu/json/${r.getString("country").lowercase()}/${r.getString("id")}"
        val details = JSONObject(cached(c, "$base.details.json") ?: continue)
        fun closed(key: String, into: MutableSet<String>) {
            val all = objects(details.optJSONArray(key))
            val shut = all.filter { it.optString("status") == "closed" || it.optString("status") == "preparation" }
            // Mimo sezonu bývá "zavřeno" všechno; to by navigaci zbytečně zablokovalo.
            if (shut.size == all.size) return
            shut.forEach { i ->
                listOf("name", "ref").forEach { k -> if (!i.isNull(k)) i.optString(k).takeIf { it.isNotBlank() }?.let { into += plain(it) } }
            }
        }
        closed("lifts", lifts)
        closed("slopes", slopes)
        names += r.optString("name", r.getString("id"))
        cached(c, "$base.json")?.let { report ->
            val s = JSONObject(report).optJSONObject("source_details")
            s?.keys()?.forEach { k -> s.optJSONObject(k)?.optString("url")?.takeIf { it.startsWith("http") }?.let(sources::add) }
        }
    }
    if (names.isEmpty()) null else Status(lifts, slopes, names, sources.toList())
}.getOrNull()

fun isClosed(w: Way, s: Status): Boolean {
    val keys = listOf(w.name, w.ref).filter { it.isNotBlank() }.map(::plain)
    return keys.any { it in if (w.lift) s.closedLifts else s.closedSlopes }
}
