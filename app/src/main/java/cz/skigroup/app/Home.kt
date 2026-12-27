package cz.skigroup.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Úvodní obrázek s horami, kreslený přímo v aplikaci. */
@Composable
fun Hero(recording: Boolean) {
    val context = LocalContext.current
    val month by produceState<Double?>(null, recording) {
        value = withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis() - 30L * 24 * 3600_000
            Store.ids(context).filter { it >= since }.sumOf { Analyzer.stats(Store.load(context, it)).skiM }
        }
    }
    Box(Modifier.fillMaxWidth().height(210.dp).clip(MaterialTheme.shapes.large)
        .background(Brush.verticalGradient(listOf(Color(0xFF062344), Color(0xFF0B5CAD), Color(0xFF6DB6F2))))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun shape(color: Color, vararg p: Pair<Float, Float>) {
                val path = Path()
                path.moveTo(p[0].first * w, p[0].second * h)
                p.drop(1).forEach { path.lineTo(it.first * w, it.second * h) }
                path.close()
                drawPath(path, color)
            }
            drawCircle(Color(0xFFFFB26B), h * 0.11f, Offset(w * 0.84f, h * 0.24f))
            shape(Color(0xFF8DC4F0), 0f to 1f, 0f to 0.72f, 0.22f to 0.45f, 0.42f to 0.75f, 0.68f to 0.38f, 1f to 0.7f, 1f to 1f)
            shape(Color(0xFFDDEEFC), 0f to 1f, 0f to 0.9f, 0.3f to 0.62f, 0.55f to 0.92f, 0.8f to 0.66f, 1f to 0.84f, 1f to 1f)
            shape(Color.White, 0f to 1f, 0.2f to 0.9f, 0.5f to 0.98f, 0.75f to 0.88f, 1f to 0.96f, 1f to 1f)
        }
        Column(Modifier.padding(22.dp)) {
            Text("Skigroup", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black, color = Color.White)
            Text(if (recording) "● Lyžování se zaznamenává" else date(System.currentTimeMillis(), "EEEE d. MMMM"), color = Color(0xFFE5F1FF))
            month?.let {
                // Tmavý podklad, aby byl text čitelný i přes světlé hory.
                Row(Modifier.padding(top = 10.dp).clip(CircleShape).background(Color(0xB3062344))
                    .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(km(it), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                    Text("  na lyžích za 30 dní", style = MaterialTheme.typography.labelMedium, color = Color(0xFFE5F1FF),
                        modifier = Modifier.padding(bottom = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun Value(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun members(n: Int) = "$n " + when (n) { 1 -> "člen"; in 2..4 -> "členové"; else -> "členů" }

/** Poslední lyžování a skupina na úvodní obrazovce. */
@Composable
fun HomeCards(openDay: (Long) -> Unit, openGroup: () -> Unit) {
    val context = LocalContext.current
    val last by produceState<Pair<Long, Stats>?>(null) {
        value = withContext(Dispatchers.IO) {
            Store.ids(context).firstOrNull()?.let { it to Analyzer.stats(Store.load(context, it)) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WeatherCard()
        last?.let { (id, s) ->
            ElevatedCard(Modifier.fillMaxWidth().clickable { openDay(id) }, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(18.dp)) {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("Poslední lyžování", fontWeight = FontWeight.Bold)
                            Text(date(id, "EEEE d. M."), style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Podrobnosti ›", color = MaterialTheme.colorScheme.secondary)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Value("${s.runs}", "sjezdů", Modifier.weight(1f))
                        Value(km(s.skiM), "nalyžováno", Modifier.weight(1.3f))
                        Value("${num(s.maxKmh)}", "max km/h", Modifier.weight(1f))
                    }
                }
            }
        }
        ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = openGroup), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(18.dp)) {
                Text(if (Group.code.value.isEmpty()) "Moje parta" else Group.active.title, fontWeight = FontWeight.Bold)
                Text(
                    if (Group.code.value.isEmpty()) "Založ skupinu nebo se přidej kódem ›"
                    else "${members(Group.members.value.size)}  •  polohu sdílí: ${Group.members.value.count { it.lat != null }} ›",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
