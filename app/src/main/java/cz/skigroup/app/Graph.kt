package cz.skigroup.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

enum class Metric(val label: String, val unit: String) { SPEED("Rychlost", "km/h"), ALT("Výška", "m") }

fun valueOf(m: Metric, p: Pt) = if (m == Metric.SPEED) p.speed * 3.6 else p.alt

/**
 * Jedním prstem se po grafu přejíždí, dvěma se přibližuje a posouvá.
 * Na pozadí rychlosti je šedě vidět profil kopce.
 */
@Composable
fun DayGraph(points: List<Pt>, metric: Metric, byDistance: Boolean, picked: Int, pick: (Int) -> Unit) {
    if (points.size < 2) return
    val xs = remember(points, byDistance) {
        if (!byDistance) DoubleArray(points.size) { (points[it].t - points[0].t).toDouble() }
        else DoubleArray(points.size).also { for (i in 1 until points.size) it[i] = it[i - 1] + if (points[i].gap) 0.0 else Analyzer.distance(points[i - 1], points[i]) }
    }
    val total = maxOf(xs.last(), 1.0)
    var from by remember(points, byDistance) { mutableStateOf(0.0) }
    var width by remember(points, byDistance) { mutableStateOf(total) }
    val select by rememberUpdatedState(pick)
    val line = if (metric == Metric.SPEED) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val hill = MaterialTheme.colorScheme.surfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val mark = MaterialTheme.colorScheme.onSurface

    fun index(x: Double): Int {
        var lo = 0
        var hi = xs.size - 1
        while (lo < hi) { val m = (lo + hi) / 2; if (xs[m] < x) lo = m + 1 else hi = m }
        return if (lo > 0 && x - xs[lo - 1] < xs[lo] - x) lo - 1 else lo
    }
    val first = maxOf(0, index(from) - 1)
    val last = minOf(points.size - 1, index(from + width) + 1)
    val step = maxOf(1, (last - first) / 400)
    // Z každého úseku se bere nejvyšší a nejnižší hodnota, aby se špičky neztratily.
    val shown = (first..last step step).flatMap { s ->
        val part = s..minOf(last, s + step - 1)
        listOf(part.minBy { valueOf(metric, points[it]) }, part.maxBy { valueOf(metric, points[it]) }).distinct().sorted()
    }
    val low = if (metric == Metric.SPEED) 0.0 else shown.minOf { points[it].alt }
    val high = maxOf(shown.maxOf { valueOf(metric, points[it]) }, low + 1)
    val altLow = points.minOf { it.alt }
    val altHigh = maxOf(points.maxOf { it.alt }, altLow + 1)

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("max ${high.toInt()} ${metric.unit}  •  min ${low.toInt()}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            if (width < total) TextButton(onClick = { from = 0.0; width = total }) { Text("Celý den") }
            TextButton(onClick = { pick(maxOf(0, picked - 1)) }) { Text("‹") }
            TextButton(onClick = { pick(minOf(points.size - 1, picked + 1)) }) { Text("›") }
        }
        Canvas(Modifier.fillMaxWidth().height(150.dp).pointerInput(points, byDistance) {
            awaitEachGesture {
                val down = awaitFirstDown()
                fun scrub(px: Float) = select(index(from + (px / size.width).coerceIn(0f, 1f) * width))
                scrub(down.position.x)
                var two = false
                while (true) {
                    val down2 = awaitPointerEvent().changes.filter { it.pressed }
                    if (down2.isEmpty()) break
                    if (down2.size >= 2) {
                        two = true
                        val a = down2[0]
                        val b = down2[1]
                        val before = abs(a.previousPosition.x - b.previousPosition.x).coerceAtLeast(20f)
                        val after = abs(a.position.x - b.position.x).coerceAtLeast(20f)
                        val centerBefore = (a.previousPosition.x + b.previousPosition.x) / 2
                        val center = (a.position.x + b.position.x) / 2
                        val anchor = from + centerBefore / size.width * width
                        width = (width * before / after).coerceIn(total / 60, total)
                        from = (anchor - center / size.width * width).coerceIn(0.0, total - width)
                    } else if (!two) scrub(down2[0].position.x)
                    down2.forEach { it.consume() }
                }
            }
        }) {
            fun x(i: Int) = ((xs[i] - from) / width).toFloat() * size.width
            fun y(v: Double, lo: Double, hi: Double) = size.height - ((v - lo) / (hi - lo)).toFloat() * (size.height - 6.dp.toPx())
            for (n in 0..3) drawLine(grid, Offset(0f, size.height * n / 3), Offset(size.width, size.height * n / 3), 1f)
            if (metric == Metric.SPEED) {
                val area = Path()
                area.moveTo(x(shown.first()), size.height)
                shown.forEach { area.lineTo(x(it), y(points[it].alt, altLow, altHigh)) }
                area.lineTo(x(shown.last()), size.height)
                area.close()
                drawPath(area, hill)
            }
            val path = Path()
            shown.forEachIndexed { n, i ->
                val py = y(valueOf(metric, points[i]), low, high)
                if (n == 0) path.moveTo(x(i), py) else path.lineTo(x(i), py)
            }
            drawPath(path, line, style = Stroke(2.dp.toPx()))
            if (picked in points.indices && xs[picked] in from..(from + width)) {
                drawLine(mark, Offset(x(picked), 0f), Offset(x(picked), size.height), 1.dp.toPx())
                drawCircle(line, 7.dp.toPx(), Offset(x(picked), y(valueOf(metric, points[picked]), low, high)))
            }
        }
    }
}
