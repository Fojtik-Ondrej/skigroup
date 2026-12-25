package cz.skigroup.app

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import org.maplibre.android.offline.OfflineRegion

@Composable
fun OfflineScreen(back: () -> Unit, selectOnMap: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = back) { Text("‹ Zpět") }
        TabRow(selectedTabIndex = page) {
            listOf("Skiareály", "Jinak", "Stažené").forEachIndexed { i, n -> Tab(page == i, { page = i }, text = { Text(n) }) }
        }
        if (Offline.status.value.isNotEmpty()) Text(Offline.status.value, Modifier.padding(12.dp), fontWeight = FontWeight.Bold)
        Offline.retry.value?.let { (area, label) ->
            val context = LocalContext.current
            Button(onClick = { Offline.retry.value = null; Offline.start(context, area, label) },
                Modifier.padding(horizontal = 12.dp)) { Text("Zkusit sjezdovky a vleky znovu") }
        }
        when (page) {
            0 -> Resorts()
            1 -> Other(selectOnMap)
            else -> Downloaded()
        }
    }
}

@Composable
private fun Resorts() {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("skigroup", android.content.Context.MODE_PRIVATE) }
    var country by remember { mutableStateOf(prefs.getString("country", "CZ")!!) }
    var query by remember { mutableStateOf("") }
    var resorts by remember { mutableStateOf<List<Resort>?>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf<Resort?>(null) }
    DisposableEffect(country, attempt) {
        var active = true
        loading = true
        resorts = emptyList()
        loadResorts(c.applicationContext, country) { if (active) { resorts = it; loading = false } }
        onDispose { active = false }
    }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            COUNTRIES.forEach { (iso, name) -> FilterChip(country == iso, { country = iso; prefs.edit().putString("country", iso).apply() }, { Text(name) }) }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Hledat areál") }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
        if (loading) Text("Načítám seznam areálů…", Modifier.padding(12.dp))
        else if (resorts == null) TextButton(onClick = { attempt++ }) { Text("Seznam se nepodařilo načíst. Zkusit znovu") }
        LazyColumn(Modifier.fillMaxSize()) {
            items(searchResorts(resorts.orEmpty(), query)) { r ->
                Text(r.name, Modifier.fillMaxWidth().clickable { chosen = r }.padding(14.dp))
                HorizontalDivider()
            }
        }
    }
    chosen?.let { r ->
        val a = r.area
        AlertDialog(
            onDismissRequest = { chosen = null }, title = { Text(r.name) },
            text = {
                Column {
                    Text("Kolik okolí stáhnout?")
                    listOf(2.0, 5.0, 10.0).forEach { km ->
                        val area = Offline.around(a[0], a[1], a[2], a[3], km)
                        OutlinedButton(enabled = !Offline.tooBig(area), modifier = Modifier.fillMaxWidth(),
                            onClick = { Offline.start(c, area, r.name); chosen = null }) {
                            Text("+ ${km.toInt()} km  •  ${Offline.sizeText(area).removePrefix("Oblast přibližně ")}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chosen = null }) { Text("Zrušit") } },
        )
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun Other(selectOnMap: () -> Unit) {
    val c = LocalContext.current
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Nakreslit na mapě", fontWeight = FontWeight.Bold)
        Button(onClick = selectOnMap, Modifier.fillMaxWidth()) { Text("Vybrat oblast tažením prstu") }
        Spacer(Modifier.height(8.dp))
        Text("Okolí mé polohy", fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(3, 7, 12).forEach { km ->
                OutlinedButton(onClick = {
                    if (!hasLocation(c)) Offline.status.value = "Nejdřív povol polohu tlačítkem Začít lyžovat."
                    else {
                        Offline.status.value = "Zjišťuji polohu…"
                        LocationServices.getFusedLocationProviderClient(c)
                            .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
                            .addOnSuccessListener { l ->
                                if (l == null) Offline.status.value = "Polohu se nepodařilo zjistit."
                                else Offline.start(c, Offline.around(l.latitude, l.longitude, l.latitude, l.longitude, km.toDouble()), "Moje okolí $km km")
                            }
                            .addOnFailureListener { Offline.status.value = "Polohu se nepodařilo zjistit." }
                    }
                }) { Text("$km km") }
            }
        }
    }
}

@Composable
private fun Downloaded() {
    val c = LocalContext.current
    var regions by remember { mutableStateOf<List<Pair<String, OfflineRegion>>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<Pair<String, OfflineRegion>?>(null) }
    LaunchedEffect(reload, Offline.version.value) { Offline.list(c) { regions = it } }
    if (regions.isEmpty()) Text("Zatím nic staženého.", Modifier.padding(16.dp))
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(regions, key = { it.second.id }) { item ->
            var size by remember { mutableStateOf("…") }
            LaunchedEffect(Offline.version.value) { Offline.size(item.second) { size = it } }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(item.first, fontWeight = FontWeight.Bold); Text(size) }
                    TextButton(onClick = { remove = item }) { Text("Smazat") }
                }
            }
        }
    }
    remove?.let { item ->
        Confirm("Smazat mapu ${item.first}?", "Bez internetu ji pak neuvidíš.", "Smazat", { remove = null }) {
            Offline.delete(item.second) { reload++ }
        }
    }
}
