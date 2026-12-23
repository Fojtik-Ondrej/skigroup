package cz.skigroup.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** Graf v čase; klepnutí vybere bod, který se zároveň ukáže na mapě. */
@Composable
fun Graph(title: String, points: List<Pt>, color: Color, picked: Pt?, value: (Pt) -> Double, pick: (Pt) -> Unit) {
    if (points.size < 2) return
    val shown = remember(points) { points.filterIndexed { i, _ -> i % maxOf(1, points.size / 600) == 0 } }
    val min = shown.minOf(value)
    val max = maxOf(shown.maxOf(value), min + 1)
    val start = points.first().t
    val span = maxOf(1L, points.last().t - start)
    val mark = MaterialTheme.colorScheme.onSurface
    Text("$title  (${min.toInt()} až ${max.toInt()})", Modifier.padding(top = 12.dp, bottom = 4.dp))
    Canvas(Modifier.fillMaxWidth().height(120.dp).pointerInput(points) {
        detectTapGestures { at ->
            val t = start + (at.x / size.width * span).toLong()
            points.minByOrNull { kotlin.math.abs(it.t - t) }?.let(pick)
        }
    }) {
        fun at(p: Pt) = Offset(
            (p.t - start).toFloat() / span * size.width,
            size.height - ((value(p) - min) / (max - min)).toFloat() * size.height,
        )
        val path = Path()
        shown.forEachIndexed { i, p -> at(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
        picked?.let {
            val o = at(it)
            drawLine(mark, Offset(o.x, 0f), Offset(o.x, size.height), 1.dp.toPx())
            drawCircle(mark, 5.dp.toPx(), o)
        }
    }
}
