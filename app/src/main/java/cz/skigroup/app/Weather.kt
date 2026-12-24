package cz.skigroup.app

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import org.json.JSONObject
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

private data class Weather(val temp: Int, val wind: Int, val code: Int, val at: Long, val place: String)
private var cached: Weather? = null

private fun describe(code: Int) = when (code) {
    0 -> "☀️" to "Jasno"
    1, 2 -> "⛅" to "Polojasno"
    3 -> "☁️" to "Zataženo"
    45, 48 -> "🌫️" to "Mlha"
    in 51..67, in 80..82 -> "🌧️" to "Déšť"
    in 71..77, 85, 86 -> "🌨️" to "Sněžení"
    else -> "⛈️" to "Bouřky"
}

/** Počasí v místě, kde jsi (Open-Meteo, poloha zaokrouhlená zhruba na kilometr). */
@SuppressLint("MissingPermission")
@Composable
fun WeatherCard() {
    val context = LocalContext.current
    var weather by remember { mutableStateOf(cached) }
    LaunchedEffect(Unit) {
        if (!hasLocation(context) || cached?.let { System.currentTimeMillis() - it.at < 30 * 60_000 } == true) return@LaunchedEffect
        LocationServices.getFusedLocationProviderClient(context).lastLocation.addOnSuccessListener { l ->
            if (l == null) return@addOnSuccessListener
            val url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code,wind_speed_10m", l.latitude, l.longitude)
            Thread {
                runCatching {
                    val now = JSONObject(URL(url).readText()).getJSONObject("current")
                    val place = placeAt(context.applicationContext, l.latitude, l.longitude)?.name.orEmpty()
                    Weather(now.getDouble("temperature_2m").roundToInt(), now.getDouble("wind_speed_10m").roundToInt(),
                        now.getInt("weather_code"), System.currentTimeMillis(), place)
                }.onSuccess { w -> Handler(Looper.getMainLooper()).post { cached = w; weather = w } }
            }.start()
        }
    }
    weather?.let {
        val (icon, text) = describe(it.code)
        ElevatedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(icon, style = MaterialTheme.typography.headlineMedium)
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Text(if (it.place.isEmpty()) text else "${it.place}: $text", fontWeight = FontWeight.Bold)
                    Text("vítr ${it.wind} km/h  •  Open-Meteo", style = MaterialTheme.typography.labelSmall)
                }
                Text("${it.temp} °C", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        }
    }
}
