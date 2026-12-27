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
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private fun route(intent: Intent?) {
        val group = intent?.getStringExtra("group") ?: return
        if (group in Group.feeds) Group.select(group)
        Nav.page.value = intent.getIntExtra("page", 1)
        Nav.pin.value = null
        Nav.tab.value = 2
        intent.removeExtra("group")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    override fun onStart() {
        super.onStart()
        Group.foreground = true
        Group.online(true)
        ListenService.sync(this)
    }

    override fun onStop() {
        super.onStop()
        Group.foreground = false
        // Bez běžícího záznamu a sdílení se spojení zavře, ať nežere baterii.
        if (Store.activeId(this) == 0L && !Group.sharing && !Group.background) Group.online(false)
        ListenService.sync(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Rozdělané lyžování po zavření aplikace systémem pokračuje.
        if ((Store.activeId(this) != 0L || Group.sharing) && hasLocation(this)) service(this, RecorderService.REFRESH)
        route(intent)
        setContent {
            SkiTheme { App() }
        }
    }
}

fun hasLocation(c: Context) =
    c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

fun date(t: Long, pattern: String) = SimpleDateFormat(pattern, Locale("cs")).format(Date(t))
fun km(m: Double) = String.format(Locale("cs"), "%.1f km", m / 1000)
fun num(v: Double) = String.format(Locale("cs"), "%.0f", v)
private fun duration(ms: Long) = "${ms / 3_600_000} h ${ms / 60_000 % 60} min"

@Composable
private fun App() {
    var tab by Nav.tab
    val context = LocalContext.current
    var setup by remember { mutableStateOf(!context.getSharedPreferences("skigroup", Context.MODE_PRIVATE).getBoolean("setup", false)) }
    var openDay by remember { mutableStateOf<Long?>(null) }
    var folder by remember { mutableStateOf("") }
    var fromHome by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<String?>(null) }
    var maps by remember { mutableStateOf(false) }
    if (setup) {
        Surface(Modifier.fillMaxSize()) {
            Setup { context.getSharedPreferences("skigroup", Context.MODE_PRIVATE).edit().putBoolean("setup", true).apply(); setup = false }
        }
        return
    }
    LaunchedEffect(Unit) { Update.check(context) }
    UpdateDialog()
    // Při psaní se spodní lišta schová, aby pole bylo těsně nad klávesnicí.
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Scaffold(bottomBar = {
        if (!keyboard) NavigationBar {
            listOf(R.drawable.ic_ski to "Lyžuj", R.drawable.ic_map to "Mapa", R.drawable.ic_group to "Skupina", R.drawable.ic_days to "Dny", R.drawable.ic_more to "Víc").forEachIndexed { i, (icon, name) ->
                NavigationBarItem(selected = tab == i, onClick = { tab = i; openDay = null; fromHome = false; focus = null; maps = false; Offline.selecting.value = false },
                    icon = {
                        BadgedBox(badge = { if (i == 2 && Group.codes.any { Group.unread(it) > 0 }) Badge() }) {
                            Icon(painterResource(icon), null)
                        }
                    }, label = { Text(name) })
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
            when (tab) {
                0 -> Ski({ openDay = it; fromHome = true; tab = 3 }) { tab = 2 }
                1 -> MapTab(Live.points.value, Live.last.value, true, focus)
                2 -> GroupScreen { focus = it; tab = 1 }
                3 -> openDay?.let { DayDetail(it) { openDay = null; if (fromHome) { fromHome = false; tab = 0 } } } ?: Days(folder, { folder = it }) { openDay = it }
                else -> if (maps) OfflineScreen({ maps = false }) { Offline.selecting.value = true; maps = false; tab = 1 }
                    else SettingsTab { maps = true }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    ElevatedCard(modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun Ski(openDay: (Long) -> Unit, openGroup: () -> Unit) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val recording = Live.recording.value
    var gpsOff by remember { mutableStateOf(false) }
    val withGps = rememberWithGps { gpsOff = true }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocation(context)) withGps { gpsOff = false; service(context, RecorderService.START) } else denied = true
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        var adding by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupSwitcher(Modifier.weight(1f)) { adding = true }
            if (Group.code.value.isNotEmpty()) HoldSos(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        }
        if (adding) AddGroupDialog { adding = false }
        Spacer(Modifier.height(14.dp))
        SosBanner(Modifier.padding(bottom = 14.dp))
        Hero(recording)
        Spacer(Modifier.height(14.dp))
        val paused = if (recording) Live.pausedAt.value else 0L
        if (recording) {
            if (paused != 0L) Text("Pozastaveno od ${date(paused, "H:mm")}. Nic se nezaznamenává.",
                Modifier.padding(bottom = 8.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { service(context, if (paused != 0L) RecorderService.RESUME else RecorderService.PAUSE) },
                    modifier = Modifier.weight(1f).height(84.dp), shape = MaterialTheme.shapes.large,
                    colors = if (paused != 0L) ButtonDefaults.buttonColors()
                    else ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                ) { Text(if (paused != 0L) "Pokračovat" else "Pozastavit", fontSize = 20.sp) }
                Button(onClick = { confirm = true }, modifier = Modifier.weight(1f).height(84.dp), shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Ukončit", fontSize = 20.sp) }
            }
        } else Button(
            onClick = {
                ask.launch(
                    if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
                    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            modifier = Modifier.fillMaxWidth().height(84.dp), shape = MaterialTheme.shapes.large,
        ) { Text("Začít lyžovat", fontSize = 24.sp) }
        if (denied && !recording) Text("Bez povolení přesné polohy nelze lyžování zaznamenat. Povol ho v nastavení telefonu.",
            color = MaterialTheme.colorScheme.error)
        if (gpsOff && !recording) Text("Lyžování se nespustilo, protože je vypnutá poloha (GPS).", color = MaterialTheme.colorScheme.error)
        val time = now()
        if (recording && paused == 0L && remember(time) { !gpsOn(context) }) Text("Poloha (GPS) je vypnutá, záznam se teď neukládá!",
            color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        if (Group.sosAt.value == 0L) RescueButton(Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        if (recording) {
            val last = Live.last.value.takeIf { paused == 0L }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("Rychlost teď", last?.let { "${num(it.speed * 3.6)} km/h" } ?: if (paused != 0L) "pauza" else "čekám na GPS", Modifier.weight(1f))
                Stat("Výška", last?.let { "${num(it.alt)} m" } ?: "…", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            StatGrid(Live.stats.value)
        } else HomeCards(openDay, openGroup)
    }
    if (confirm) {
        val short = System.currentTimeMillis() - Store.activeId(context) < 120_000
        val empty = Live.stats.value.skiM < 100
        val offer = short || empty
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Ukončit lyžování?") },
            text = { Text(when {
                short -> "Záznam je kratší než 2 minuty. Chceš ho uložit, nebo zahodit?"
                empty -> "V záznamu není žádný sjezd. Chceš ho uložit, nebo zahodit?"
                else -> "Den se uloží do záložky Dny."
            }) },
            confirmButton = {
                Row {
                    if (offer) TextButton(onClick = { confirm = false; service(context, RecorderService.DISCARD) }) { Text("Zahodit") }
                    TextButton(onClick = { confirm = false; service(context, RecorderService.STOP) }) { Text(if (offer) "Uložit" else "Ukončit") }
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Lyžovat dál") } },
        )
    }
}

@Composable
private fun MapTab(points: List<Pt>, here: Pt?, group: Boolean, focus: String? = null, picked: Pt? = null, pick: ((Pt?) -> Unit)? = null) {
    val context = LocalContext.current
    var own by remember { mutableStateOf<Pt?>(null) }
    val selected = if (pick != null) picked else own
    var target by remember(focus) { mutableStateOf(focus) }
    var newPin by remember { mutableStateOf<Triple<Double, Double, String>?>(null) }
    var chosen by remember { mutableStateOf<DoubleArray?>(null) }
    val selecting = group && Offline.selecting.value
    val t = now()
    var pressed by remember { mutableStateOf<Triple<Double, Double, String>?>(null) }
    val stops = if (group) Navigation.stops.value else emptyList()
    val legs = remember(Navigation.segments.value, group) {
        if (group) Navigation.segments.value.flatMap { it.legs.orEmpty() } else emptyList()
    }
    var mapHeight by remember { mutableIntStateOf(0) }
    var panelHeight by remember { mutableIntStateOf(0) }
    var routes by remember { mutableStateOf(false) }
    val inGroup = group && Group.code.value.isNotEmpty()
    val friends = if (inGroup) Group.members.value.filter { it.uid != Group.uid && it.lat != null } else emptyList()
    val pins = if (inGroup) Group.pins.value else emptyList()
    val markers = friends.map { Marker(it.uid, it.lat!!, it.lon!!, "${it.name} (${ago(it.t, t)})", "#7C3AED") } +
        pins.map { Marker(it.id, it.lat, it.lon, it.title, "#E8701F") } +
        listOfNotNull(Group.chat.value.firstOrNull { inGroup && "sos:${it.id}" == focus && it.lat != null }?.let {
            Marker("sos:${it.id}", it.lat!!, it.lon!!, "SOS ${it.name}", "#D7263D") }) +
        stops.mapIndexedNotNull { i, s ->
            val p = s.pos ?: return@mapIndexedNotNull null
            when (i) {
                0 -> Marker("stop", p.lat, p.lon, "Start", "#1F8A4C")
                stops.size - 1 -> Marker("stop", p.lat, p.lon,
                    routeTotal(Navigation.segments.value, Navigation.speed.value)?.let { "${it.first} • ${it.second}" } ?: "Cíl", "#FF2D95")
                else -> Marker("stop", p.lat, p.lon, "Bod ${i + 1}", "#2563EB")
            }
        } +
        listOfNotNull(selected?.let { Marker("sel", it.lat, it.lon, "", "#111827") })
    val friend = friends.firstOrNull { it.uid == target }
    val pin = pins.firstOrNull { it.id == target }
    val sos = if (inGroup) Group.chat.value.firstOrNull { "sos:${it.id}" == target && it.lat != null && it.lon != null } else null
    val goal = friend?.let { it.lat!! to it.lon!! } ?: pin?.let { it.lat to it.lon } ?: sos?.let { it.lat!! to it.lon!! }
    val guide = if (here != null && goal != null) here to here.copy(lat = goal.first, lon = goal.second) else null
    Box(Modifier.fillMaxSize().onSizeChanged { mapHeight = it.height }) {
        TrackMap(points, here, Modifier.fillMaxSize(), markers, guide,
            onPick = { if (pick != null) pick(it) else own = it; target = null },
            onTap = if (group && Navigation.picking.value != null) { lat, lon -> Navigation.picked(context, Pos(lat, lon)) } else null,
            route = legs, routeInset = if (stops.isEmpty()) 0 else panelHeight,
            onMarker = { target = it },
            onLongPress = { lat, lon, name -> if (group) pressed = Triple(lat, lon, name) },
            center = if (focus != null) goal else null,
            selecting = selecting, onSelected = { chosen = it; Offline.selecting.value = false })
        Column(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
            selected?.let {
                Card(Modifier.clickable { if (pick != null) pick(null) else own = null }) {
                    Text("${date(it.t, "H:mm:ss")}  •  ${num(it.speed * 3.6)} km/h  •  ${num(it.alt)} m", Modifier.padding(12.dp))
                }
            }
            friend?.let {
                Card(Modifier.clickable { target = null }) {
                    Text(it.name + (here?.let { h -> ": " + distanceText(h, it.lat!!, it.lon!!) } ?: "") + "  •  ${ago(it.t, t)}", Modifier.padding(12.dp))
                    Row {
                        TextButton(onClick = { Navigation.to(context, it.lat!!, it.lon!!, it.name); target = null }) { Text("Navigovat") }
                        if (stops.isNotEmpty()) TextButton(onClick = { Navigation.addStop(context, Pos(it.lat!!, it.lon!!), it.name); target = null }) { Text("Přidat do trasy") }
                    }
                }
            }
            pin?.let {
                Card {
                    PinBody(it)
                    Row {
                        TextButton(onClick = { Navigation.to(context, it.lat, it.lon, it.title); target = null }) { Text("Navigovat") }
                        if (stops.isNotEmpty()) TextButton(onClick = { Navigation.addStop(context, Pos(it.lat, it.lon), it.title); target = null }) { Text("Do trasy") }
                        TextButton(onClick = { target = null }) { Text("Zavřít") }
                    }
                }
            }
        }
        if (stops.isNotEmpty()) RoutePanel(mapHeight, Modifier.align(Alignment.BottomCenter)) { panelHeight = it }
        else Column(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 36.dp)) {
            if (group && Offline.status.value.isNotEmpty()) Card(Modifier.clickable { Offline.status.value = "" }) {
                Text(Offline.status.value, Modifier.padding(8.dp))
            }
            if (group && !selecting) FilledTonalButton(onClick = { routes = true }) { Text("Trasy") }
            if (group) FilledTonalButton(onClick = { Offline.selecting.value = !selecting }) {
                Text(if (selecting) "Zrušit výběr" else "Stáhnout oblast")
            }
        }
        if (selecting) Card(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
            Text("Táhni prstem přes část mapy, kterou chceš stáhnout.", Modifier.padding(12.dp))
        }
    }
    chosen?.let { a ->
        if (Offline.tooBig(a)) AlertDialog(
            onDismissRequest = { chosen = null }, title = { Text("Oblast je příliš velká") },
            text = { Text(Offline.sizeText(a) + ". Vyber menší výřez.") },
            confirmButton = { TextButton(onClick = { chosen = null; Offline.selecting.value = true }) { Text("Vybrat znovu") } },
        ) else Confirm("Stáhnout mapu?", Offline.sizeText(a) + ". Aplikaci nech během stahování otevřenou.", "Stáhnout", { chosen = null }) {
            Offline.start(context, a, "Výřez ${date(System.currentTimeMillis(), "d. M. H:mm")}")
        }
    }
    pressed?.let { (lat, lon, name) ->
        AlertDialog(
            onDismissRequest = { pressed = null }, title = { Text(name.ifEmpty { "Vybrané místo" }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val label = name.ifEmpty { "Vybrané místo" }
                    if (stops.isNotEmpty()) Button(onClick = { Navigation.addStop(context, Pos(lat, lon), label); pressed = null },
                        Modifier.fillMaxWidth()) { Text("Přidat jako zastávku") }
                    Button(onClick = { Navigation.to(context, lat, lon, label); pressed = null },
                        Modifier.fillMaxWidth()) { Text(if (stops.isEmpty()) "Navigovat sem" else "Nová trasa sem") }
                    if (inGroup) OutlinedButton(onClick = { newPin = pressed; pressed = null }, Modifier.fillMaxWidth()) { Text("Připnout špendlík") }
                }
            },
            confirmButton = { TextButton(onClick = { pressed = null }) { Text("Zrušit") } },
        )
    }
    if (routes) RoutesDialog { routes = false }
    newPin?.let { NewPin(it.first, it.second, it.third) { newPin = null } }
}

@Composable
private fun DayDetail(id: Long, back: () -> Unit) {
    val context = LocalContext.current
    val points = remember(id) { Store.load(context, id) }
    val stats = remember(id) { Analyzer.stats(points) }
    var page by remember { mutableIntStateOf(0) }
    var index by remember { mutableIntStateOf(-1) }
    var metric by remember { mutableStateOf(Metric.SPEED) }
    var byDistance by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var move by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val title = date(id, "EEEE d. M. yyyy")
    val summary = listOf("Sjezdy" to "${stats.runs}", "Nalyžováno" to km(stats.skiM),
        "Max. rychlost" to "${num(stats.maxKmh)} km/h", "Výškové metry" to "${num(stats.dropM)} m")
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = back) { Text("‹ Zpět") }
            Box {
                TextButton(onClick = { menu = true }) { Text("Možnosti") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Přesunout do složky") }, { menu = false; move = true })
                    DropdownMenuItem({ Text("Sdílet obrázek") }, { menu = false; shareImage(context, title, summary, points) })
                    if (Group.code.value.isNotEmpty()) DropdownMenuItem({ Text("Poslat do chatu skupiny") }, {
                        menu = false; Group.send("$title: " + summary.joinToString { "${it.first} ${it.second}" })
                    })
                    DropdownMenuItem({ Text("Export GPX") }, { menu = false; exportGpx(context, id, Store.raw(context, id)) })
                    DropdownMenuItem({ Text("Smazat") }, { menu = false; confirm = true })
                }
            }
        }
        Text(title, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        TabRow(selectedTabIndex = page) {
            listOf("Mapa a graf", "Statistiky").forEachIndexed { i, n -> Tab(page == i, { page = i }, text = { Text(n) }) }
        }
        if (page == 1) Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { StatGrid(stats) }
        else {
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

@Composable
private fun SettingsTab(openMaps: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Store.mode(context)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Vzhled aplikace", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Podle telefonu", "Světlý", "Tmavý").forEachIndexed { i, label ->
                FilterChip(Look.mode(context) == i, { Look.set(context, i) }, { Text(label) })
            }
        }
        Spacer(Modifier.height(24.dp))
        Text("Jak často zjišťovat polohu", fontWeight = FontWeight.Bold)
        GpsMode.entries.forEach { m ->
            Row(Modifier.fillMaxWidth().clickable { mode = m; Store.setMode(context, m) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == m, onClick = { mode = m; Store.setMode(context, m) })
                Text(m.label)
            }
        }
        Text("Změna se projeví od dalšího spuštění lyžování.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(24.dp))
        Text("Odhad času v navigaci", fontWeight = FontWeight.Bold)
        var speed by remember { mutableStateOf(Navigation.setting(context).toFloat()) }
        var useMine by remember { mutableStateOf(Navigation.useMine(context)) }
        val average = remember { Navigation.myAverage(context) }
        Option("Počítat s mou průměrnou rychlostí", useMine) { useMine = it; Navigation.setUseMine(context, it) }
        Text(if (average == null) "Zatím nemám žádné uložené jízdy, použije se rychlost níže." else "Tvůj průměr při sjezdu: $average km/h",
            style = MaterialTheme.typography.bodySmall)
        if (!useMine || average == null) {
            Text("Rychlost sjezdu: ${speed.toInt()} km/h")
            Slider(speed, { speed = it }, valueRange = 8f..50f, onValueChangeFinished = { Navigation.setSpeed(context, speed.toInt()) })
        }
        Spacer(Modifier.height(24.dp))
        Text("Mapa bez internetu", fontWeight = FontWeight.Bold)
        Button(onClick = openMaps) { Text("Stahování a správa map") }
        Spacer(Modifier.height(24.dp))
        var notify by remember { mutableStateOf(Group.notify) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Oznámení ze skupiny", fontWeight = FontWeight.Bold)
                Text("SOS chodí i při vypnutém přepínači.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(notify, { notify = it; Group.notify = it })
        }
        Option("Oznámení z chatu a špendlíků ze všech skupin", Group.notifyAll) { Group.notifyAll = it }
        Option("Oznámení i bez lyžování a sdílení polohy", Group.background) { Group.background = it; ListenService.sync(context) }
        Text("Aplikace pak běží na pozadí a v liště má trvalé tiché oznámení.", style = MaterialTheme.typography.bodySmall)
        Option("Moji polohu vidí všechny moje skupiny", Group.shareAll) { Group.shareAll = it }
        Option("SOS posílat do všech skupin", Group.sosAll) { Group.sosAll = it }
        Option("Nové špendlíky zobrazit všem skupinám", Group.pinsAll) { Group.pinsAll = it }
        Spacer(Modifier.height(24.dp))
        Text("Baterie", fontWeight = FontWeight.Bold)
        Text("Aby telefon záznam neukončil, otevři informace o aplikaci a u baterie zvol „Neomezeno“.")
        OutlinedButton(onClick = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }) { Text("Otevřít informace o aplikaci") }
        Spacer(Modifier.height(24.dp))
        Text("Mapa: © OpenStreetMap, OpenFreeMap", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { Update.check(context, true) }) { Text("Zkontrolovat aktualizace") }
        if (Update.message.value.isNotEmpty() && !Update.show.value) Text(Update.message.value)
        val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        Text("Verze aplikace: $version", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Option(text: String, initial: Boolean, change: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f))
        Switch(on, { on = it; change(it) })
    }
}
