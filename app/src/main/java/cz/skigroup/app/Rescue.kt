package cz.skigroup.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import java.util.Locale

/** Celostátní čísla horské služby; kde samostatné není, volá se 112. */
private val RESCUE = listOf(
    Triple("PL", "Polsko", "+48601100300"), Triple("CZ", "Česko", "+4201210"), Triple("SK", "Slovensko", "+42118300"),
    Triple("AT", "Rakousko", "140"), Triple("CH", "Švýcarsko", "1414"), Triple("IT", "Itálie", "112"),
    Triple("DE", "Německo", "112"), Triple("FR", "Francie", "112"), Triple("SI", "Slovinsko", "112"),
)

data class Place(val name: String, val country: String)

/** Název obce a země pro dané místo; volat mimo hlavní vlákno. */
@Suppress("DEPRECATION")
fun placeAt(c: Context, lat: Double, lon: Double): Place? = runCatching {
    Geocoder(c, Locale("cs")).getFromLocation(lat, lon, 1)?.firstOrNull()?.let {
        Place(it.locality ?: it.subAdminArea ?: it.adminArea ?: "", it.countryCode ?: "")
    }
}.getOrNull()?.also {
    if (it.country.isNotEmpty()) c.getSharedPreferences("skigroup", Context.MODE_PRIVATE).edit().putString("here_iso", it.country).apply()
}

@SuppressLint("MissingPermission")
private fun findCountry(c: Context, done: (String) -> Unit) {
    val saved = c.getSharedPreferences("skigroup", Context.MODE_PRIVATE).getString("here_iso", "").orEmpty()
    done(saved)
    if (!hasLocation(c)) return
    LocationServices.getFusedLocationProviderClient(c).lastLocation.addOnSuccessListener { l ->
        if (l == null) return@addOnSuccessListener
        Thread {
            placeAt(c, l.latitude, l.longitude)?.let { p -> Handler(Looper.getMainLooper()).post { done(p.country) } }
        }.start()
    }
}

/** Otevře telefon s předvyplněným číslem, samo nevolá. */
private fun dial(c: Context, number: String) {
    runCatching { c.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) }
}

@Composable
fun RescueButton(modifier: Modifier = Modifier, label: String = "📞 Zavolat horskou službu") {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var country by remember { mutableStateOf("") }
    OutlinedButton(onClick = { open = true; findCountry(context) { country = it } }, modifier.height(48.dp)) {
        Text(label, maxLines = 1)
    }
    if (open) {
        val here = RESCUE.firstOrNull { it.first == country }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(if (here != null) "Horská služba: ${here.second}" else "Horská služba") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (here?.let { listOf(it) } ?: RESCUE.filter { it.third != "112" }).forEach { r ->
                        Button(onClick = { dial(context, r.third); open = false }, Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC4162F), contentColor = Color.White)) {
                            Text("${r.second}: ${r.third}", fontWeight = FontWeight.Bold)
                        }
                    }
                    if (here?.third != "112") OutlinedButton(onClick = { dial(context, "112"); open = false }, Modifier.fillMaxWidth()) {
                        Text("Tísňová linka 112")
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Zrušit") } },
        )
    }
}

/** Pruh po odeslání SOS: zrušení poplachu a volání. Zmizí sám po dvou hodinách. */
@Composable
fun SosBanner(modifier: Modifier = Modifier) {
    val at = Group.sosAt.value
    if (at == 0L || now() - at > 2 * 3600_000L) return
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("SOS odesláno v ${date(at, "H:mm")}", fontWeight = FontWeight.Black)
            Button(onClick = { Group.allClear() }, Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F8A4C), contentColor = Color.White)) {
                Text("Jsem v pořádku", fontWeight = FontWeight.Bold)
            }
            RescueButton(Modifier.fillMaxWidth())
        }
    }
}
