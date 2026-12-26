package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

private class Result(val count: Int, val status: Status?, val route: List<Leg>?, val warning: String, val why: String, val speed: Double)

object Navigation {
    val goal = mutableStateOf<Pos?>(null)
    val goalName = mutableStateOf("")
    val start = mutableStateOf<Pos?>(null)
    val pickingStart = mutableStateOf(false)
    val legs = mutableStateOf<List<Leg>>(emptyList())
    val message = mutableStateOf("")
    val status = mutableStateOf<Status?>(null)
    /** Upozornění, když trasa vede přes hlášeně zavřené úseky. */
    val warning = mutableStateOf("")
    val speed = mutableStateOf(20 / 3.6)
    /** Sjezdovky a vleky, které uživatel sám označil jako zavřené. */
    private val excluded = mutableSetOf<String>()
    private var run = 0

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

    fun to(c: Context, lat: Double, lon: Double, name: String) {
        goal.value = Pos(lat, lon)
        goalName.value = name
        excluded.clear()
        fromHere(c)
    }

    @SuppressLint("MissingPermission")
    fun fromHere(c: Context) {
        legs.value = emptyList()
        status.value = null
        pickingStart.value = false
        val last = Live.last.value?.takeIf { System.currentTimeMillis() - it.t < 60_000 }
        if (last != null) { start.value = Pos(last.lat, last.lon); compute(c); return }
        if (!hasLocation(c)) { chooseStart("Poloha není povolená."); return }
        message.value = "Zjišťuji polohu…"
        LocationServices.getFusedLocationProviderClient(c).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { l -> if (l == null) chooseStart("Polohu se nepodařilo zjistit.") else { start.value = Pos(l.latitude, l.longitude); compute(c) } }
            .addOnFailureListener { chooseStart("Polohu se nepodařilo zjistit.") }
    }

    fun chooseStart(why: String = "") {
        legs.value = emptyList()
        pickingStart.value = true
        message.value = "$why Klepni na mapě na místo, odkud chceš vyrazit.".trim()
    }

    fun startAt(c: Context, p: Pos) { start.value = p; pickingStart.value = false; compute(c) }

    fun exclude(c: Context, w: Way) { excluded += w.name.ifEmpty { w.ref }.ifEmpty { "#${w.id}" }; compute(c) }

    fun close() { run++; goal.value = null; legs.value = emptyList(); pickingStart.value = false; message.value = "" }

