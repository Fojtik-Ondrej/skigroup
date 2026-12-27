package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.delay
import kotlin.math.*

fun service(c: Context, action: String) {
    c.startForegroundService(Intent(c, RecorderService::class.java).setAction(action))
}

@SuppressLint("MissingPermission")
fun sendSos(c: Context) {
    val started = Group.startSos()
    fun send(lat: Double?, lon: Double?, alt: Double?, acc: Double?) {
        val text = if (lat == null || lon == null) "Potřebuju pomoc!\n(polohu se nepodařilo zjistit)" else {
            val gps = String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon)
            "Potřebuju pomoc!\nGPS: $gps" +
                (if (alt != null && acc != null) "\nVýška ${alt.roundToInt()} m, přesnost ±${acc.roundToInt()} m" else "") +
                "\nhttps://maps.google.com/?q=" + gps.replace(" ", "")
        }
        Group.sos(started, text, lat, lon)
    }
    val last = Live.last.value?.takeIf { System.currentTimeMillis() - it.t < 60_000 }
    if (last != null) send(last.lat, last.lon, last.alt, last.acc)
    else if (hasLocation(c)) LocationServices.getFusedLocationProviderClient(c)
        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
        .addOnSuccessListener { send(it?.latitude, it?.longitude, it?.altitude, it?.accuracy?.toDouble()) }
        .addOnFailureListener { send(null, null, null, null) }
    else send(null, null, null, null)
    if (hasLocation(c)) { Group.sharing = true; service(c, RecorderService.REFRESH) }
}

fun distanceText(from: Pt, lat: Double, lon: Double): String {
    val to = from.copy(lat = lat, lon = lon)
    val d = Analyzer.distance(from, to)
    val angle = Math.toDegrees(atan2((lon - from.lon) * cos(Math.toRadians(from.lat)), lat - from.lat))
    val dir = listOf("sever", "severovýchod", "východ", "jihovýchod", "jih", "jihozápad", "západ", "severozápad")[((angle + 360 + 22.5) % 360 / 45).toInt()]
    return (if (d < 1000) "${d.roundToInt()} m" else km(d)) + " na $dir"
}

fun ago(t: Long, now: Long): String {
    val min = (now - t) / 60_000
    return when { min < 1 -> "právě teď"; min < 60 -> "před $min min"; else -> "před ${min / 60} h" }
}

@Composable
fun now(): Long {
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); t = System.currentTimeMillis() } }
    return t
}

@Composable
fun GroupScreen(showOnMap: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    if (Group.code.value.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Lyžařská skupina", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Založ vlastní skupinu, nebo se připoj kódem od kamaráda.")
            Button(onClick = { adding = true }, Modifier.fillMaxWidth().height(56.dp)) { Text("Přidat skupinu") }
        }
    } else {
        var page by Nav.page
        val code = Group.code.value
        Column(Modifier.fillMaxSize()) {
            GroupHeader { adding = true }
            TabRow(selectedTabIndex = page) {
                val unread = listOf(false, Group.unreadChat(code) > 0, Group.unreadPins(code) > 0)
                listOf("Lidé", "Chat", "Špendlíky").forEachIndexed { i, n ->
                    Tab(page == i, { page = i }, text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n)
                            if (unread[i]) { Spacer(Modifier.width(6.dp)); Dot() }
                        }
                    })
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp).background(Color(Group.color(code))))
            if (!Group.connected.value) Text("Bez připojení, zprávy se odešlou později.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error)
            if (Group.error.value.isNotEmpty()) Text(Group.error.value, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error)
            key(code) {
                when (page) {
                    0 -> People(showOnMap) { adding = true }
                    1 -> Chat(showOnMap)
                    else -> Pins(showOnMap)
                }
            }
        }
    }
    if (adding) AddGroupDialog { adding = false }
}

