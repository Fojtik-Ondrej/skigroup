package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONArray
import org.json.JSONObject

/** Bod trasy; bez polohy je to prázdné místo, které se teprve vybírá. */
data class Stop(val id: Int, val pos: Pos?, val name: String)

/** Jeden úsek mezi dvěma body trasy; legs je null, když cestu nenašel. */
class Segment(val legs: List<Leg>?, val warning: String = "", val why: String = "")

class SavedRoute(val name: String, val stops: List<Pair<Pos, String>>)

object Navigation {
    /** Prázdný seznam znamená, že je navigace zavřená. */
    val stops = mutableStateOf<List<Stop>>(emptyList())
    val picking = mutableStateOf<Int?>(null)
    val segments = mutableStateOf<List<Segment>>(emptyList())
    val message = mutableStateOf("")
    val status = mutableStateOf<Status?>(null)
    val speed = mutableStateOf(20 / 3.6)
    /** Jak je panel vytažený: 0 jen souhrn, 1 polovina, 2 skoro celá obrazovka. */
    val level = mutableStateOf(1)
    /** Sjezdovky a vleky, které uživatel sám označil jako zavřené. */
    private val excluded = mutableSetOf<String>()
    private var run = 0
    private var ids = 0

    val active get() = stops.value.isNotEmpty()

    private fun prefs(c: Context) = c.getSharedPreferences("navigation", Context.MODE_PRIVATE)
    fun options(c: Context) = prefs(c).let {
        RouteOptions(it.getBoolean("blue", true), it.getBoolean("red", true), it.getBoolean("black", false),
            it.getBoolean("unknown", false), it.getBoolean("drag", true))
    }

    fun setting(c: Context) = prefs(c).getInt("speed", 20)
    fun useMine(c: Context) = prefs(c).getBoolean("useMine", false)
    fun setSpeed(c: Context, kmh: Int) = prefs(c).edit().putInt("speed", kmh).apply()
    fun setUseMine(c: Context, on: Boolean) = prefs(c).edit().putBoolean("useMine", on).apply()

    /** Průměrná rychlost sjezdu ze všech uložených dnů v km/h; null, když ještě žádné jízdy nejsou. */
    fun myAverage(c: Context): Int? {
        var meters = 0.0
        var ms = 0L
        Store.ids(c).forEach { val s = Analyzer.stats(Store.load(c, it)); meters += s.skiM; ms += s.skiMs }
        return if (ms < 60_000) null else (meters / (ms / 1000.0) * 3.6).toInt().coerceIn(8, 60)
    }
    fun set(c: Context, key: String, value: Boolean) { prefs(c).edit().putBoolean(key, value).apply(); compute(c) }

    private fun stop(pos: Pos?, name: String) = Stop(++ids, pos, name)

    fun to(c: Context, lat: Double, lon: Double, name: String) {
        excluded.clear()
        val start = stop(null, "Moje poloha")
        stops.value = listOf(start, stop(Pos(lat, lon), name))
        picking.value = null
        level.value = 1
        here(c, start.id)
    }

    /** Prázdná trasa z mé polohy, cíl se vybere klepnutím na mapu. */
    fun plan(c: Context) {
        excluded.clear()
        val start = stop(null, "Moje poloha")
        val goal = stop(null, "Vyber cíl")
        stops.value = listOf(start, goal)
        segments.value = emptyList()
        choose(goal.id)
        here(c, start.id)
    }

    @SuppressLint("MissingPermission")
    private fun locate(c: Context, done: (Pos?) -> Unit) {
        val last = Live.last.value?.takeIf { System.currentTimeMillis() - it.t < 60_000 }
        if (last != null) return done(Pos(last.lat, last.lon))
        if (!hasLocation(c)) return done(null)
        LocationServices.getFusedLocationProviderClient(c).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { l -> done(l?.let { Pos(it.latitude, it.longitude) }) }
            .addOnFailureListener { done(null) }
    }

    fun here(c: Context, id: Int) {
        if (picking.value == id) picking.value = null
        message.value = "Zjišťuji polohu…"
        locate(c) { p ->
            if (stops.value.none { it.id == id }) return@locate
            if (p == null) choose(id) else { replace(id, p, "Moje poloha"); compute(c) }
        }
    }