    fun compute(c: Context) {
        val from = start.value ?: return
        val to = goal.value ?: return
        val options = options(c)
        val app = c.applicationContext
        val mine = ++run
        val skip = excluded.toSet()
        val main = Handler(Looper.getMainLooper())
        legs.value = emptyList()
        warning.value = ""
        message.value = "Hledám trasu…"
        if (from.to(to) > 25_000) { message.value = "Cíl je moc daleko, navigace funguje v rámci jednoho střediska."; return }
        Thread {
            val result = runCatching {
                val area = doubleArrayOf(minOf(from.lat, to.lat) - 0.02, minOf(from.lon, to.lon) - 0.03,
                    maxOf(from.lat, to.lat) + 0.02, maxOf(from.lon, to.lon) + 0.03)
                downloadPisteArea(app, area) { _, _ -> }
                val ways = loadWays(app, area)
                val status = loadStatus(app, to)
                val kmh = (if (useMine(app)) myAverage(app) else null) ?: setting(app)
                val chosen = options.copy(speed = kmh / 3.6)
                val mineOk = ways.filter { w -> w.name.ifEmpty { w.ref }.ifEmpty { "#${w.id}" } !in skip }
                val open = mineOk.filter { status == null || !isClosed(it, status) }
                var route = findRoute(open, from, to, chosen)
                var warn = ""
                var why = ""
                if (route == null && status != null) {
                    route = findRoute(mineOk, from, to, chosen)
                    if (route != null) {
                        val shut = route.mapNotNull { it.way }.filter { isClosed(it, status) }
                            .map { it.ref.ifEmpty { it.name } }.distinct()
                        warn = "⚠ Jiná cesta není. Tato vede přes úseky hlášené jako zavřené: ${shut.joinToString()}. Ověř na místě."
                    }
                }
                if (route == null) {
                    val all = chosen.copy(blue = true, red = true, black = true, unknown = true, drag = true)
                    val any = findRoute(mineOk, from, to, all)
                    if (any != null) {
                        val need = any.mapNotNull { it.way }.filter { !allowed(it, chosen) }.map {
                            when { it.lift -> "vleky kotva/poma"; it.diff in listOf("novice", "easy") -> "modré"
                                it.diff == "intermediate" -> "červené"; it.diff in listOf("advanced", "expert", "freeride") -> "černé"
                                else -> "neznámé" }
                        }.distinct()
                        why = "Cesta vede jen přes: ${need.joinToString()}. Povol je nahoře, pokud je zvládneš."
                    }
                }
                Result(ways.size, status, route, warn, why, chosen.speed)
            }
            main.post {
                if (mine != run) return@post
                val r = result.getOrElse { message.value = "Trasu se nepodařilo spočítat."; return@post }
                status.value = r.status
                warning.value = r.warning
                speed.value = r.speed
                legs.value = r.route.orEmpty()
                message.value = when {
                    r.route != null -> ""
                    r.count == 0 -> "Pro tuto oblast nemám sjezdovky ani lanovky. Připoj se k internetu nebo stáhni areál."
                    r.why.isNotEmpty() -> r.why
                    else -> "Trasu se nepodařilo najít. V mapových datech nejspíš chybí spojení, zkus jiný cíl nebo start."
                }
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

private fun meters(m: Double) = if (m < 1000) "${(m / 10).toInt() * 10} m" else km(m)

private fun minutes(s: Double) = if (s < 50) "pod 1 min" else "${Math.round(s / 60)} min"

@Composable
fun NavigationPanel(modifier: Modifier = Modifier) {
    val c = LocalContext.current
    var options by remember { mutableStateOf(Navigation.options(c)) }
    fun toggle(key: String, value: Boolean) { Navigation.set(c, key, value); options = Navigation.options(c) }
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cíl: ${Navigation.goalName.value}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = { Navigation.close() }) { Text("Zavřít") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(options.blue, { toggle("blue", !options.blue) }, { Text("🔵 modré") })
                FilterChip(options.red, { toggle("red", !options.red) }, { Text("🔴 červené") })
                FilterChip(options.black, { toggle("black", !options.black) }, { Text("⚫ černé") })
                FilterChip(options.unknown, { toggle("unknown", !options.unknown) }, { Text("neznámé") })
                FilterChip(options.drag, { toggle("drag", !options.drag) }, { Text("vleky kotva/poma") })
            }
            Row {
                TextButton(onClick = { Navigation.fromHere(c) }) { Text("Z mé polohy") }
                TextButton(onClick = { Navigation.chooseStart() }) { Text("Vybrat start") }
            }
            if (Navigation.message.value.isNotEmpty()) Text(Navigation.message.value)
            val speed = Navigation.speed.value
            val all = Navigation.legs.value
            val legs = all.filter { it.way?.lift == true || it.meters > 30 }
            if (all.isNotEmpty()) {
                val total = all.sumOf { seconds(it.way, it.meters, speed) }
                Text("Asi ${minutes(total)} (sjezd ${(speed * 3.6).toInt()} km/h, 3 min čekání na lanovku)",
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            }
            if (Navigation.warning.value.isNotEmpty())
                Text(Navigation.warning.value, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            LazyColumn(Modifier.heightIn(max = 190.dp)) {
                itemsIndexed(legs) { i, leg ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ", fontWeight = FontWeight.Black)
                        Text("${stepText(leg)} (${meters(leg.meters)}, ${minutes(seconds(leg.way, leg.meters, speed))})", Modifier.weight(1f))
                        leg.way?.let { w -> Text("zavřeno?", Modifier.clickable { Navigation.exclude(c, w) }.padding(6.dp),
                            color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium) }
                    }
                }
            }
            if (Navigation.legs.value.isNotEmpty()) {
                val s = Navigation.status.value
                if (s == null) Text("Stav otevření neznám, řiď se značením na svahu.", style = MaterialTheme.typography.labelSmall)
                else {
                    Text("Zavřené jsem vynechal podle LiftRadar (liftradar.eu), neoficiální údaje: ${s.resorts.joinToString()}",
                        style = MaterialTheme.typography.labelSmall)
                    s.sources.take(3).forEach { Text(linked(it, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                }
            }
        }
    }
}
