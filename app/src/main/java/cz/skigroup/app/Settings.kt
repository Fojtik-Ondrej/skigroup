package cz.skigroup.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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

@Composable
fun SettingsTab(openMaps: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        BlueHeader {
            Text("Nastavení", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Verze $version", style = MaterialTheme.typography.bodySmall, color = HEADER_SOFT)
        }
        SectionCard("Vzhled") {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Podle telefonu", "Světlý", "Tmavý").forEachIndexed { i, label ->
                    FilterChip(Look.mode(context) == i, { Look.set(context, i) }, { Text(label) })
                }
            }
        }
        SectionCard("Záznam lyžování") {
            var mode by remember { mutableStateOf(Store.mode(context)) }
            var menu by remember { mutableStateOf(false) }
            SettingRow("Zjišťování polohy", "Změna platí od dalšího spuštění lyžování.", { menu = true }) {
                Box {
                    Text("${mode.label} ▾", color = MaterialTheme.colorScheme.primary)
                    DropdownMenu(menu, { menu = false }) {
                        GpsMode.entries.forEach { m ->
                            DropdownMenuItem({ Text(m.label) }, { mode = m; Store.setMode(context, m); menu = false })
                        }
                    }
                }
            }
            SettingRow("Baterie", "Aby telefon záznam neukončil, zvol u baterie „Neomezeno“.", {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            })
        }
        SectionCard("Skupina a oznámení") {
            var more by remember { mutableStateOf(false) }
            Toggle("Oznámení ze skupiny", "SOS chodí i při vypnutém přepínači.", Group.notify) { Group.notify = it }
            Toggle("Oznámení i bez lyžování", "V liště pak zůstává trvalé tiché oznámení.", Group.background) {
                Group.background = it; ListenService.sync(context)
            }
            SettingRow("Sdílení, SOS a špendlíky", "Všechny skupiny, nebo jen aktivní", { more = !more }) {
                Text(if (more) "▴" else "▾")
            }
            if (more) {
                Toggle("Oznámení z chatu a špendlíků ze všech skupin", "", Group.notifyAll) { Group.notifyAll = it }
                Toggle("Moji polohu vidí všechny moje skupiny", "", Group.shareAll) { Group.shareAll = it }
                Toggle("SOS posílat do všech skupin", "", Group.sosAll) { Group.sosAll = it }
                Toggle("Nové špendlíky zobrazit všem skupinám", "", Group.pinsAll) { Group.pinsAll = it }
            }
        }
        SectionCard("Mapy a navigace") {
            var open by remember { mutableStateOf(false) }
            var speed by remember { mutableFloatStateOf(Navigation.setting(context).toFloat()) }
            var useMine by remember { mutableStateOf(Navigation.useMine(context)) }
            val average = remember { Navigation.myAverage(context) }
            SettingRow("Mapy bez internetu", "Stahování a správa oblastí", openMaps)
            SettingRow("Rychlost pro odhad času",
                if (useMine && average != null) "Můj průměr: $average km/h" else "${speed.toInt()} km/h", { open = !open }) {
                Text(if (open) "▴" else "▾")
            }
            if (open) {
                Toggle("Počítat s mou průměrnou rychlostí",
                    if (average == null) "Zatím nemám žádné uložené jízdy." else "Tvůj průměr při sjezdu: $average km/h", useMine) {
                    useMine = it; Navigation.setUseMine(context, it)
                }
                if (!useMine || average == null) Slider(speed, { speed = it }, valueRange = 8f..50f,
                    onValueChangeFinished = { Navigation.setSpeed(context, speed.toInt()) })
            }
        }
        SectionCard("Aplikace") {
            SettingRow("Zkontrolovat aktualizace", if (Update.show.value) "" else Update.message.value, { Update.check(context, true) })
            Text("Mapa: © OpenStreetMap, OpenFreeMap", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Toggle(text: String, sub: String, initial: Boolean, change: (Boolean) -> Unit) {
    var on by remember { mutableStateOf(initial) }
    // Přepínač řízený zvenku (rychlost) i vlastním stavem.
    LaunchedEffect(initial) { on = initial }
    SettingRow(text, sub) { Switch(on, { on = it; change(it) }) }
}
