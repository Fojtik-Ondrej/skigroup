package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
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
    fun send(lat: Double?, lon: Double?) =
        Group.send("Potřebuju pomoc! " + if (lat == null) "(polohu se nepodařilo zjistit)" else "Jsem tady.", true, lat, lon)
    val last = Live.last.value?.takeIf { System.currentTimeMillis() - it.t < 60_000 }
    if (last != null) send(last.lat, last.lon)
    else if (hasLocation(c)) LocationServices.getFusedLocationProviderClient(c)
        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
        .addOnSuccessListener { send(it?.latitude, it?.longitude) }
        .addOnFailureListener { send(null, null) }
    else send(null, null)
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
    if (Group.code.value.isEmpty()) JoinGroup() else {
        var page by remember { mutableIntStateOf(0) }
        Column(Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = page) {
                listOf("Lidé", "Chat", "Špendlíky").forEachIndexed { i, n -> Tab(page == i, { page = i }, text = { Text(n) }) }
            }
            if (!Group.connected.value) Text("Bez připojení, zprávy se odešlou později.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error)
            if (Group.error.value.isNotEmpty()) Text(Group.error.value, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error)
            when (page) {
                0 -> People(showOnMap)
                1 -> Chat(showOnMap)
                else -> Pins(showOnMap)
            }
        }
    }
}

@Composable
private fun JoinGroup() {
    var nick by remember { mutableStateOf(Group.nick) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Lyžařská skupina", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        OutlinedTextField(nick, { nick = it }, label = { Text("Přezdívka") }, singleLine = true, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { code = it.uppercase().take(6) }, label = { Text("Kód skupiny od kamaráda") }, singleLine = true, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth())
        Button(onClick = { message = "Připojuji…"; Group.join(nick, code, false) { message = it.orEmpty() } }, Modifier.fillMaxWidth()) { Text("Připojit se") }
        OutlinedButton(onClick = { message = "Zakládám…"; Group.join(nick, Group.newCode(), true) { message = it.orEmpty() } }, Modifier.fillMaxWidth()) { Text("Založit novou skupinu") }
        Text(message)
    }
}

@Composable
private fun People(showOnMap: (String) -> Unit) {
    val c = LocalContext.current
    val t = now()
    var share by remember(Live.recording.value) { mutableStateOf(Group.sharing) }
    var confirmSos by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val me = Live.last.value
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Kód skupiny: ${Group.code.value}", fontWeight = FontWeight.Bold)
                    Text("Sdílet moji polohu")
                }
                Switch(share, { on ->
                    if (!on || hasLocation(c)) { share = on; Group.sharing = on; service(c, RecorderService.REFRESH) }
                })
            }
            if (!hasLocation(c)) Text("Nejdřív povol polohu tlačítkem Začít lyžovat.")
            OutlinedButton(onClick = { shareText(c, "Přidej se do mé skupiny v aplikaci Skigroup. Kód: ${Group.code.value}\nhttps://github.com/Fojtik-Ondrej/skigroup/releases/latest") }) { Text("Pozvat do skupiny") }
            Button(onClick = { confirmSos = true }, Modifier.fillMaxWidth().height(64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("SOS – potřebuju pomoc") }
        }
        items(Group.members.value) { m ->
            ElevatedCard(Modifier.fillMaxWidth().clickable { if (m.lat != null) showOnMap(m.uid) }) {
                Column(Modifier.padding(14.dp)) {
                    Text(m.name + if (m.uid == Group.uid) " (já)" else "", fontWeight = FontWeight.Bold)
                    if (m.lat == null || m.lon == null) Text("Nesdílí polohu")
                    else {
                        Text("Poloha ${ago(m.t, t)}" + (if (m.battery >= 0) "  •  baterie ${m.battery} %" else "") + "  •  ${m.kmh.toInt()} km/h")
                        if (me != null && m.uid != Group.uid) Text(distanceText(me, m.lat, m.lon) + "  •  klepnutím ukážeš cestu na mapě")
                        if (t - m.t < 3 * 60_000 && t - m.movedAt > 10 * 60_000)
                            Text("Nehýbe se už ${(t - m.movedAt) / 60_000} min", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        item { TextButton(onClick = { confirmLeave = true }) { Text("Opustit skupinu") } }
    }
    if (confirmSos) Confirm("Poslat SOS celé skupině?", "Odešle se tvoje poloha. V ohrožení života volej 112.", "Poslat SOS",
        { confirmSos = false }) { sendSos(c); share = true }
    if (confirmLeave) Confirm("Opustit skupinu?", "Vrátit se můžeš pomocí kódu.", "Opustit", { confirmLeave = false }) {
        Group.leave(); service(c, RecorderService.REFRESH)
    }
}

@Composable
fun Confirm(title: String, text: String, yes: String, close: () -> Unit, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = close, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = { close(); action() }) { Text(yes) } },
        dismissButton = { TextButton(onClick = close) { Text("Zrušit") } },
    )
}

@Composable
private fun Chat(showOnMap: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val list = Group.chat.value
    val state = rememberLazyListState()
    LaunchedEffect(list.size) { if (list.isNotEmpty()) state.scrollToItem(list.size - 1) }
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
                    Surface(
                        modifier = Modifier.widthIn(max = 300.dp).clickable { if (m.sos && m.lat != null) showOnMap(m.uid) },
                        shape = RoundedCornerShape(20.dp, 20.dp, if (mine) 4.dp else 20.dp, if (mine) 20.dp else 4.dp),
                        color = when {
                            m.sos -> MaterialTheme.colorScheme.errorContainer
                            mine -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shadowElevation = 1.dp,
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text((if (mine) "" else "${m.name}  •  ") + date(m.t, "d. M. H:mm"), style = MaterialTheme.typography.labelSmall)
                            Text((if (m.sos) "🆘 " else "") + m.text)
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
    if (Group.pins.value.isEmpty()) Text("Špendlík přidáš dlouhým podržením prstu na mapě.", Modifier.padding(16.dp))
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(Group.pins.value.reversed(), key = { it.id }) { p ->
            ElevatedCard(Modifier.fillMaxWidth().clickable { showOnMap(p.id) }) { PinBody(p) }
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
        TextButton(onClick = { Group.removePin(p.id) }) { Text("Odstranit") }
    }
}

@Composable
fun NewPin(lat: Double, lon: Double, place: String, close: () -> Unit) {
    var title by remember { mutableStateOf(place) }
    var note by remember { mutableStateOf("") }
    var poll by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Nový špendlík") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Název") }, singleLine = true)
                OutlinedTextField(note, { note = it }, label = { Text("Poznámka, např. oběd 12:30") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(poll, { poll = it }); Text("Anketa Přijdu / Nepřijdu")
                }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = { Group.addPin(title, note, lat, lon, poll); close() }) { Text("Připnout") } },
        dismissButton = { TextButton(onClick = close) { Text("Zrušit") } },
    )
}
