package cz.skigroup.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

val HERO_HEIGHT = 310.dp

/** Záhlaví úvodní stránky s horami, kreslené přímo v aplikaci; nahoře přepínač party a SOS. */
@Composable
fun Hero(recording: Boolean, top: @Composable RowScope.() -> Unit) {
    val context = LocalContext.current
    val month by produceState<Double?>(null, recording) {
        value = withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis() - 30L * 24 * 3600_000
            Store.ids(context).filter { it >= since }.sumOf { Analyzer.stats(Store.load(context, it)).skiM }
        }
    }
    Box(Modifier.fillMaxWidth().height(HERO_HEIGHT).clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
        .background(Brush.verticalGradient(0f to Color(0xFF062344), 0.65f to Color(0xFF0B5CAD), 1f to Color(0xFF6DB6F2)))) {
        Canvas(Modifier.fillMaxWidth().height(110.dp).align(Alignment.BottomCenter)) {
            val w = size.width
            val h = size.height
            fun shape(color: Color, vararg p: Pair<Float, Float>) {
                val path = Path()
                path.moveTo(0f, h)
                p.forEach { path.lineTo(it.first * w, it.second * h) }
                path.lineTo(w, h)
                path.close()
                drawPath(path, color)
            }
            drawCircle(Color(0xFFFFB26B), h * 0.155f, Offset(w * 0.855f, h * 0.2f))
            shape(Color(0xFF8DC4F0), 0f to 0.56f, 0.21f to 0.16f, 0.41f to 0.65f, 0.68f to 0.05f, 1f to 0.58f)
            shape(Color(0xFFDDEEFC), 0f to 0.8f, 0.3f to 0.4f, 0.55f to 0.85f, 0.8f to 0.45f, 1f to 0.75f)
            shape(Color.White, 0f to 0.91f, 0.22f to 0.76f, 0.5f to 0.93f, 0.75f to 0.75f, 1f to 0.89f)
        }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = top)
            Text("Skigroup", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Black, color = Color.White)
            Text(if (recording) "● Lyžování se zaznamenává" else date(System.currentTimeMillis(), "EEEE d. MMMM"), color = Color(0xFFE5F1FF))
            if (recording) Text("od ${date(Store.activeId(context), "H:mm")}", Modifier.padding(top = 8.dp), color = Color(0xFFE5F1FF))
            else month?.let {
                Row(Modifier.padding(top = 8.dp)) {
                    Text(km(it), Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black, color = Color.White)
                    Text("  na lyžích za 30 dní", Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFE5F1FF))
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
    Column {
        Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) { WeatherCard() }
        last?.let { (id, s) ->
            SectionCard(modifier = Modifier.clickable { openDay(id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Poslední lyžování", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary)
                        Text(date(id, "EEEE d. M."), style = MaterialTheme.typography.bodySmall)
                    }
                    Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Row(Modifier.fillMaxWidth()) {
                    Value("${s.runs}", "sjezdů", Modifier.weight(1f))
                    Value(km(s.skiM), "nalyžováno", Modifier.weight(1.3f))
                    Value(num(s.maxKmh), "max km/h", Modifier.weight(1f))
                }
            }
        }
        SectionCard(if (Group.code.value.isEmpty()) "Moje parta" else Group.active.title, Modifier.clickable(onClick = openGroup)) {
            if (Group.code.value.isEmpty()) Text("Založ skupinu nebo se přidej kódem ›")
            else Row(verticalAlignment = Alignment.CenterVertically) {
                val people = Group.members.value
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    people.take(6).forEach { m ->
                        Box(Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(2.dp)
                            .clip(CircleShape).background(Color(GROUP_COLORS[(m.uid.hashCode() and Int.MAX_VALUE) % GROUP_COLORS.size])),
                            Alignment.Center) { Text(m.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Black) }
                    }
                }
                Text("polohu sdílí ${people.count { it.lat != null }} ze ${people.size}", Modifier.padding(start = 10.dp).weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