    /** Další klepnutí do mapy určí tento bod. */
    fun choose(id: Int) {
        picking.value = id
        level.value = 0
    }

    fun picked(c: Context, p: Pos) {
        val id = picking.value ?: return
        picking.value = null
        level.value = 1
        replace(id, p, "Bod na mapě")
        compute(c)
    }

    fun cancelPicking(c: Context) {
        val id = picking.value ?: return
        picking.value = null
        level.value = 1
        if (stops.value.size > 2 && stops.value.any { it.id == id && it.pos == null }) stops.value = stops.value.filter { it.id != id }
        compute(c)
    }

    private fun replace(id: Int, pos: Pos, name: String) {
        stops.value = stops.value.map { if (it.id == id) Stop(id, pos, name) else it }
    }

    private fun insert(index: Int, item: Stop) {
        stops.value = stops.value.toMutableList().apply { add(index, item) }
    }

    /** Zastávka před cílem, např. z dlouhého stisku na mapě. */
    fun addStop(c: Context, p: Pos, name: String) {
        insert((stops.value.size - 1).coerceAtLeast(0), stop(p, name))
        level.value = 1
        compute(c)
    }

    fun addEmpty(index: Int) {
        val s = stop(null, "Vyber bod")
        insert(index, s)
        segments.value = emptyList()
        choose(s.id)
    }

    fun remove(c: Context, id: Int) {
        stops.value = if (stops.value.size > 2) stops.value.filter { it.id != id }
        else stops.value.map { if (it.id == id) Stop(id, null, "Vyber bod") else it }
        if (picking.value == id) picking.value = null
        compute(c)
    }

    fun move(c: Context, id: Int, by: Int) {
        val list = stops.value.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return
        val to = (from + by).coerceIn(0, list.size - 1)
        if (to == from) return
        list.add(to, list.removeAt(from))
        stops.value = list
        compute(c)
    }

    fun reverse(c: Context) { stops.value = stops.value.reversed(); compute(c) }

    fun exclude(c: Context, w: Way) { excluded += key(w); compute(c) }

    fun close() {
        run++
        stops.value = emptyList()
        segments.value = emptyList()
        picking.value = null
        message.value = ""
    }

    fun saved(c: Context): List<SavedRoute> = runCatching {
        val a = JSONArray(prefs(c).getString("routes", "[]"))
        (0 until a.length()).map { i ->
            val r = a.getJSONObject(i)
            val p = r.getJSONArray("stops")
            SavedRoute(r.getString("name"), (0 until p.length()).map { j ->
                p.getJSONObject(j).let { Pos(it.getDouble("lat"), it.getDouble("lon")) to it.getString("name") }
            })
        }
    }.getOrDefault(emptyList())

    private fun store(c: Context, list: List<SavedRoute>) {
        val a = JSONArray()
        list.forEach { r ->
            val p = JSONArray()
            r.stops.forEach { (pos, name) -> p.put(JSONObject().put("lat", pos.lat).put("lon", pos.lon).put("name", name)) }
            a.put(JSONObject().put("name", r.name).put("stops", p))
        }
        prefs(c).edit().putString("routes", a.toString()).apply()
    }

    fun save(c: Context, name: String) {
        val points = stops.value.mapNotNull { s -> s.pos?.let { it to s.name } }
        if (points.size > 1) store(c, saved(c).filter { it.name != name } + SavedRoute(name, points))
    }

    fun forget(c: Context, name: String) = store(c, saved(c).filter { it.name != name })

    fun open(c: Context, route: SavedRoute) {
        excluded.clear()
        stops.value = route.stops.map { (pos, name) -> stop(pos, name) }
        picking.value = null
        level.value = 1
        compute(c)
    }

    private fun key(w: Way) = w.name.ifEmpty { w.ref }.ifEmpty { "#${w.id}" }