/** Jeden člen skupiny: kolečko s iniciálou, stav a vzdálenost. */
@Composable
private fun Person(m: Member, me: Pt?, t: Long, showOnMap: (String) -> Unit) {
    val mine = m.uid == Group.uid
    val shares = m.lat != null && m.lon != null
    val color = when {
        mine -> MaterialTheme.colorScheme.primary
        !shares -> Color(0xFF647893)
        else -> Color(GROUP_COLORS[(m.uid.hashCode() and Int.MAX_VALUE) % GROUP_COLORS.size])
    }
    SectionCard(modifier = if (shares) Modifier.clickable { showOnMap(m.uid) } else Modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(color), Alignment.Center) {
                Text(m.name.take(1).uppercase(), color = if (mine) MaterialTheme.colorScheme.onPrimary else Color.White,
                    fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleMedium)
            }
            Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
                Text(m.name + if (mine) " (já)" else "", fontWeight = FontWeight.Bold)
                val small = MaterialTheme.typography.bodySmall
                if (!shares) Text("nesdílí polohu", style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Row {
                    Text(ago(m.t, t), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.battery >= 0) Text("  •  baterie ${m.battery} %", style = small,
                        color = if (m.battery < 20) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (shares && t - m.t < 3 * 60_000 && t - m.movedAt > 10 * 60_000)
                    Text("Nehýbe se už ${(t - m.movedAt) / 60_000} min", style = small, color = MaterialTheme.colorScheme.error)
            }
            if (shares && !mine) Column(horizontalAlignment = Alignment.End) {
                val where = me?.let { distanceText(it, m.lat!!, m.lon!!) }
                if (where != null) Text(where.substringBefore(" na "), fontWeight = FontWeight.Bold)
                Text((where?.substringAfter(" na ") ?: "na mapě") + " ›", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun People(showOnMap: (String) -> Unit, addGroup: () -> Unit) {
    var settings by remember { mutableStateOf(false) }
    val c = LocalContext.current
    val t = now()
    var share by remember(Live.recording.value) { mutableStateOf(Group.sharing) }
    var confirmSos by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val me = Live.last.value
    val withGps = rememberWithGps {}
    val collator = remember { java.text.Collator.getInstance(java.util.Locale("cs")) }
    val people = Group.members.value.sortedWith { x, y ->
        if (x.uid == Group.uid) -1 else if (y.uid == Group.uid) 1 else collator.compare(x.name, y.name)
    }
    var manage by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp)) {
        item {
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { confirmSos = true }, Modifier.weight(1f).height(60.dp), shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC4162F), contentColor = Color.White)) {
                        Text("SOS", fontWeight = FontWeight.Black, style = MaterialTheme.typography.titleLarge)
                    }
                    if (Group.sosAt.value == 0L) RescueButton(Modifier.weight(1f), "Horská služba")
                }
                SosBanner()
            }
        }
        item {
            SectionCard("Moje poloha") {
                SettingRow("Sdílet moji polohu", if (share) "Parta tě vidí na mapě" else "Parta tě teď nevidí") {
                    Switch(share, { on ->
                        fun apply() { share = on; Group.sharing = on; service(c, RecorderService.REFRESH) }
                        if (!on) apply() else if (hasLocation(c)) withGps { apply() }
                    })
                }
                if (!hasLocation(c)) Text("Nejdřív povol polohu tlačítkem Začít lyžovat.", style = MaterialTheme.typography.bodySmall)
            }
        }
        items(people, key = { it.uid }) { m -> Person(m, me, t, showOnMap) }
        item {
            SectionCard {
                SettingRow("Správa skupiny", "Název a barva, další skupina, opustit", { manage = !manage }) {
                    Text(if (manage) "▴" else "▾")
                }
                if (manage) {
                    SettingRow("Název a barva skupiny", onClick = { settings = true })
                    SettingRow("Vytvořit nebo přidat další skupinu", onClick = addGroup)
                    TextButton(onClick = { confirmLeave = true }, Modifier.fillMaxWidth()) {
                        Text("Opustit aktuální skupinu", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (confirmSos) Confirm("Poslat SOS celé skupině?", "Odešle se tvoje poloha. V ohrožení života volej 112.", "Poslat SOS",
        { confirmSos = false }) { sendSos(c); if (hasLocation(c)) share = true }
    if (confirmLeave) Confirm("Opustit skupinu?", "Vrátit se můžeš pomocí kódu.", "Opustit", { confirmLeave = false }) {
        Group.leave(Group.code.value); service(c, RecorderService.REFRESH)
    }
    if (settings) GroupSettingsDialog { settings = false }
}

@Composable
fun Confirm(title: String, text: String, yes: String, close: () -> Unit, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { close(); action() }) { Text(yes) } },
        dismissButton = { TextButton(onClick = close) { Text("Zrušit") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Chat(showOnMap: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val list = Group.chat.value
    val state = rememberLazyListState()
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(list.size, keyboard) { if (list.isNotEmpty()) state.scrollToItem(list.size - 1); Group.readChat() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.align(Alignment.End)) {
            TextButton(onClick = { menu = true }) { Text("Mazání zpráv") }
            DropdownMenu(menu, { menu = false }) {
                listOf(0 to "Jen ručně", 1 to "Po 1 dni", 3 to "Po 3 dnech", 7 to "Po týdnu").forEach { (d, n) ->
                    DropdownMenuItem({ Text((if (Group.keepDays.value == d) "✓ " else "") + n) }, { Group.setKeepDays(d); menu = false })
                }
                DropdownMenuItem({ Text("Smazat celý chat") }, { menu = false; confirm = true })
            }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp), state, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(list, key = { it.id }) { m ->
                val mine = m.uid == Group.uid
                Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                    var options by remember { mutableStateOf(false) }
                    DropdownMenu(options, { options = false }) {
                        DropdownMenuItem({ Text("Kopírovat text") }, { clipboard.setText(AnnotatedString(m.text)); options = false })
                        if (m.lat != null && m.lon != null) DropdownMenuItem({ Text("Kopírovat souřadnice") }, {
                            clipboard.setText(AnnotatedString(String.format(java.util.Locale.US, "%.5f, %.5f", m.lat, m.lon))); options = false
                        })
                        if (mine) DropdownMenuItem({ Text("Smazat") }, { Group.deleteMessage(m.id); options = false })
                    }
                    Surface(
                        modifier = Modifier.widthIn(max = 300.dp).combinedClickable(onLongClick = { options = true }) {
                            if (m.sos && m.lat != null) showOnMap("sos:${m.id}")
                            else if (m.pin.isNotEmpty() || m.text.startsWith("📍")) { Nav.pin.value = m.pin; Nav.page.value = 2 }
                        },
                        shape = RoundedCornerShape(20.dp, 20.dp, if (mine) 4.dp else 20.dp, if (mine) 20.dp else 4.dp),
                        color = when {
                            m.sos -> MaterialTheme.colorScheme.errorContainer
                            mine -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shadowElevation = 1.dp,
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            if (!mine) Text(m.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary)
                            Text(linked((if (m.sos) "🆘 " else "") + m.text, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.bodyLarge)
                            if (m.pin.isNotEmpty()) Text("Otevřít špendlík ›", color = MaterialTheme.colorScheme.secondary,
                                style = MaterialTheme.typography.labelLarge)
                            Text(date(m.t, "d. M. H:mm"), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Napiš zprávu…") },
                shape = RoundedCornerShape(28.dp), maxLines = 4)
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { Group.send(text); text = "" }, Modifier.size(52.dp)) { Text("➤") }
        }
    }
    if (confirm) Confirm("Smazat celý chat?", "Smaže se všem a nejde to vrátit.", "Smazat", { confirm = false }) { Group.clearChat() }
}

@Composable
private fun Pins(showOnMap: (String) -> Unit) {
    val list = Group.pins.value.reversed()
    val state = rememberLazyListState()
    val wanted = Nav.pin.value
    LaunchedEffect(list.size) { Group.readPins() }
    LaunchedEffect(wanted, list.size) {
        val i = list.indexOfFirst { it.id == wanted }
        if (i >= 0) state.animateScrollToItem(i)
    }
    if (list.isEmpty()) Text("Špendlík přidáš dlouhým podržením prstu na mapě.", Modifier.padding(16.dp))
    else if (!wanted.isNullOrEmpty() && list.none { it.id == wanted }) Text("Tento špendlík už byl odstraněn.", Modifier.padding(12.dp))
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { it.id }) { p ->
            ElevatedCard(Modifier.fillMaxWidth().clickable { showOnMap(p.id) },
                colors = if (p.id == wanted) CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                else CardDefaults.elevatedCardColors()) { PinBody(p) }
        }
    }
}

@Composable
fun PinBody(p: MapPin) {
    val names = Group.members.value.associate { it.uid to it.name }
    Column(Modifier.padding(14.dp)) {
        Text("📍 ${p.title}", fontWeight = FontWeight.Bold)
        if (p.note.isNotBlank()) Text(p.note)
        Text("${p.name}, ${date(p.t, "d. M. H:mm")}", style = MaterialTheme.typography.labelSmall)
        if (p.poll) {
            listOf(true to "Přijdou", false to "Nepřijdou").forEach { (yes, label) ->
                val who = p.votes.filterValues { it == yes }.keys.map { names[it] ?: "?" }
                if (who.isNotEmpty()) Text("$label (${who.size}): ${who.joinToString()}")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(p.votes[Group.uid] == true, { Group.vote(p.id, true) }, { Text("Přijdu") })
                FilterChip(p.votes[Group.uid] == false, { Group.vote(p.id, false) }, { Text("Nepřijdu") })
            }
        }
        TextButton(onClick = { Group.removePin(p) }) { Text("Odstranit") }
    }
}

@Composable
fun NewPin(lat: Double, lon: Double, place: String, close: () -> Unit) {
    var title by remember { mutableStateOf(place) }
    var note by remember { mutableStateOf("") }
    var poll by remember { mutableStateOf(true) }
    var everywhere by remember { mutableStateOf(Group.pinsAll) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Nový špendlík") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Název") }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("Poznámka, např. oběd 12:30") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(poll, { poll = it }); Text("Anketa Přijdu / Nepřijdu")
                }
                if (Group.feeds.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(everywhere, { everywhere = it })
                    Spacer(Modifier.width(12.dp))
                    Text("Zobrazit všem skupinám", Modifier.weight(1f))
                }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { Group.addPin(title, note, lat, lon, poll, everywhere); close() }) { Text("Připnout") } },
        dismissButton = { TextButton(onClick = close) { Text("Zrušit") } },
    )
}
