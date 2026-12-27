package cz.skigroup.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

private class Day(val id: Long, val stats: Stats, val folder: String, val sketch: List<Pt>)

/** Malý náčrt trasy bez mapy. */
@Composable
private fun Sketch(p: List<Pt>) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp)) {
        if (p.size < 2) return@Canvas
        val latMin = p.minOf { it.lat }
        val lonMin = p.minOf { it.lon }
        val k = kotlin.math.cos(Math.toRadians(latMin))
        val span = maxOf((p.maxOf { it.lon } - lonMin) * k, p.maxOf { it.lat } - latMin, 1e-4)
        fun at(q: Pt) = Offset(((q.lon - lonMin) * k / span * size.width).toFloat(),
            (size.height - (q.lat - latMin) / span * size.height).toFloat())
        for (i in 1 until p.size) if (!p[i].gap) drawLine(color, at(p[i - 1]), at(p[i]), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Value(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color(0xFFBBD6F5))
    }
}

/** Lyžařská sezóna začíná v září. */
private fun seasonStart(now: Long): Long = Calendar.getInstance().run {
    timeInMillis = now
    val year = if (get(Calendar.MONTH) >= Calendar.SEPTEMBER) get(Calendar.YEAR) else get(Calendar.YEAR) - 1
    clear()
    set(year, Calendar.SEPTEMBER, 1)
    timeInMillis
}