    private fun segment(ways: List<Way>, mineOk: List<Way>, from: Pos, to: Pos, chosen: RouteOptions, status: Status?): Segment {
        if (from.to(to) > 25_000) return Segment(null, why = "Body jsou moc daleko, navigace funguje v rámci jednoho střediska.")
        findRoute(ways, from, to, chosen)?.let { return Segment(it) }
        if (status != null) findRoute(mineOk, from, to, chosen)?.let { route ->
            val shut = route.mapNotNull { it.way }.filter { isClosed(it, status) }.map { it.ref.ifEmpty { it.name } }.distinct()
            return Segment(route, warning = "⚠ Jiná cesta není. Tato vede přes úseky hlášené jako zavřené: ${shut.joinToString()}. Ověř na místě.")
        }
        val all = chosen.copy(blue = true, red = true, black = true, unknown = true, drag = true)
        val any = findRoute(mineOk, from, to, all)
            ?: return Segment(null, why = "Trasu se nepodařilo najít. V mapových datech nejspíš chybí spojení, zkus jiný bod.")
        val need = any.mapNotNull { it.way }.filter { !allowed(it, chosen) }.map {
            when {
                it.lift -> "vleky kotva/poma"
                it.diff in listOf("novice", "easy") -> "modré"
                it.diff == "intermediate" -> "červené"
                it.diff in listOf("advanced", "expert", "freeride") -> "černé"
                else -> "neznámé"
            }
        }.distinct()
        return Segment(null, why = "Cesta vede jen přes: ${need.joinToString()}. Povol je v panelu, pokud je zvládneš.")
    }

    fun compute(c: Context) {
        val mine = ++run
        segments.value = emptyList()
        val points = stops.value.mapNotNull { it.pos }
        if (points.size < 2 || points.size < stops.value.size) { message.value = ""; return }
        val options = options(c)
        val app = c.applicationContext
        val skip = excluded.toSet()
        val main = Handler(Looper.getMainLooper())
        message.value = "Hledám trasu…"
        Thread {
            val result = runCatching {
                val area = doubleArrayOf(points.minOf { it.lat } - 0.02, points.minOf { it.lon } - 0.03,
                    points.maxOf { it.lat } + 0.02, points.maxOf { it.lon } + 0.03)
                require(area[2] - area[0] < 0.4 && area[3] - area[1] < 0.6) { "far" }
                downloadPisteArea(app, area) { _, _ -> }
                val ways = loadWays(app, area)
                val status = loadStatus(app, points.last())
                val kmh = (if (useMine(app)) myAverage(app) else null) ?: setting(app)
                val chosen = options.copy(speed = kmh / 3.6)
                val mineOk = ways.filter { key(it) !in skip }
                val open = mineOk.filter { status == null || !isClosed(it, status) }
                val found = if (ways.isEmpty()) emptyList()
                    else (1 until points.size).map { segment(open, mineOk, points[it - 1], points[it], chosen, status) }
                Triple(found, status, chosen.speed)
            }
            main.post {
                if (mine != run) return@post
                val (found, st, v) = result.getOrElse {
                    message.value = if (it.message == "far") "Body jsou moc daleko, navigace funguje v rámci jednoho střediska."
                        else "Trasu se nepodařilo spočítat."
                    return@post
                }
                status.value = st
                speed.value = v
                segments.value = found
                message.value = if (found.isEmpty()) "Pro tuto oblast nemám sjezdovky ani lanovky. Připoj se k internetu nebo stáhni areál." else ""
            }
        }.start()
    }
}

fun stepText(leg: Leg): String {
    val w = leg.way ?: return "Přejdi pěšky"
    val label = listOf(w.ref, w.name).filter { it.isNotBlank() }.distinct().joinToString(" – ")
    if (w.lift) {
        val kind = when (w.type) {
            "gondola", "cable_car", "mixed_lift" -> "kabinkou"
            "chair_lift" -> "sedačkou"
            "magic_carpet" -> "pásem"
            else -> "vlekem"
        }
        return "Vyjeď $kind" + if (label.isEmpty()) "" else " $label"
    }
    if (w.type == "connection") return "Pokračuj spojkou $label".trim()
    val colour = when (w.diff) {
        "novice", "easy" -> "modrou "
        "intermediate" -> "červenou "
        "advanced", "expert", "freeride" -> "černou "
        else -> ""
    }
    return "Sjeď ${colour}sjezdovku $label".trim()
}

fun meters(m: Double) = if (m < 1000) "${(m / 10).toInt() * 10} m" else km(m)

fun minutes(s: Double) = if (s < 50) "pod 1 min" else "${Math.round(s / 60)} min"

