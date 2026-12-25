package cz.skigroup.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionStatus
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.*

/** Oblast je vždy pole: jih, západ, sever, východ. */
object Offline {
    /** Stav stahování přežije přepnutí záložky. */
    val status = mutableStateOf("")
    val version = mutableStateOf(0)
    val selecting = mutableStateOf(false)
    /** Oblast, u které se nepovedly všechny sjezdovky. */
    val retry = mutableStateOf<Pair<DoubleArray, String>?>(null)
    private const val MAX_TILES = 3000

    fun around(south: Double, west: Double, north: Double, east: Double, km: Double): DoubleArray {
        val dLat = km / 111.0
        val dLon = km / (111.0 * cos(Math.toRadians((south + north) / 2)))
        return doubleArrayOf(south - dLat, west - dLon, north + dLat, east + dLon)
    }

    fun tiles(a: DoubleArray): Int = (9..14).sumOf { z ->
        val n = 1 shl z
        fun x(lon: Double) = ((lon + 180) / 360 * n).toInt()
        fun y(lat: Double) = Math.toRadians(lat).let { ((1 - ln(tan(it) + 1 / cos(it)) / PI) / 2 * n).toInt() }
        (x(a[3]) - x(a[1]) + 1) * (y(a[0]) - y(a[2]) + 1)
    }

    fun tooBig(a: DoubleArray) = tiles(a) > MAX_TILES
    fun sizeText(a: DoubleArray): String {
        val w = (a[3] - a[1]) * 111 * cos(Math.toRadians(a[0]))
        val h = (a[2] - a[0]) * 111
        return "Oblast přibližně ${w.roundToInt()} × ${h.roundToInt()} km"
    }

    fun start(c: Context, area: DoubleArray, label: String) {
        if (tooBig(area)) status.value = "Oblast je příliš velká, vyber menší."
        else downloadOffline(c.applicationContext, area, label) { status.value = it; version.value++ }
    }

    fun list(c: Context, done: (List<Pair<String, OfflineRegion>>) -> Unit) {
        MapLibre.getInstance(c)
        OfflineManager.getInstance(c).listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) =
                done(offlineRegions.orEmpty().map { String(it.metadata) to it })
            override fun onError(error: String) { status.value = error }
        })
    }

    fun size(region: OfflineRegion, done: (String) -> Unit) =
        region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) {
                status?.let { done("${it.completedResourceSize / 1_000_000} MB" + if (it.isComplete) "" else " (nedokončeno)") }
            }
            override fun onError(error: String?) {}
        })

    fun delete(region: OfflineRegion, done: () -> Unit) =
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = done()
            override fun onError(error: String) { status.value = error }
        })
}

data class Resort(val name: String, val area: DoubleArray)

val COUNTRIES = listOf("CZ" to "Česko", "PL" to "Polsko", "SK" to "Slovensko", "AT" to "Rakousko", "IT" to "Itálie",
    "DE" to "Německo", "CH" to "Švýcarsko", "FR" to "Francie", "SI" to "Slovinsko")

fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace("ł", "l")

private val GENERIC = setOf("ski", "areal", "skiareal", "skicentrum", "centrum", "center", "resort", "arena", "park",
    "osrodek", "narciarski", "stacja", "skigebiet", "stredisko")

private fun words(s: String) = plain(s).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** Stačí shoda části slova; obecná slova jako "ski areál" se neberou, pokud je zadané i něco dalšího. */
fun searchResorts(all: List<Resort>, query: String): List<Resort> {
    val typed = words(query)
    val wanted = typed.filter { it !in GENERIC }.ifEmpty { typed }
    if (wanted.isEmpty()) return all
    return all.map { r -> r to wanted.count { plain(r.name).contains(it) } }
        .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
}

/** Seznam lyžařských areálů z OpenStreetMap; po prvním načtení zůstane uložený v telefonu. */
fun loadResorts(c: Context, iso: String, done: (List<Resort>?) -> Unit) {
    val main = Handler(Looper.getMainLooper())
    val cache = File(c.filesDir, "resorts2-$iso.json")
    Thread {
        val result = runCatching {
            val text = if (cache.exists()) cache.readText() else {
                val q = "[out:json][timeout:120];area[\"ISO3166-1\"=\"$iso\"][\"admin_level\"=\"2\"]->.a;" +
                    "(nwr[\"landuse\"=\"winter_sports\"][\"name\"](area.a);relation[\"site\"=\"piste\"][\"name\"](area.a););out tags bb;"
                val con = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.doOutput = true
                con.connectTimeout = 20_000
                con.readTimeout = 150_000
                con.setRequestProperty("User-Agent", "Skigroup/0.1")
                con.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                con.inputStream.bufferedReader().readText()
            }
            val el = JSONObject(text).getJSONArray("elements")
            val list = (0 until el.length()).mapNotNull { i ->
                val e = el.getJSONObject(i)
                val b = e.optJSONObject("bounds") ?: return@mapNotNull null
                Resort(e.getJSONObject("tags").getString("name"), doubleArrayOf(
                    b.getDouble("minlat"), b.getDouble("minlon"), b.getDouble("maxlat"), b.getDouble("maxlon")))
            }.sortedBy { plain(it.name) }
            if (list.isNotEmpty()) cache.writeText(text)
            list
        }.getOrNull()
        main.post { done(result) }
    }.start()
}