/** Nejlepší výkony této sezóny; klepnutí otevře den, kdy padly. */
@Composable
private fun Records(all: List<Day>, open: (Long) -> Unit) {
    val season = all.filter { it.id >= seasonStart(System.currentTimeMillis()) && it.stats.skiM >= 100 }
    if (season.isEmpty()) return
    var shown by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { shown = !shown }.padding(14.dp)) {
                Text("🏆 Rekordy sezóny", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                Text(if (shown) "Skrýt" else "Ukázat", color = MaterialTheme.colorScheme.secondary)
            }
            if (shown) listOf<Triple<String, (Stats) -> Double, (Double) -> String>>(
                Triple("Nejvyšší rychlost", { it.maxKmh }, { "${num(it)} km/h" }),
                Triple("Nejdelší sjezd", { it.longestRunM }, { km(it) }),
                Triple("Nejvíc na lyžích za záznam", { it.skiM }, { km(it) }),
                Triple("Nejvíc výškových metrů", { it.dropM }, { "${num(it)} m" }),
                Triple("Nejvíc sjezdů", { it.runs.toDouble() }, { num(it) }),
            ).forEach { (label, value, text) ->
                val best = season.maxBy { value(it.stats) }
                if (value(best.stats) > 0) Row(Modifier.fillMaxWidth().clickable { open(best.id) }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label)
                        Text(date(best.id, "EEE d. M. yyyy"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(text(value(best.stats)), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

private fun hours(ms: Long) = "${ms / 3_600_000} h ${ms / 60_000 % 60} min"

@Composable
private fun Big(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color(0xFFBBD6F5))
        Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = Color.White, maxLines = 1)
    }
}

/** Záhlaví přes celou šířku se souhrnem všech záznamů ve složce. */
@Composable
private fun Summary(title: String, back: (() -> Unit)?, days: List<Day>) {
    val skiM = days.sumOf { it.stats.skiM }
    val skiMs = days.sumOf { it.stats.skiMs }
    val average = if (skiMs > 0) num(skiM / (skiMs / 1000.0) * 3.6) else "–"
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
        .background(Brush.verticalGradient(listOf(Color(0xFF062344), Color(0xFF0B5CAD))))
        .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 20.dp)) {
        if (back != null) Text("‹ Zpět", Modifier.clickable(onClick = back).padding(vertical = 6.dp), color = Color(0xFFBBD6F5))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(Modifier.height(18.dp))
        Row {
            Big("Nalyžováno", km(skiM), Modifier.weight(1f))
            Big("Celkový čas", hours(days.sumOf { it.stats.durationMs }), Modifier.weight(1f))
        }
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Color(0x40FFFFFF))
        Row(Modifier.fillMaxWidth()) {
            Value(num(days.maxOfOrNull { it.stats.maxKmh } ?: 0.0), "max km/h", Modifier.weight(1f))
            Value(average, "průměr km/h", Modifier.weight(1f))
            Value(hours(skiMs), "čas sjezdů", Modifier.weight(1.3f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Days(folder: String, setFolder: (String) -> Unit, open: (Long) -> Unit) {
    val context = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    val active = if (Live.recording.value) Store.activeId(context) else 0L
    val days by produceState<List<Day>?>(null, active, reload) {
        value = withContext(Dispatchers.IO) {
            Store.ids(context).filter { it != active }.map {
                val p = Store.load(context, it)
                Day(it, Analyzer.stats(p), Store.folder(context, it), p.filterIndexed { i, _ -> i % maxOf(1, p.size / 80) == 0 })
            }
        }
    }
    var selected by remember(folder) { mutableStateOf(setOf<Long>()) }
    var newFolder by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var removeFolder by remember { mutableStateOf<String?>(null) }
    val all = days ?: run {
        Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val folders = remember(reload, all) { Store.folders(context) }
    val prefix = if (folder.isEmpty()) "" else "$folder/"
    val inside = all.filter { folder.isEmpty() || it.folder == folder || it.folder.startsWith(prefix) }
    val here = all.filter { it.folder == folder }
    val children = folders.filter { it.startsWith(prefix) && it != folder && !it.removePrefix(prefix).contains("/") }
    if (folder.isNotEmpty() || selected.isNotEmpty()) BackHandler {
        if (selected.isNotEmpty()) selected = emptySet() else setFolder(folder.substringBeforeLast("/", ""))
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Summary(if (folder.isEmpty()) "Moje lyžování" else "📁 ${folder.substringAfterLast("/")}",
                    if (folder.isEmpty()) null else ({ setFolder(folder.substringBeforeLast("/", "")) }), inside)
                if (folder.isEmpty()) Box(Modifier.padding(horizontal = 14.dp)) { Records(all, open) }
            }
            if (children.isNotEmpty()) item {
                Text("Složky", Modifier.padding(start = 14.dp, top = 10.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(children.chunked(2)) { row ->
                Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { path ->
                        val count = all.count { it.folder == path || it.folder.startsWith("$path/") }
                        Surface(Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .combinedClickable(onClick = { setFolder(path) }, onLongClick = { removeFolder = path }),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Column(Modifier.padding(12.dp)) {
                                Text("📁 " + path.substringAfterLast("/"), fontWeight = FontWeight.Bold, maxLines = 1)
                                Text("záznamů: $count", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (here.isEmpty() && children.isEmpty()) item { Text("Zatím tu nic není.", Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) }
            if (inside.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp), verticalAlignment = Alignment.Bottom) {
                    Text("Poslední záznamy", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("záznamů: ${inside.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            here.groupBy { date(it.id, "LLLL yyyy") }.forEach { (month, list) ->
                item(key = month) {
                    Text(month.replaceFirstChar { it.uppercase() }, Modifier.padding(start = 14.dp, top = 8.dp),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list, key = { it.id }) { d ->
                    val marked = d.id in selected
                    fun toggle() { selected = if (marked) selected - d.id else selected + d.id }
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(16.dp))
                        .combinedClickable(onClick = { if (selected.isEmpty()) open(d.id) else toggle() }, onLongClick = { toggle() }),
                        color = if (marked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Sketch(d.sketch)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(date(d.id, "EEE d. M."), fontWeight = FontWeight.Bold)
                                Text("${date(d.id, "H:mm")}–${date(d.id + d.stats.durationMs, "H:mm")}", style = MaterialTheme.typography.bodySmall)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(km(d.stats.skiM), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text("sjezdy: ${d.stats.runs}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (marked) Text("  ✓", fontWeight = FontWeight.Black)
                        }
                    }
                }
            }
        }
        if (selected.isEmpty()) FloatingActionButton(onClick = { newFolder = true },
            Modifier.align(Alignment.BottomEnd).padding(18.dp), shape = RoundedCornerShape(50)) {
            Text("+", style = MaterialTheme.typography.headlineMedium)
        } else Surface(Modifier.align(Alignment.BottomCenter).padding(12.dp), shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("  Vybráno: ${selected.size}")
                TextButton(onClick = { moving = true }) { Text("Přesunout") }
                TextButton(onClick = { deleting = true }) { Text("Smazat") }
                TextButton(onClick = { selected = emptySet() }) { Text("Zrušit") }
            }
        }
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newFolder = false }, title = { Text("Nová složka") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Název") }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                Store.addFolder(context, prefix + name); newFolder = false; reload++
            }) { Text("Vytvořit") } },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Zrušit") } },
        )
    }
    if (moving) {
        fun move(to: String) { selected.forEach { Store.setFolder(context, it, to) }; selected = emptySet(); moving = false; reload++ }
        AlertDialog(
            onDismissRequest = { moving = false }, title = { Text("Přesunout do") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { move("") }) { Text("Hlavní přehled") }
                    folders.forEach { TextButton(onClick = { move(it) }) { Text("📁 $it") } }
                    if (folders.isEmpty()) Text("Nejdřív vytvoř složku tlačítkem +.")
                }
            },
            confirmButton = { TextButton(onClick = { moving = false }) { Text("Zrušit") } },
        )
    }
    if (deleting) Confirm("Smazat vybrané záznamy (${selected.size})?", "Smazání nejde vrátit.", "Smazat", { deleting = false }) {
        selected.forEach { Store.delete(context, it) }; selected = emptySet(); reload++
    }
    removeFolder?.let { path ->
        Confirm("Smazat složku ${path.substringAfterLast("/")}?", "Záznamy v ní zůstanou, jen se přesunou o úroveň výš.",
            "Smazat", { removeFolder = null }) { Store.removeFolder(context, path); reload++ }
    }
}
