package cz.skigroup.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import java.util.Locale

private fun shareFile(c: Context, f: File, type: String) {
    val uri = FileProvider.getUriForFile(c, "cz.skigroup.app.files", f)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri("", uri)
    c.startActivity(Intent.createChooser(send, "Sdílet"))
}

fun shareText(c: Context, text: String) =
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Sdílet"))

private fun out(c: Context, name: String) = File(c.cacheDir, "share").apply { mkdirs() }.resolve(name)

fun exportGpx(c: Context, id: Long, p: List<Pt>) {
    val f = out(c, "skigroup-$id.gpx")
    f.bufferedWriter().use { w ->
        w.write("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Skigroup" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>""")
        p.forEach { if (it.gap) w.write("</trkseg><trkseg>"); w.write("""<trkpt lat="${it.lat}" lon="${it.lon}"><ele>${String.format(Locale.US, "%.1f", it.alt)}</ele><time>${Instant.ofEpochMilli(it.t)}</time></trkpt>""") }
        w.write("</trkseg></trk></gpx>")
    }
    shareFile(c, f, "application/gpx+xml")
}

/** Obrázek s přehledem dne a tvarem trasy, bez mapového podkladu. */
fun shareImage(c: Context, title: String, rows: List<Pair<String, String>>, p: List<Pt>) {
    val bmp = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    cv.drawColor(Color.parseColor("#0B2540"))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(s: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false) {
        paint.style = Paint.Style.FILL; paint.color = color; paint.textSize = size
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        cv.drawText(s, x, y, paint)
    }
    text("Skigroup", 70f, 120f, 64f, Color.parseColor("#FF8A3D"), true)
    text(title, 70f, 185f, 40f, Color.WHITE)
    rows.forEachIndexed { i, (a, b) ->
        val x = 70f + (i % 2) * 500f
        val y = 280f + (i / 2) * 150f
        text(a, x, y, 32f, Color.parseColor("#9DB4CC"))
        text(b, x, y + 68f, 62f, Color.WHITE, true)
    }
    if (p.size > 1) {
        val latMin = p.minOf { it.lat }; val latMax = p.maxOf { it.lat }
        val lonMin = p.minOf { it.lon }; val lonMax = p.maxOf { it.lon }
        val k = Math.cos(Math.toRadians(latMin))
        val scale = minOf(940 / maxOf((lonMax - lonMin) * k, 1e-5), 560 / maxOf(latMax - latMin, 1e-5))
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.color = Color.parseColor("#7CC0FF")
        for (i in 1 until p.size) {
            if (p[i].gap) continue
            fun x(q: Pt) = (70 + (q.lon - lonMin) * k * scale).toFloat()
            fun y(q: Pt) = (1300 - (q.lat - latMin) * scale).toFloat()
            cv.drawLine(x(p[i - 1]), y(p[i - 1]), x(p[i]), y(p[i]), paint)
        }
    }
    val f = out(c, "skigroup-prehled.png")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    shareFile(c, f, "image/png")
}
