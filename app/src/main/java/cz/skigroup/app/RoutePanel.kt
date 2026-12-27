package cz.skigroup.app

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt

/** Čas a délka celé trasy; null, dokud nejsou nalezené všechny úseky. */
fun routeTotal(segments: List<Segment>, speed: Double): Pair<String, String>? {
    if (segments.isEmpty() || segments.any { it.legs == null }) return null
    val legs = segments.flatMap { it.legs!! }
    return minutes(legs.sumOf { seconds(it.way, it.meters, speed) }) to meters(legs.sumOf { it.meters })
}

private fun routeText(stops: List<Stop>, segments: List<Segment>, speed: Double): String {
    val total = routeTotal(segments, speed)
    val steps = segments.flatMap { it.legs.orEmpty() }.filter { it.way?.lift == true || it.meters > 30 }
    val goal = stops.last().pos!!
    return "Trasa: ${stops.joinToString(" → ") { it.name }}" +
        (total?.let { " (${it.first}, ${it.second})" } ?: "") + "\n" +
        steps.mapIndexed { i, l -> "${i + 1}. ${stepText(l)}" }.joinToString("\n") +
        "\nCíl: https://maps.google.com/?q=${goal.lat},${goal.lon}"
}

private fun share(c: Context, text: String) = c.startActivity(
    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Sdílet trasu"))

/** Vysouvací panel trasy: nahoře souhrn, po vytažení body, obtížnosti a popis cesty. */
@Composable
fun RoutePanel(maxHeight: Int, modifier: Modifier = Modifier, onHeight: (Int) -> Unit) {
    val c = LocalContext.current
    val density = LocalDensity.current
    val stops = Navigation.stops.value
    val segments = Navigation.segments.value
    val speed = Navigation.speed.value
    var level by Navigation.level
    var header by remember { mutableIntStateOf(0) }
    var dragged by remember { mutableStateOf<Float?>(null) }
    var saving by remember { mutableStateOf(false) }
    val heights = listOf(header.toFloat(), maxHeight * 0.55f, maxHeight * 0.92f)

    BackHandler(Navigation.picking.value != null || level > 0) {
        if (Navigation.picking.value != null) Navigation.cancelPicking(c) else level--
    }

    val height = dragged ?: if (level == 0) null else heights[level]
    Surface(
        modifier.fillMaxWidth().then(if (height == null) Modifier else Modifier.height(with(density) { height.toDp() }))
            .onSizeChanged { if (dragged == null) onHeight(it.height) },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), shadowElevation = 12.dp,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            val drag = rememberDraggableState { d ->
                dragged = ((dragged ?: heights[level]) - d).coerceIn(heights[0], heights[2])
            }
            Column(Modifier.fillMaxWidth().onSizeChanged { header = it.height }
                .draggable(drag, Orientation.Vertical, onDragStopped = { velocity ->
                    val now = dragged ?: heights[level]
                    level = when {
                        velocity > 900 -> heights.indexOfLast { it < now - 1 }.coerceAtLeast(0)
                        velocity < -900 -> heights.indexOfFirst { it > now + 1 }.let { if (it < 0) 2 else it }
                        else -> heights.indices.minBy { abs(heights[it] - now) }
                    }
                    dragged = null
                })
                .clickable { level = if (level == 0) 1 else 0 }
                .padding(horizontal = 16.dp).padding(bottom = 10.dp)) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp).size(44.dp, 5.dp)
                    .clip(CircleShape).background(MaterialTheme.colorScheme.outline))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val total = routeTotal(segments, speed)
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                        if (total == null) Text("Trasa", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        else {
                            Text(total.first, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
                            Text("  ${total.second}", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    TextButton(onClick = { Navigation.close() }) { Text("✕", style = MaterialTheme.typography.titleLarge) }
                }
                Text(
                    if (Navigation.picking.value != null) "Klepni na mapě na místo."
                    else "${stops.firstOrNull()?.name} → ${stops.lastOrNull()?.name}",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (Navigation.picking.value != null) Row {
                    TextButton(onClick = { Navigation.picking.value?.let { Navigation.here(c, it) }; level = 1 }) { Text("Použít moji polohu") }
                    TextButton(onClick = { Navigation.cancelPicking(c) }) { Text("Zrušit výběr") }
                }
            }
            if (level > 0 || dragged != null) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                Stops(stops, segments, speed)
                Spacer(Modifier.height(10.dp))
                Options()
                if (Navigation.message.value.isNotEmpty()) Text(Navigation.message.value, Modifier.padding(vertical = 6.dp))
                segments.mapNotNull { it.why.ifEmpty { null } }.forEach { Text(it, Modifier.padding(vertical = 6.dp)) }
                segments.mapNotNull { it.warning.ifEmpty { null } }.forEach {
                    Text(it, Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                Steps(segments, stops, speed)
                if (routeTotal(segments, speed) != null) {
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { saving = true }) { Text("☆ Uložit") }
                        OutlinedButton(onClick = { share(c, routeText(stops, segments, speed)) }) { Text("Sdílet") }
                        if (Group.code.value.isNotEmpty())
                            OutlinedButton(onClick = { Group.send(routeText(stops, segments, speed)); Navigation.message.value = "Posláno do chatu." }) { Text("Do chatu") }
                    }
                    Text("Odhad: sjezd ${(speed * 3.6).roundToInt()} km/h a 3 min čekání na každou lanovku.",
                        style = MaterialTheme.typography.labelSmall)
                    val s = Navigation.status.value
                    if (s == null) Text("Stav otevření neznám, řiď se značením na svahu.", style = MaterialTheme.typography.labelSmall)
                    else {
                        Text("Zavřené vynechávám podle LiftRadar (liftradar.eu), neoficiální údaje: ${s.resorts.joinToString()}",
                            style = MaterialTheme.typography.labelSmall)
                        s.sources.take(3).forEach { Text(linked(it, MaterialTheme.colorScheme.primary), style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if (saving) {
        var name by remember { mutableStateOf(stops.lastOrNull()?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { saving = false }, title = { Text("Uložit trasu") },
            text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text("Název") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { Navigation.save(c, name.trim().ifEmpty { "Trasa" }); saving = false }) { Text("Uložit") } },
            dismissButton = { TextButton(onClick = { saving = false }) { Text("Zrušit") } },
        )
    }
}

/** Body trasy jako v mapových aplikacích: chytnutím ≡ se přesouvají, mezi nimi jde vložit další. */
@Composable
private fun Stops(stops: List<Stop>, segments: List<Segment>, speed: Double) {
    val c = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Column(Modifier.padding(vertical = 4.dp)) {
            stops.forEachIndexed { i, stop ->
                key(stop.id) {
                    var offset by remember { mutableFloatStateOf(0f) }
                    var height by remember { mutableIntStateOf(1) }
                    Column(Modifier.zIndex(if (offset != 0f) 1f else 0f).graphicsLayer { translationY = offset }
                        .onSizeChanged { height = it.height }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("≡", Modifier.pointerInput(stop.id) {
                                detectVerticalDragGestures(
                                    onDragEnd = { val by = (offset / height).roundToInt(); offset = 0f; Navigation.move(c, stop.id, by) },
                                    onDragCancel = { offset = 0f },
                                ) { change, d -> change.consume(); offset += d }
                            }.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.titleLarge)
                            Column(Modifier.weight(1f).clickable { Navigation.choose(stop.id) }.padding(vertical = 4.dp)) {
                                Text(when (i) { 0 -> "Start"; stops.size - 1 -> "Cíl"; else -> "Bod ${i + 1}" },
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(stop.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(onClick = { Navigation.remove(c, stop.id) }) { Text("✕") }
                        }
                        if (i < stops.size - 1) Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { Navigation.addEmpty(i + 1) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
                            HorizontalDivider(Modifier.weight(1f))
                            val legs = segments.getOrNull(i)?.legs
                            if (legs != null) Text(
                                "${meters(legs.sumOf { it.meters })} za ${minutes(legs.sumOf { seconds(it.way, it.meters, speed) })}",
                                Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { Navigation.addEmpty(stops.size) }, Modifier.weight(1f)) { Text("+  Přidat zastávku") }
                TextButton(onClick = { Navigation.reverse(c) }) { Text("⇅ Otočit") }
            }
        }
    }
}

@Composable
private fun Options() {
    val c = LocalContext.current
    var options by remember { mutableStateOf(Navigation.options(c)) }
    fun toggle(key: String, value: Boolean) { Navigation.set(c, key, value); options = Navigation.options(c) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(options.blue, { toggle("blue", !options.blue) }, { Text("🔵 modré") })
        FilterChip(options.red, { toggle("red", !options.red) }, { Text("🔴 červené") })
        FilterChip(options.black, { toggle("black", !options.black) }, { Text("⚫ černé") })
        FilterChip(options.unknown, { toggle("unknown", !options.unknown) }, { Text("neznámé") })
        FilterChip(options.drag, { toggle("drag", !options.drag) }, { Text("vleky kotva/poma") })
    }
}

@Composable
private fun Steps(segments: List<Segment>, stops: List<Stop>, speed: Double) {
    val c = LocalContext.current
    var number = 0
    segments.forEachIndexed { i, segment ->
        val legs = segment.legs?.filter { it.way?.lift == true || it.meters > 30 } ?: return@forEachIndexed
        if (segments.size > 1) Text("Do bodu: ${stops.getOrNull(i + 1)?.name}", Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        legs.forEach { leg ->
            number++
            Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(legColor(leg)))
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text("$number. ${stepText(leg)}")
                    Text("${meters(leg.meters)} • ${minutes(seconds(leg.way, leg.meters, speed))}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                leg.way?.let { w -> Text("zavřeno?", Modifier.clickable { Navigation.exclude(c, w) }.padding(6.dp),
                    color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

private fun legColor(leg: Leg): Color {
    val w = leg.way ?: return Color(0xFF6B7280)
    if (w.lift) return Color(0xFF7E22CE)
    return when (w.diff) {
        "novice", "easy" -> Color(0xFF2563EB)
        "intermediate" -> Color(0xFFDC2626)
        "advanced", "expert", "freeride" -> Color(0xFF111111)
        else -> Color(0xFF9CA3AF)
    }
}

/** Nová trasa nebo jedna z uložených. */
@Composable
fun RoutesDialog(close: () -> Unit) {
    val c = LocalContext.current
    var saved by remember { mutableStateOf(Navigation.saved(c)) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Trasy") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Button(onClick = { Navigation.plan(c); close() }, Modifier.fillMaxWidth()) { Text("Nová trasa") }
                if (saved.isEmpty()) Text("Zatím nemáš žádnou uloženou trasu.", Modifier.padding(top = 12.dp))
                saved.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, Modifier.weight(1f).clickable { Navigation.open(c, r); close() }.padding(vertical = 14.dp))
                        TextButton(onClick = { Navigation.forget(c, r.name); saved = Navigation.saved(c) }) { Text("✕") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Zavřít") } },
    )
}
