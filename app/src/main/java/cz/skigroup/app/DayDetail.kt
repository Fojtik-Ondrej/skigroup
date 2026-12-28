package cz.skigroup.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun hm(ms: Long) = "${ms / 3_600_000} h ${ms / 60_000 % 60} min"

@Composable
fun DayDetail(id: Long, show: (Long) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val points = remember(id) { Store.load(context, id) }
    val stats = remember(id) { Analyzer.stats(points) }
    val place by produceState("", id) {
        value = withContext(Dispatchers.IO) {
            points.firstOrNull()?.let { placeAt(context.applicationContext, it.lat, it.lon)?.name }.orEmpty()
        }
    }
    var page by remember { mutableIntStateOf(0) }
    var index by remember(id) { mutableIntStateOf(-1) }
    var metric by remember { mutableStateOf(Metric.SPEED) }
    var byDistance by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val title = date(id, "EEEE d. MMMM").replaceFirstChar { it.uppercase() }
    val end = points.lastOrNull()?.t ?: id
    val summary = listOf("Sjezdy" to "${stats.runs}", "Nalyžováno" to km(stats.skiM),
        "Max. rychlost" to "${num(stats.maxKmh)} km/h", "Výškové metry" to "${num(stats.dropM)} m")
    // Šipky listují záznamy ve stejné složce; seznam je od nejnovějšího.
    val siblings = remember(id, move) {
        val folder = Store.folder(context, id)
        val active = if (Live.recording.value) Store.activeId(context) else 0L
        Store.ids(context).filter { it != active && Store.folder(context, it) == folder }
    }
    val older = siblings.getOrNull(siblings.indexOf(id) + 1)
    val newer = siblings.getOrNull(siblings.indexOf(id) - 1)
    BackHandler(onBack = back)

    @Composable
    fun Bar() = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("‹ Zpět", Modifier.clickable(onClick = back).padding(vertical = 8.dp), color = HEADER_SOFT)
        if (page == 0) Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Arrow("‹", older, show)
            Text("${date(id, "d. M.")} • ${km(stats.skiM)}", Modifier.weight(1f), color = Color.White,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
            Arrow("›", newer, show)
        }
        else Spacer(Modifier.weight(1f))
        Text("Sdílet", Modifier.clickable { shareImage(context, title, summary, points) }.padding(8.dp), color = HEADER_SOFT)
        Box {
            Text("⋮", Modifier.clickable { menu = true }.padding(horizontal = 12.dp, vertical = 8.dp), color = HEADER_SOFT,
                style = MaterialTheme.typography.titleLarge)
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Přesunout do složky") }, { menu = false; move = true })
                if (Group.code.value.isNotEmpty()) DropdownMenuItem({ Text("Poslat do chatu skupiny") }, {
                    menu = false; Group.send("$title: " + summary.joinToString { "${it.first} ${it.second}" })
                })
                DropdownMenuItem({ Text("Export GPX") }, { menu = false; exportGpx(context, id, Store.raw(context, id)) })
                DropdownMenuItem({ Text("Smazat") }, { menu = false; confirm = true })
            }
        }
    }

    @Composable
    fun Tabs() = TabRow(selectedTabIndex = page) {
        listOf("Mapa a graf", "Statistiky").forEachIndexed { i, n -> Tab(page == i, { page = i }, text = { Text(n) }) }
    }

    if (page == 1) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        BlueHeader {
            Bar()
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
            Text("${date(id, "H:mm")} – ${date(end, "H:mm")}" + if (place.isEmpty()) "" else "  •  $place",
                style = MaterialTheme.typography.bodySmall, color = HEADER_SOFT)
            Row(Modifier.padding(top = 12.dp)) {
                Head("Nalyžováno", km(stats.skiM), Modifier.weight(1f))
                Head("Sjezdů", "${stats.runs}", Modifier.weight(1f))
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color(0x40FFFFFF))
            Row {
                Small(num(stats.maxKmh), "max km/h", Modifier.weight(1f))
                Small(num(stats.avgSkiKmh), "průměr km/h", Modifier.weight(1f))
                Small("${num(stats.dropM)} m", "převýšení", Modifier.weight(1.2f))
            }
        }
        Tabs()
        SectionCard("Čas") {
            Row {
                Number(hm(stats.skiMs), "na sjezdech", Modifier.weight(1f))
                Number(hm(stats.liftMs), "na lanovkách", Modifier.weight(1f))
            }
            val rest = (end - id - stats.skiMs - stats.liftMs).coerceAtLeast(0)
            val rider = Color(0xFF7E57C2)
            Row(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(10.dp).clip(CircleShape)) {
                listOf(stats.skiMs to MaterialTheme.colorScheme.primary, stats.liftMs to rider,
                    rest to MaterialTheme.colorScheme.surfaceVariant).forEach { (ms, color) ->
                    if (ms > 0) Box(Modifier.weight(ms.toFloat()).fillMaxHeight().background(color))
                }
            }
            Text("modrá sjezdy  •  fialová lanovky  •  šedá pauzy a stání", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionCard("Sjezdy a lanovky") {
            Row {
                Number(km(stats.longestRunM), "nejdelší sjezd", Modifier.weight(1f))
                Number(if (stats.runs > 0) km(stats.skiM / stats.runs) else "–", "průměrný sjezd", Modifier.weight(1f))
            }
            Row {
                Number("${stats.lifts}", "jízd lanovkou", Modifier.weight(1f))
                Number(km(stats.totalM), "celkem i s vleky", Modifier.weight(1f))
            }
        }
        SectionCard("Výška") {
            Row {
                Number("${num(stats.maxAlt)} m", "nejvyšší bod", Modifier.weight(1f))
                Number("${num(stats.minAlt)} m", "nejnižší bod", Modifier.weight(1f))
            }
        }
    } else Column(Modifier.fillMaxSize()) {
        BlueHeader { Bar() }
        Tabs()
        val picked = points.getOrNull(index)
        val marker = picked?.let { listOf(Marker("sel", it.lat, it.lon, "", "#111827")) } ?: emptyList()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TrackMap(points, null, Modifier.fillMaxSize(), marker, metric = metric, fit = true,
                onPick = { p -> index = if (p == null) -1 else points.indexOf(p) })
            if (metric == Metric.SPEED) Card(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SPEED_LEGEND.forEach { (label, color) ->
                        Text("● $label", color = Color(android.graphics.Color.parseColor(color)), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    Metric.entries.forEach { m -> FilterChip(metric == m, { metric = m }, { Text(m.label) }) }
                    FilterChip(!byDistance, { byDistance = false }, { Text("podle času") })
                    FilterChip(byDistance, { byDistance = true }, { Text("podle km") })
                }
                Text(picked?.let { "${date(it.t, "H:mm:ss")}  •  ${num(it.speed * 3.6)} km/h  •  ${num(it.alt)} m" }
                    ?: "Přejeď prstem po grafu. Dvěma prsty přiblížíš.", fontWeight = FontWeight.Bold)
                DayGraph(points, metric, byDistance, index) { index = it }
            }
        }
    }
    if (confirm) Confirm("Smazat toto lyžování?", "Smazání nejde vrátit.", "Smazat", { confirm = false }) { Store.delete(context, id); back() }
    if (move) {
        var path by remember { mutableStateOf(Store.folder(context, id)) }
        val existing = remember { Store.ids(context).map { Store.folder(context, it) }.filter { it.isNotEmpty() }.distinct() }
        AlertDialog(
            onDismissRequest = { move = false }, title = { Text("Složka") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(path, { path = it }, label = { Text("Např. Lyže/Alpy 2027") }, singleLine = true)
                    existing.forEach { TextButton(onClick = { path = it }) { Text(it) } }
                }
            },
            confirmButton = { TextButton(onClick = { Store.setFolder(context, id, path); move = false }) { Text("Uložit") } },
            dismissButton = { TextButton(onClick = { move = false }) { Text("Zrušit") } },
        )
    }
}

/** Přepnutí na sousední záznam; když žádný není, šipka ztmavne. */
@Composable
private fun Arrow(sign: String, target: Long?, show: (Long) -> Unit) = Box(
    Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = if (target == null) 0.05f else 0.18f))
        .clickable(enabled = target != null) { target?.let(show) },
    contentAlignment = Alignment.Center,
) {
    Text(sign, color = Color.White.copy(alpha = if (target == null) 0.25f else 1f),
        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
}

@Composable
private fun Head(label: String, value: String, modifier: Modifier) = Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = HEADER_SOFT)
    Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1)
}

@Composable
private fun Small(value: String, label: String, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    Text(label, style = MaterialTheme.typography.labelSmall, color = HEADER_SOFT)
}
