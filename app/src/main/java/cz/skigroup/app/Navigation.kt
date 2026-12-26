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

object Navigation {
    val goal = mutableStateOf<Pos?>(null)
    val goalName = mutableStateOf("")
    val start = mutableStateOf<Pos?>(null)
    val pickingStart = mutableStateOf(false)
    val legs = mutableStateOf<List<Leg>>(emptyList())
    val message = mutableStateOf("")
    val status = mutableStateOf<Status?>(null)
    /** Sjezdovky a vleky, které uživatel sám označil jako zavřené. */
    private val excluded = mutableSetOf<String>()
    private var run = 0

    private fun prefs(c: Context) = c.getSharedPreferences("navigation", Context.MODE_PRIVATE)
    fun options(c: Context) = prefs(c).let {
        RouteOptions(it.getBoolean("blue", true), it.getBoolean("red", true), it.getBoolean("black", false),
            it.getBoolean("unknown", false), it.getBoolean("drag", true))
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
        message.value = "Hledám trasu…"
        if (from.to(to) > 25_000) { message.value = "Cíl je moc daleko, navigace funguje v rámci jednoho střediska."; return }
        Thread {
            val result = runCatching {
                val area = doubleArrayOf(minOf(from.lat, to.lat) - 0.02, minOf(from.lon, to.lon) - 0.03,
                    maxOf(from.lat, to.lat) + 0.02, maxOf(from.lon, to.lon) + 0.03)
                downloadPisteArea(app, area) { _, _ -> }
                val ways = loadWays(app, area)
                val status = loadStatus(app, to)
                val usable = ways.filter { w ->
                    w.name.ifEmpty { w.ref }.ifEmpty { "#${w.id}" } !in skip && (status == null || !isClosed(w, status))
                }
                Triple(ways.size, status, findRoute(usable, from, to, options))
            }
            main.post {
                if (mine != run) return@post
                val (count, found, route) = result.getOrElse { message.value = "Trasu se nepodařilo spočítat."; return@post }
                status.value = found
                legs.value = route.orEmpty()
                message.value = when {
                    route != null -> ""
                    count == 0 -> "Pro tuto oblast nemám sjezdovky ani lanovky. Připoj se k internetu nebo stáhni areál."
                    else -> "Trasu se nepodařilo najít. Zkus povolit další obtížnost nebo vleky."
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
            val legs = Navigation.legs.value.filter { it.way != null || it.meters > 30 }
            LazyColumn(Modifier.heightIn(max = 190.dp)) {
                itemsIndexed(legs) { i, leg ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ", fontWeight = FontWeight.Black)
                        Text("${stepText(leg)} (${meters(leg.meters)})", Modifier.weight(1f))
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
