package cz.skigroup.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Rozdělané lyžování po zavření aplikace systémem pokračuje.
        if (Store.activeId(this) != 0L && !Live.recording.value && hasLocation(this)) startRecording(this)
        setContent {
            val colors = if (isSystemInDarkTheme())
                darkColorScheme(primary = Color(0xFF7CC0FF), secondary = Color(0xFFFF8A3D))
            else lightColorScheme(primary = Color(0xFF0B5CAD), secondary = Color(0xFFE8701F))
            MaterialTheme(colorScheme = colors) { App() }
        }
    }
}

private fun hasLocation(c: Context) =
    c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun startRecording(c: Context) {
    c.startForegroundService(Intent(c, RecorderService::class.java))
}

private fun date(t: Long, pattern: String) = SimpleDateFormat(pattern, Locale("cs")).format(Date(t))
private fun km(m: Double) = String.format(Locale("cs"), "%.1f km", m / 1000)
private fun num(v: Double) = String.format(Locale("cs"), "%.0f", v)
private fun duration(ms: Long) = "${ms / 3_600_000} h ${ms / 60_000 % 60} min"

@Composable
private fun App() {
    var tab by remember { mutableIntStateOf(0) }
    var openDay by remember { mutableStateOf<Long?>(null) }
    Scaffold(bottomBar = {
        NavigationBar {
            listOf("⛷" to "Lyžování", "🗺" to "Mapa", "📅" to "Dny", "⚙" to "Nastavení").forEachIndexed { i, (icon, name) ->
                NavigationBarItem(selected = tab == i, onClick = { tab = i; openDay = null },
                    icon = { Text(icon, fontSize = 20.sp) }, label = { Text(name) })
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> Ski()
                1 -> MapTab(Live.points.value, Live.last.value)
                2 -> openDay?.let { DayDetail(it) { openDay = null } } ?: Days { openDay = it }
                else -> SettingsTab()
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    ElevatedCard(modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun StatGrid(s: Stats) {
    val cells = listOf(
        "Sjezdy" to "${s.runs}", "Lanovky" to "${s.lifts}",
        "Nalyžováno" to km(s.skiM), "Celkem i s vlekem" to km(s.totalM),
        "Nejvyšší rychlost" to "${num(s.maxKmh)} km/h", "Průměr na sjezdu" to "${num(s.avgSkiKmh)} km/h",
        "Výškové metry dolů" to "${num(s.dropM)} m", "Nejvyšší bod" to "${num(s.maxAlt)} m",
        "Čas na sjezdech" to duration(s.skiMs), "Čas na lanovkách" to duration(s.liftMs),
    )
    cells.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            row.forEach { (a, b) -> Stat(a, b, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Ski() {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val recording = Live.recording.value
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocation(context)) startRecording(context) else denied = true
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Skigroup", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                if (recording) confirm = true
                else ask.launch(
                    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
                    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            colors = if (recording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            else ButtonDefaults.buttonColors(),
            modifier = Modifier.fillMaxWidth().height(84.dp),
        ) { Text(if (recording) "Ukončit lyžování" else "Začít lyžovat", fontSize = 24.sp) }
        if (denied && !recording) Text("Bez povolení přesné polohy nelze lyžování zaznamenat. Povol ho v nastavení telefonu.",
            color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(16.dp))
        if (recording) {
            val last = Live.last.value
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Rychlost teď", last?.let { "${num(it.speed * 3.6)} km/h" } ?: "čekám na GPS", Modifier.weight(1f))
                Stat("Výška", last?.let { "${num(it.alt)} m" } ?: "…", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            StatGrid(Live.stats.value)
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Ukončit lyžování?") },
        text = { Text("Den se uloží do záložky Dny.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            context.startService(Intent(context, RecorderService::class.java).setAction(RecorderService.STOP))
        }) { Text("Ukončit") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Lyžovat dál") } },
    )
}

@Composable
private fun MapTab(points: List<Pt>, here: Pt?) {
    var picked by remember { mutableStateOf<Pt?>(null) }
    Box(Modifier.fillMaxSize()) {
        TrackMap(points, here, Modifier.fillMaxSize()) { picked = it }
        picked?.let {
            Card(Modifier.align(Alignment.TopCenter).padding(12.dp).clickable { picked = null }) {
                Text("${date(it.t, "H:mm:ss")}  •  ${num(it.speed * 3.6)} km/h  •  ${num(it.alt)} m", Modifier.padding(14.dp))
            }
        }
    }
}

@Composable
private fun Days(open: (Long) -> Unit) {
    val context = LocalContext.current
    val active = if (Live.recording.value) Store.activeId(context) else 0L
    val days = remember(active) {
        Store.ids(context).filter { it != active }.map { it to Analyzer.stats(Store.load(context, it)) }
    }
    if (days.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Zatím tu není žádné lyžování.") }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        items(days) { (id, s) ->
            ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { open(id) }) {
                Column(Modifier.padding(14.dp)) {
                    Text(date(id, "EEEE d. M. yyyy"), fontWeight = FontWeight.Bold)
                    Text("${date(id, "H:mm")}–${date(id + s.durationMs, "H:mm")}  •  ${km(s.skiM)}  •  sjezdy: ${s.runs}")
                }
            }
        }
    }
}

@Composable
private fun DayDetail(id: Long, back: () -> Unit) {
    val context = LocalContext.current
    val points = remember(id) { Store.load(context, id) }
    var showMap by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = back) { Text("‹ Zpět") }
            TextButton(onClick = { showMap = !showMap }) { Text(if (showMap) "Statistiky" else "Mapa") }
            TextButton(onClick = { confirm = true }) { Text("Smazat") }
        }
        if (showMap) MapTab(points, null)
        else Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { StatGrid(Analyzer.stats(points)) }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Smazat toto lyžování?") },
        text = { Text("Smazání nejde vrátit.") },
        confirmButton = { TextButton(onClick = { Store.delete(context, id); back() }) { Text("Smazat") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Ponechat") } },
    )
}

@Composable
private fun SettingsTab() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Store.mode(context)) }
    var offline by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Jak často zjišťovat polohu", fontWeight = FontWeight.Bold)
        GpsMode.entries.forEach { m ->
            Row(Modifier.fillMaxWidth().clickable { mode = m; Store.setMode(context, m) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == m, onClick = { mode = m; Store.setMode(context, m) })
                Text(m.label)
            }
        }
        Text("Změna se projeví od dalšího spuštění lyžování.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(24.dp))
        Text("Mapa bez internetu", fontWeight = FontWeight.Bold)
        Button(onClick = { downloadOffline(context) { offline = it } }) { Text("Stáhnout Szczyrk") }
        Text(offline)
        Spacer(Modifier.height(24.dp))
        Text("Baterie", fontWeight = FontWeight.Bold)
        Text("Aby Samsung záznam neukončil, otevři informace o aplikaci a u baterie zvol „Neomezeno“.")
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }) { Text("Otevřít informace o aplikaci") }
        Spacer(Modifier.height(24.dp))
        Text("Mapa: © OpenStreetMap, OpenFreeMap", style = MaterialTheme.typography.bodySmall)
    }
}
