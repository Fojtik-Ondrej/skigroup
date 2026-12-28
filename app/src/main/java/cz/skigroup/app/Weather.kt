package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

private class Hour(val time: String, val temp: Int, val code: Int, val wind: Int)
private class Forecast(val date: String, val code: Int, val max: Int, val min: Int, val snow: Double, val rain: Int,
    val wind: Int, val gusts: Int, val sunrise: String, val sunset: String, val freezing: Int?, val hours: List<Hour>)
private class Weather(val temp: Int, val feels: Int, val wind: Int, val code: Int, val at: Long, val place: String,
    val spot: Spot?, val days: List<Forecast>)
private var cached: Weather? = null

/** Vybrané místo pro počasí; null znamená tam, kde právě jsi. */
private data class Spot(val name: String, val detail: String, val lat: Double, val lon: Double)

private fun prefs(c: Context) = c.getSharedPreferences("weather", Context.MODE_PRIVATE)
private fun chosen(c: Context): Spot? = prefs(c).getString("spot", null)?.let { fromJson(JSONObject(it)) }
private fun recent(c: Context): List<Spot> = JSONArray(prefs(c).getString("recent", "[]")).let { a ->
    (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
}
private fun toJson(s: Spot) = JSONObject().put("name", s.name).put("detail", s.detail).put("lat", s.lat).put("lon", s.lon)
private fun fromJson(o: JSONObject) = Spot(o.getString("name"), o.optString("detail"), o.getDouble("lat"), o.getDouble("lon"))
private fun choose(c: Context, s: Spot?) {
    val places = if (s == null) recent(c) else (listOf(s) + recent(c).filter { it != s }).take(5)
    val a = JSONArray()
    places.forEach { a.put(toJson(it)) }
    prefs(c).edit().putString("spot", s?.let { toJson(it).toString() }).putString("recent", a.toString()).apply()
}

/** Hledání obcí a středisek podle názvu (Open-Meteo). Volat mimo hlavní vlákno. */
private fun search(text: String): List<Spot> {
    val url = "https://geocoding-api.open-meteo.com/v1/search?count=8&language=cs&name=" + URLEncoder.encode(text, "UTF-8")
    val a = JSONObject(URL(url).readText()).optJSONArray("results") ?: return emptyList()
    return (0 until a.length()).map { a.getJSONObject(it) }.map {
        Spot(it.getString("name"), listOf(it.optString("admin1"), it.optString("country")).filter(String::isNotBlank).joinToString(", "),
            it.getDouble("latitude"), it.getDouble("longitude"))
    }
}

private fun describe(code: Int) = when (code) {
    0 -> "☀️" to "Jasno"
    1, 2 -> "⛅" to "Polojasno"
    3 -> "☁️" to "Zataženo"
    45, 48 -> "🌫️" to "Mlha"
    in 51..67, in 80..82 -> "🌧️" to "Déšť"
    in 71..77, 85, 86 -> "🌨️" to "Sněžení"
    else -> "⛈️" to "Bouřky"
}

private fun parse(root: JSONObject, place: String, spot: Spot?): Weather {
    val now = root.getJSONObject("current")
    val daily = root.getJSONObject("daily")
    val hourly = root.getJSONObject("hourly")
    fun JSONObject.num(key: String, i: Int) = getJSONArray(key).optDouble(i, 0.0).let { if (it.isNaN()) 0.0 else it }
    fun JSONObject.text(key: String, i: Int) = getJSONArray(key).getString(i)
    val times: JSONArray = hourly.getJSONArray("time")
    val days = (0 until daily.getJSONArray("time").length()).map { d ->
        val date = daily.text("time", d)
        val day = (0 until times.length()).filter { times.getString(it).startsWith(date) }
        val hours = day.filter { times.getString(it).substring(11, 13).toInt() in listOf(8, 10, 12, 14, 16) }.map {
            Hour(times.getString(it).substring(11, 13).trimStart('0'), hourly.num("temperature_2m", it).roundToInt(),
                hourly.num("weather_code", it).toInt(), hourly.num("wind_speed_10m", it).roundToInt())
        }
        // Nulová izoterma kolem poledne.
        val noon = day.firstOrNull { times.getString(it).substring(11, 13) == "12" }
        val freezing = noon?.let { hourly.optJSONArray("freezing_level_height")?.optDouble(it) }?.takeIf { !it.isNaN() }
        Forecast(date, daily.num("weather_code", d).toInt(), daily.num("temperature_2m_max", d).roundToInt(),
            daily.num("temperature_2m_min", d).roundToInt(), daily.num("snowfall_sum", d),
            daily.num("precipitation_probability_max", d).roundToInt(), daily.num("wind_speed_10m_max", d).roundToInt(),
            daily.num("wind_gusts_10m_max", d).roundToInt(), daily.text("sunrise", d).substringAfter('T'),
            daily.text("sunset", d).substringAfter('T'), freezing?.let { (it / 100).roundToInt() * 100 }, hours)
    }
    return Weather(now.getDouble("temperature_2m").roundToInt(), now.getDouble("apparent_temperature").roundToInt(),
        now.getDouble("wind_speed_10m").roundToInt(), now.getInt("weather_code"), System.currentTimeMillis(), place, spot, days)
}

@SuppressLint("MissingPermission")
private fun loadWeather(context: Context, done: (Weather?) -> Unit) {
    val spot = chosen(context)
    fun fetch(lat: Double, lon: Double) {
        val url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,wind_speed_10m,freezing_level_height" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,snowfall_sum,precipitation_probability_max," +
            "wind_speed_10m_max,wind_gusts_10m_max,sunrise,sunset&forecast_days=3&timezone=auto", lat, lon)
        Thread {
            val w = runCatching {
                val json = JSONObject(URL(url).readText())
                parse(json, spot?.name ?: placeAt(context.applicationContext, lat, lon)?.name.orEmpty(), spot)
            }.getOrNull()
            Handler(Looper.getMainLooper()).post { done(w) }
        }.start()
    }
    if (spot != null) return fetch(spot.lat, spot.lon)
    if (!hasLocation(context)) return done(null)
    LocationServices.getFusedLocationProviderClient(context).lastLocation
        .addOnSuccessListener { l -> if (l == null) done(null) else fetch(l.latitude, l.longitude) }
}

