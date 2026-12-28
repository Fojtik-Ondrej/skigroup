package cz.skigroup.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Bod v mapě, na který se dá klepnout. */
data class Poi(val name: String, val kind: String, val lat: Double, val lon: Double)

/** Český název druhu místa podle značek z mapy. */
fun poiKind(type: String, group: String): String = KINDS[type] ?: KINDS[group] ?: "Místo"

private val KINDS = mapOf(
    "restaurant" to "Restaurace", "fast_food" to "Rychlé občerstvení", "cafe" to "Kavárna", "bar" to "Bar", "pub" to "Hospoda",
    "beer" to "Hospoda", "ice_cream" to "Zmrzlina", "bakery" to "Pekárna", "supermarket" to "Supermarket", "convenience" to "Potraviny",
    "grocery" to "Potraviny", "shop" to "Obchod", "sports" to "Sportovní obchod", "ski" to "Lyžařské potřeby",
    "ski_rental" to "Půjčovna lyží", "ski_school" to "Lyžařská škola", "lodging" to "Ubytování", "hotel" to "Hotel",
    "guest_house" to "Penzion", "hostel" to "Hostel", "chalet" to "Chata", "alpine_hut" to "Horská chata", "parking" to "Parkoviště",
    "toilets" to "Toalety", "hospital" to "Nemocnice", "clinic" to "Poliklinika", "doctors" to "Lékař", "pharmacy" to "Lékárna",
    "first_aid" to "První pomoc", "fuel" to "Čerpací stanice", "atm" to "Bankomat", "bank" to "Banka", "bus" to "Zastávka autobusu",
    "bus_stop" to "Zastávka autobusu", "railway" to "Nádraží", "attraction" to "Zajímavost", "information" to "Informace",
    "viewpoint" to "Vyhlídka", "place_of_worship" to "Kostel", "school" to "Škola",
)

/** Otevírací doba v zápisu OpenStreetMap přepsaná do češtiny. */
fun openingHours(raw: String): String {
    if (raw.trim() == "24/7") return "nepřetržitě"
    var text = raw
    listOf("Mo" to "Po", "Tu" to "Út", "We" to "St", "Th" to "Čt", "Fr" to "Pá", "Sa" to "So", "Su" to "Ne",
        "PH" to "svátky", "off" to "zavřeno", "closed" to "zavřeno").forEach { (from, to) ->
        text = text.replace(Regex("\\b$from\\b"), to)
    }
    return text.split(";").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}

private class Details(val hours: String, val phone: String, val web: String, val address: String)

/** Najde místo v OpenStreetMap podle jména a polohy. Volat mimo hlavní vlákno; chybu vyhodí. */
private fun details(p: Poi): Details {
    val name = p.name.replace("\\", "\\\\").replace("\"", "\\\"")
    val query = String.format(Locale.US, "[out:json][timeout:15];nwr(around:60,%.6f,%.6f)", p.lat, p.lon) +
        "[\"name\"=\"$name\"];out tags 5;"
    var last: Exception? = null
    for (server in listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")) {
        try {
            val con = URL(server).openConnection() as HttpURLConnection
            con.requestMethod = "POST"
            con.doOutput = true
            con.connectTimeout = 7_000
            con.readTimeout = 20_000
            con.setRequestProperty("User-Agent", "Skigroup/0.1 (+https://github.com/Fojtik-Ondrej/skigroup)")
            con.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            val answer = JSONObject(con.inputStream.bufferedReader().readText())
            check(!answer.optString("remark").contains("error", true))
            val found = answer.getJSONArray("elements")
            val tags = (0 until found.length()).mapNotNull { found.getJSONObject(it).optJSONObject("tags") }
            fun first(vararg keys: String) = keys.firstNotNullOfOrNull { k -> tags.firstOrNull { it.has(k) }?.getString(k) }.orEmpty()
            val street = listOf(first("addr:street", "addr:place"), first("addr:housenumber")).filter { it.isNotEmpty() }.joinToString(" ")
            return Details(first("opening_hours"), first("phone", "contact:phone"), first("website", "contact:website"),
                listOf(street, first("addr:city")).filter { it.isNotEmpty() }.joinToString(", "))
        } catch (e: Exception) {
            last = e
        }
    }
    throw last!!
}

private fun open(c: Context, action: String, uri: String) {
    runCatching { c.startActivity(Intent(action, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Karta místa po klepnutí do mapy: podrobnosti a co s místem udělat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PoiSheet(p: Poi, stops: Boolean, pin: (() -> Unit)?, close: () -> Unit) {
    val context = LocalContext.current
    var found by remember(p) { mutableStateOf<Details?>(null) }
    var failed by remember(p) { mutableStateOf(false) }
    LaunchedEffect(p) {
        Thread {
            val result = runCatching { details(p) }
            Handler(Looper.getMainLooper()).post { found = result.getOrNull(); failed = result.isFailure }
        }.start()
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(p.kind, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
            val d = found
            if (d == null) Text(if (failed) "Podrobnosti se nepodařilo načíst (chybí internet?)." else "Načítám podrobnosti…",
                style = MaterialTheme.typography.bodySmall)
            else {
                if (d.hours.isNotEmpty()) Text("🕒 " + openingHours(d.hours))
                if (d.address.isNotEmpty()) Text("📍 " + d.address)
                if (d.phone.isNotEmpty()) Text("📞 " + d.phone, Modifier.fillMaxWidth()
                    .clickable { open(context, Intent.ACTION_DIAL, "tel:" + d.phone.substringBefore(";").trim()) }.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.primary)
                if (d.web.startsWith("http") || d.web.startsWith("www.")) Text("🌐 " + d.web, Modifier.fillMaxWidth()
                    .clickable { open(context, Intent.ACTION_VIEW, if (d.web.startsWith("http")) d.web else "https://" + d.web) }
                    .padding(vertical = 4.dp), color = MaterialTheme.colorScheme.primary, maxLines = 1)
                if (listOf(d.hours, d.address, d.phone, d.web).all { it.isEmpty() })
                    Text("OpenStreetMap u tohoto místa další údaje nemá.", style = MaterialTheme.typography.bodySmall)
            }
            if (pin != null) Button(onClick = { close(); pin() }, Modifier.fillMaxWidth()) { Text("📍 Připnout pro skupinu") }
            FilledTonalButton(onClick = {
                if (stops) Navigation.addStop(context, Pos(p.lat, p.lon), p.name) else Navigation.to(context, p.lat, p.lon, p.name)
                close()
            }, Modifier.fillMaxWidth()) { Text(if (stops) "Přidat jako zastávku" else "Navigovat sem") }
            OutlinedButton(onClick = {
                open(context, Intent.ACTION_VIEW, String.format(Locale.US,
                    "https://mapy.com/fnc/v1/search?query=%s&mapset=winter&center=%.6f,%.6f&zoom=17", Uri.encode(p.name), p.lon, p.lat))
            }, Modifier.fillMaxWidth()) { Text("Otevřít v Mapy.com") }
        }
    }
}