/** Počasí tam, kde jsi, nebo ve vybraném místě. Klepnutím tři dny dopředu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeatherCard() {
    val context = LocalContext.current
    var weather by remember { mutableStateOf(cached?.takeIf { it.spot == chosen(context) }) }
    var open by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        val spot = chosen(context)
        if (cached?.let { it.spot == spot && System.currentTimeMillis() - it.at < 30 * 60_000 } == true) {
            weather = cached
            return@LaunchedEffect
        }
        failed = false
        loadWeather(context) { w ->
            if (chosen(context) != spot) return@loadWeather
            if (w != null) { cached = w; weather = w } else failed = true
        }
    }
    fun select(s: Spot?) { choose(context, s); weather = null; version++ }
    val w = weather
    ElevatedCard(Modifier.fillMaxWidth().clickable { open = true }, shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(w?.let { describe(it.code).first } ?: "🌤️", style = MaterialTheme.typography.headlineMedium)
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(if (w == null) chosen(context)?.name ?: "Počasí" else describe(w.code).second.let { if (w.place.isEmpty()) it else "${w.place}: $it" },
                    fontWeight = FontWeight.Bold)
                Text(if (w == null) "Vybrat místo ›" else "vítr ${w.wind} km/h  •  3 dny ›",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            }
            if (w != null) Text("${w.temp} °C", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // Panel drží plnou výšku, aby se při načítání nesmrskl a neprosvítala stránka pod ním.
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Places(chosen(context), ::select)
            if (w == null) Text(if (failed) "Počasí se nepodařilo načíst. Zkontroluj internet, nebo vyber místo."
                else "Načítám počasí…")
            else {
                Text(w.place.ifEmpty { "Tvoje poloha" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Teď ${w.temp} °C, pocitově ${w.feels} °C, vítr ${w.wind} km/h")
                w.days.forEachIndexed { i, d -> DayForecast(i, d) }
                Text("Předpověď Open-Meteo pro " + (if (w.spot == null) "místo, kde právě jsi" else "vybranou obec") +
                    ". Na vrcholu bývá chladněji a větrněji.", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Přepnutí mezi mojí polohou, naposledy vybranými místy a hledáním. */
@Composable
private fun Places(current: Spot?, select: (Spot?) -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Spot>?>(null) }
    var message by remember { mutableStateOf("") }
    fun run() {
        val asked = text.trim()
        if (asked.length < 2) return
        message = "Hledám…"
        Thread {
            val result = runCatching { search(asked) }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                found = result
                message = when { result == null -> "Hledání se nepovedlo, zkontroluj internet."
                    result.isEmpty() -> "Nic jsem nenašel. Zkus název obce pod střediskem."; else -> "" }
            }
        }.start()
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(current == null, { select(null) }, { Text("📍 Moje poloha") })
        recent(context).forEach { s -> FilterChip(current == s, { select(s) }, { Text(s.name) }) }
    }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Hledat místo, např. Szczyrk") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { run() }),
        trailingIcon = { TextButton(onClick = { run() }) { Text("Najít") } })
    if (message.isNotEmpty()) Text(message)
    found?.forEach { s ->
        Column(Modifier.fillMaxWidth().clickable { select(s); found = null; text = "" }.padding(vertical = 8.dp)) {
            Text(s.name, fontWeight = FontWeight.Bold)
            Text(s.detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DayForecast(index: Int, d: Forecast) {
    val (icon, text) = describe(d.code)
    val day = runCatching { date(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(d.date)!!.time, "EEEE d. M.") }.getOrDefault(d.date)
    val title = when (index) { 0 -> "Dnes"; 1 -> "Zítra"; else -> day.replaceFirstChar { it.uppercase() } }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(icon, style = MaterialTheme.typography.headlineMedium)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold)
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
                Text("${d.max}°", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("  ${d.min}°", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.hours.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                d.hours.forEach { h ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${h.time} h", style = MaterialTheme.typography.labelSmall)
                        Text(describe(h.code).first)
                        Text("${h.temp}°", fontWeight = FontWeight.Bold)
                        Text("${h.wind} km/h", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                }
            }
            val facts = listOfNotNull(
                "nový sníh ${if (d.snow < 0.05) "0" else String.format(Locale("cs"), "%.1f", d.snow)} cm",
                "srážky ${d.rain} %", "vítr do ${d.wind} km/h, nárazy ${d.gusts}",
                d.freezing?.let { "nulová izoterma $it m" }, "slunce ${d.sunrise}–${d.sunset}")
            Text(facts.joinToString("  •  "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
