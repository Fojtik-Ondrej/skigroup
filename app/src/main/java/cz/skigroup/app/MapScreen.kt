package cz.skigroup.app

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.floor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.*
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val STYLE = "https://tiles.openfreemap.org/styles/liberty"
/** Szczyrk a okolní střediska: jih, západ, sever, východ. */
private val SZCZYRK = doubleArrayOf(49.66, 18.95, 49.75, 19.08)

val SPEED_LEGEND = listOf("<15" to "#2E9E5B", "15+" to "#E0B000", "30+" to "#F07020", "45+" to "#D7263D", "60+" to "#8B2FC9")
private fun speedColor(kmh: Double) = SPEED_LEGEND[minOf(4, (kmh / 15).toInt())].second
private val ALT_COLORS = listOf("#1D4ED8", "#0EA5E9", "#22C55E", "#EAB308", "#EA580C")

private fun line(a: Pt, b: Pt, color: String) = path(listOf(a, b), color)

private fun path(points: List<Pt>, color: String): JSONObject {
    val c = JSONArray()
    points.forEach { c.put(JSONArray().put(it.lon).put(it.lat)) }
    return JSONObject().put("type", "Feature").put("properties", JSONObject().put("color", color))
        .put("geometry", JSONObject().put("type", "LineString").put("coordinates", c))
}

private fun collection(f: JSONArray) = JSONObject().put("type", "FeatureCollection").put("features", f).toString()

/** Sousední úseky stejné barvy se spojí do jedné čáry, aby byla mapa i po celém dni plynulá. */
private fun trackJson(p: List<Pt>, metric: Metric): String {
    if (p.size < 2) return collection(JSONArray())
    val kinds = Analyzer.classify(p)
    val low = p.minOf { it.alt }
    val range = maxOf(1.0, p.maxOf { it.alt } - low)
    fun color(i: Int) = when {
        kinds[i] == Kind.LIFT -> "#6B7280"
        metric == Metric.SPEED -> speedColor(p[i].speed * 3.6)
        else -> ALT_COLORS[minOf(4, ((p[i].alt - low) / range * 5).toInt())]
    }
    val f = JSONArray()
    var start = 0
    var current = color(1)
    for (i in 2 until p.size) {
        val next = color(i)
        if (p[i].gap) { if (i - start > 1) f.put(path(p.subList(start, i), current)); start = i; current = next }
        else if (next != current) { f.put(path(p.subList(start, i), current)); start = i - 1; current = next }
    }
    if (p.size - start > 1) f.put(path(p.subList(start, p.size), current))
    return collection(f)
}

private fun pisteFile(c: Context) = File(c.filesDir, "pistes2.geojson")

/** Stáhne sjezdovky a lanovky z OpenStreetMap a uloží je pro použití bez internetu. */
@Synchronized
private fun downloadPistes(c: Context, b: DoubleArray) {
    val box = "${b[0]},${b[1]},${b[2]},${b[3]}"
    val query = "[out:json][timeout:60];(way[\"piste:type\"~\"^(downhill|connection)$\"]($box);way[\"aerialway\"]($box););out tags geom;"
    fun fetch(server: String): JSONArray {
        val con = URL(server).openConnection() as HttpURLConnection
        con.requestMethod = "POST"
        con.doOutput = true
        con.connectTimeout = 7_000
        con.readTimeout = 45_000
        con.setRequestProperty("User-Agent", "Skigroup/0.1 (+https://github.com/Fojtik-Ondrej/skigroup)")
        con.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
        val answer = JSONObject(con.inputStream.bufferedReader().readText())
        // Přetížený server umí odpovědět "úspěšně", ale neúplně.
        check(!answer.optString("remark").contains("error", true)) { answer.optString("remark") }
        return answer.getJSONArray("elements")
    }
    val servers = listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")
    var found: JSONArray? = null
    var last: Exception? = null
    for (attempt in 0 until 4) {
        try { found = fetch(servers[attempt % 2]); break }
        catch (e: Exception) { last = e; Thread.sleep(2000L * (attempt + 1)) }
    }
    val elements = found ?: throw last!!
    val f = JSONArray()
    for (i in 0 until elements.length()) {
        val e = elements.getJSONObject(i)
        val g = e.optJSONArray("geometry") ?: continue
        val tags = e.optJSONObject("tags") ?: JSONObject()
        val color = if (tags.has("aerialway")) "#111827" else when (tags.optString("piste:difficulty")) {
            "novice", "easy" -> "#2563EB"
            "intermediate" -> "#DC2626"
            "advanced", "expert" -> "#000000"
            else -> "#7C3AED"
        }
        val coords = JSONArray()
        for (j in 0 until g.length()) g.getJSONObject(j).let { coords.put(JSONArray().put(it.getDouble("lon")).put(it.getDouble("lat"))) }
        f.put(JSONObject().put("type", "Feature").put("properties", JSONObject().put("color", color)
                .put("lift", tags.has("aerialway")).put("name", tags.optString("name", tags.optString("piste:ref")))
                .put("title", tags.optString("name", tags.optString("piste:name")))
                .put("ref", tags.optString("piste:ref", tags.optString("ref")))
                .put("type", tags.optString("aerialway", tags.optString("piste:type")))
                .put("diff", tags.optString("piste:difficulty"))
                .put("area", tags.optString("area") == "yes")
                .put("oneway", tags.optString("oneway") == "yes"))
            .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coords)))
    }
    pisteFile(c).takeIf { it.exists() }?.let {
        val old = JSONObject(it.readText()).getJSONArray("features")
        val known = (0 until f.length()).map { i -> f.getJSONObject(i).getJSONObject("geometry").toString() }.toHashSet()
        for (i in 0 until old.length()) old.getJSONObject(i).let { o -> if (o.getJSONObject("geometry").toString() !in known) f.put(o) }
    }
    pisteFile(c).writeText(collection(f))
}

/** Sjezdovky a lanovky z telefonu ve tvaru pro hledání trasy. */
fun loadWays(c: Context, area: DoubleArray): List<Way> {
    val f = pisteFile(c)
    if (!f.exists()) return emptyList()
    val features = JSONObject(f.readText()).getJSONArray("features")
    return (0 until features.length()).mapNotNull { i ->
        val e = features.getJSONObject(i)
        val t = e.getJSONObject("properties")
        if (t.optBoolean("area")) return@mapNotNull null
        val c2 = e.getJSONObject("geometry").getJSONArray("coordinates")
        val points = (0 until c2.length()).map { j -> c2.getJSONArray(j).let { Pos(it.getDouble(1), it.getDouble(0)) } }
        if (points.none { it.lat in area[0]..area[2] && it.lon in area[1]..area[3] }) return@mapNotNull null
        Way(i, points, t.optBoolean("lift"), t.optString("type"), t.optString("diff"), t.optString("title"),
            t.optString("ref"), t.optBoolean("oneway"))
    }
}

/** Velké oblasti se stahují po menších kusech; co už v telefonu je, se přeskočí. Vrací počet nepovedených kusů. */
fun downloadPisteArea(c: Context, a: DoubleArray, progress: (Int, Int) -> Unit): Int {
    val prefs = c.getSharedPreferences("pistes2", Context.MODE_PRIVATE)
    val blocks = (floor(a[0] / 0.1).toInt()..floor(a[2] / 0.1).toInt()).chunked(2).flatMap { ys ->
        (floor(a[1] / 0.15).toInt()..floor(a[3] / 0.15).toInt()).chunked(2).map { xs -> ys to xs }
    }
    var failed = 0
    blocks.forEachIndexed { i, (ys, xs) ->
        progress(i + 1, blocks.size)
        val keys = ys.flatMap { y -> xs.map { "$y,$it" } }
        if (keys.all { prefs.getBoolean(it, false) }) return@forEachIndexed
        val box = doubleArrayOf(ys.first() * 0.1, xs.first() * 0.15, (ys.last() + 1) * 0.1, (xs.last() + 1) * 0.15)
        if (runCatching { downloadPistes(c, box) }.isSuccess) prefs.edit().apply { keys.forEach { putBoolean(it, true) } }.apply()
        else failed++
    }
    return failed
}

/** Stáhne podklad mapy a sjezdovky pro Szczyrk. Zprávy o průběhu vrací na hlavním vlákně. */
fun downloadOffline(c: Context, area: DoubleArray = SZCZYRK, label: String = "Szczyrk", report: (String) -> Unit) {
    MapLibre.getInstance(c)
    val main = Handler(Looper.getMainLooper())
    report("Stahuji sjezdovky…")
    Thread {
        val failed = downloadPisteArea(c.applicationContext, area) { i, n -> main.post { report("Stahuji sjezdovky a vleky… $i z $n") } }
        main.post {
            Offline.retry.value = if (failed > 0) area to label else null
            val note = if (failed == 0) "" else " (část sjezdovek a vleků se nestáhla, zkus to za chvíli znovu)"
            val bounds = LatLngBounds.from(area[2], area[3], area[0], area[1])
            val def = OfflineTilePyramidRegionDefinition(STYLE, bounds, 9.0, 14.0, c.resources.displayMetrics.density)
            Offline.list(c) { list -> list.filter { it.first == label }.forEach { Offline.delete(it.second) {} } }
            OfflineManager.getInstance(c).createOfflineRegion(def, label.toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            if (status.isComplete) report("Mapa je stažená: $label$note")
                            else report("Stahuji mapu… ${status.completedResourceCount} z ${status.requiredResourceCount}")
                        }
                        override fun onError(error: OfflineRegionError) = report("Chyba stahování: ${error.message}")
                        override fun mapboxTileCountLimitExceeded(limit: Long) = report("Oblast je příliš velká")
                    })
                    offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
                }
                override fun onError(error: String) = report("Chyba stahování: $error")
            })
        }
    }.start()
}

data class Marker(val id: String, val lat: Double, val lon: Double, val label: String, val color: String)

private fun markersJson(list: List<Marker>): String {
    val f = JSONArray()
    list.forEach {
        f.put(JSONObject().put("type", "Feature")
            .put("properties", JSONObject().put("id", it.id).put("label", it.label).put("color", it.color))
            .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(it.lon).put(it.lat))))
    }
    return collection(f)
}

private val pisteWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
private const val PISTE_ZOOM = 10.8f
private val pistesLoading = mutableStateOf(0)
private val pisteBusy = java.util.Collections.synchronizedSet(HashSet<String>())

/** Při prohlížení mapy stáhne sjezdovky a lanovky pro viditelné čtverce a nechá si je v telefonu. */
private fun loadVisiblePistes(c: Context, south: Double, west: Double, north: Double, east: Double) {
    val app = c.applicationContext
    val prefs = app.getSharedPreferences("pistes2", Context.MODE_PRIVATE)
    val main = Handler(Looper.getMainLooper())
    val ys = floor(south / 0.1).toInt()..floor(north / 0.1).toInt()
    val xs = floor(west / 0.15).toInt()..floor(east / 0.15).toInt()
    if ((ys.last - ys.first + 1) * (xs.last - xs.first + 1) > 16) return
    val missing = ys.flatMap { y -> xs.map { x -> y to x } }
        .filter { (y, x) -> !prefs.getBoolean("$y,$x", false) && pisteBusy.add("$y,$x") }
    if (missing.isEmpty()) return
    pistesLoading.value++
    pisteWorker.execute {
        val box = doubleArrayOf(missing.minOf { it.first } * 0.1, missing.minOf { it.second } * 0.15,
            (missing.maxOf { it.first } + 1) * 0.1, (missing.maxOf { it.second } + 1) * 0.15)
        val ok = runCatching { downloadPistes(app, box) }.isSuccess
        val keys = missing.map { "${it.first},${it.second}" }
        main.post {
            pistesLoading.value--
            if (ok) {
                prefs.edit().apply { keys.forEach { putBoolean(it, true) } }.apply()
                pisteBusy.removeAll(keys.toSet())
                Offline.version.value++
            } else main.postDelayed({ pisteBusy.removeAll(keys.toSet()) }, 20_000)
        }
    }
}

/** Pojmenovaný bod (restaurace, obchod…) pod prstem; s tolerancí kolem klepnutí. */
private fun poiAt(m: MapLibreMap, at: LatLng, reach: Float): Poi? {
    val c = m.projection.toScreenLocation(at)
    return m.queryRenderedFeatures(RectF(c.x - reach, c.y - reach, c.x + reach, c.y + reach)).mapNotNull { f ->
        val point = f.geometry() as? org.maplibre.geojson.Point ?: return@mapNotNull null
        // Body zájmu mají jméno, třídu a pořadí; názvy obcí a vod se vynechávají.
        if (!f.hasProperty("name") || !f.hasProperty("class") || !f.hasProperty("rank")) return@mapNotNull null
        val group = f.getStringProperty("class")
        if (group in NOT_POI) return@mapNotNull null
        val type = if (f.hasProperty("subclass")) f.getStringProperty("subclass") else group
        Poi(f.getStringProperty("name"), poiKind(type, group), point.latitude(), point.longitude())
    }.minByOrNull { p ->
        val s = m.projection.toScreenLocation(LatLng(p.lat, p.lon))
        (s.x - c.x) * (s.x - c.x) + (s.y - c.y) * (s.y - c.y)
    }
}

private val NOT_POI = setOf("continent", "country", "state", "province", "city", "town", "village", "hamlet", "suburb",
    "quarter", "neighbourhood", "isolated_dwelling", "island", "ocean", "sea", "lake", "bay", "river")

@Composable
fun TrackMap(
    points: List<Pt>, here: Pt?, modifier: Modifier = Modifier,
    markers: List<Marker> = emptyList(), guide: Pair<Pt, Pt>? = null,
    onPick: (Pt?) -> Unit = {}, onMarker: (String) -> Unit = {},
    onLongPress: (Double, Double, String) -> Unit = { _, _, _ -> },
    selecting: Boolean = false, onSelected: (DoubleArray) -> Unit = {},
    route: List<Leg> = emptyList(), onTap: ((Double, Double) -> Unit)? = null,
    routeInset: Int = 0,
    metric: Metric = Metric.SPEED, fit: Boolean = false, center: Pair<Double, Double>? = null,
    onPoi: ((Poi) -> Unit)? = null,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centered by remember { mutableStateOf(false) }
    // U uloženého záznamu se mapa znovu přizpůsobí, když se přepne na jiný.
    val track = if (fit) points.firstOrNull()?.t else null
    var fitted by remember { mutableStateOf<Long?>(null) }
    val current by rememberUpdatedState(points)
    val pick by rememberUpdatedState(onPick)
    val tapped by rememberUpdatedState(onTap)
    val inset by rememberUpdatedState(routeInset)
    val marker by rememberUpdatedState(onMarker)
    val poi by rememberUpdatedState(onPoi)
    val longPress by rememberUpdatedState(onLongPress)
    val view = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            view.onPause(); view.onStop(); view.onDestroy()
        }
    }
    LaunchedEffect(Unit) {
        view.getMapAsync { m ->
            map = m
            m.cameraPosition = CameraPosition.Builder().target(LatLng(49.715, 19.02)).zoom(12.0).build()
            m.addOnMapClickListener { at ->
                val hit = m.queryRenderedFeatures(m.projection.toScreenLocation(at), "markers")
                    .firstOrNull()?.getStringProperty("id")
                val own = tapped
                val show = poi
                val place = if (own == null && hit == null && show != null) poiAt(m, at, 14f * context.resources.displayMetrics.density) else null
                if (own != null) own(at.latitude, at.longitude)
                else if (hit != null) marker(hit) else if (place != null) show?.invoke(place) else {
                    val tap = Pt(0, at.latitude, at.longitude, 0.0, 0.0, 0.0)
                    val near = current.minByOrNull { Analyzer.distance(it, tap) }
                    pick(near?.takeIf { Analyzer.distance(it, tap) < 60 })
                }
                true
            }
            m.addOnMapLongClickListener { at ->
                // Název místa z mapy (restaurace apod.) se předvyplní do špendlíku.
                val name = m.queryRenderedFeatures(m.projection.toScreenLocation(at))
                    .firstOrNull { it.hasProperty("name") }?.getStringProperty("name").orEmpty()
                longPress(at.latitude, at.longitude, name)
                true
            }
            m.addOnCameraIdleListener {
                if (m.cameraPosition.zoom >= PISTE_ZOOM) m.projection.visibleRegion.latLngBounds.let {
                    loadVisiblePistes(context, it.latitudeSouth, it.longitudeWest, it.latitudeNorth, it.longitudeEast)
                }
            }
            m.setStyle(STYLE) { s ->
                fun layer(id: String, width: Float, opacity: Float) {
                    s.addSource(GeoJsonSource(id))
                    s.addLayer(LineLayer(id, id).withProperties(
                        lineColor(Expression.get("color")), lineWidth(width), lineOpacity(opacity),
                        lineCap(Property.LINE_CAP_ROUND)))
                }
                layer("pistes", 3f, 0.7f)
                (s.getLayer("pistes") as LineLayer).also {
                    it.setFilter(Expression.neq(Expression.get("lift"), true))
                    it.minZoom = PISTE_ZOOM
                }
                s.addLayer(LineLayer("lifts", "pistes").withProperties(
                    lineColor(Expression.get("color")), lineWidth(2.5f), lineDasharray(arrayOf(2f, 1f)))
                    .also { it.setFilter(Expression.eq(Expression.get("lift"), true)); it.minZoom = PISTE_ZOOM })
                s.addLayer(SymbolLayer("pisteNames", "pistes").withProperties(
                    symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), textField(Expression.get("name")),
                    textFont(arrayOf("Noto Sans Regular")), textSize(11f), textHaloColor("#FFFFFF"), textHaloWidth(1.5f))
                    .also { it.minZoom = 13.5f })
                layer("route", 8f, 0.85f)
                layer("track", 5f, 1f)
                layer("guide", 2f, 1f)
                s.addSource(GeoJsonSource("markers"))
                s.addLayer(CircleLayer("markers", "markers").withProperties(
                    circleColor(Expression.get("color")), circleRadius(10f),
                    circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)))
                s.addLayer(SymbolLayer("labels", "markers").withProperties(
                    textField(Expression.get("label")), textFont(arrayOf("Noto Sans Regular")), textSize(13f),
                    textOffset(arrayOf(0f, 1.6f)), textHaloColor("#FFFFFF"), textHaloWidth(2f),
                    textAllowOverlap(true)))
                pisteFile(context).takeIf { it.exists() }?.let { (s.getSource("pistes") as GeoJsonSource).setGeoJson(it.readText()) }
                style = s
            }
        }
    }
    LaunchedEffect(style, points, metric) {
        (style?.getSource("track") as? GeoJsonSource)?.setGeoJson(trackJson(points, metric))
    }
    LaunchedEffect(style, markers, here, guide) {
        val s = style ?: return@LaunchedEffect
        val all = markers + listOfNotNull(here?.let { Marker("me", it.lat, it.lon, "", "#0B5CAD") })
        (s.getSource("markers") as? GeoJsonSource)?.setGeoJson(markersJson(all))
        val g = guide?.let { JSONArray().put(line(it.first, it.second, "#D7263D")) } ?: JSONArray()
        (s.getSource("guide") as? GeoJsonSource)?.setGeoJson(collection(g))
    }
    LaunchedEffect(style, points.isEmpty(), here == null, track) {
        val target = here ?: points.firstOrNull()
        if (style != null && (!centered || fitted != track) && target != null) {
            val wide = fit && points.any { Analyzer.distance(it, target) > 100 }
            if (wide) view.post {
                val bounds = LatLngBounds.Builder().also { b -> points.forEach { b.include(LatLng(it.lat, it.lon)) } }.build()
                map?.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 60))
            } else map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.lat, target.lon), 14.0))
            centered = true
            fitted = track
        }
    }
    var moved by remember(center == null) { mutableStateOf(false) }
    LaunchedEffect(style, center) {
        if (style != null && center != null && !moved) {
            map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(center.first, center.second), 15.0))
            moved = true
            centered = true
        }
    }
    LaunchedEffect(style, route) {
        val f = JSONArray()
        route.forEach { leg ->
            val color = if (leg.way == null) "#6B7280" else if (leg.way.lift) "#7E22CE" else "#FF2D95"
            f.put(path(leg.points.map { Pt(0, it.lat, it.lon, 0.0, 0.0, 0.0) }, color))
        }
        (style?.getSource("route") as? GeoJsonSource)?.setGeoJson(collection(f))
        // Celá trasa se ukáže nad panelem.
        val all = route.flatMap { it.points }
        if (style != null && all.size > 1) view.post {
            val bounds = LatLngBounds.Builder().also { b -> all.forEach { b.include(LatLng(it.lat, it.lon)) } }.build()
            val bottom = inset.coerceAtMost(view.height * 3 / 5)
            map?.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, 90, 160, 90, bottom + 60))
            centered = true
        }
    }
    LaunchedEffect(style, Offline.version.value) {
        val f = pisteFile(context)
        if (f.exists()) (style?.getSource("pistes") as? GeoJsonSource)?.setGeoJson(f.readText())
    }
    Box(modifier) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (pistesLoading.value > 0) Card(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) {
            Text("Načítám sjezdovky a vleky…", Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        if (selecting) {
            var from by remember { mutableStateOf<Offset?>(null) }
            var to by remember { mutableStateOf<Offset?>(null) }
            val selected by rememberUpdatedState(onSelected)
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { from = it; to = it },
                    onDrag = { change, _ -> to = change.position },
                    onDragEnd = {
                        val m = map
                        val a = from
                        val b = to
                        if (m != null && a != null && b != null && abs(a.x - b.x) > 40 && abs(a.y - b.y) > 40) {
                            val p = m.projection.fromScreenLocation(PointF(a.x, a.y))
                            val q = m.projection.fromScreenLocation(PointF(b.x, b.y))
                            selected(doubleArrayOf(min(p.latitude, q.latitude), min(p.longitude, q.longitude),
                                max(p.latitude, q.latitude), max(p.longitude, q.longitude)))
                        }
                    },
                )
            }) {
                val a = from
                val b = to
                if (a != null && b != null) {
                    val corner = Offset(min(a.x, b.x), min(a.y, b.y))
                    val box = Size(abs(a.x - b.x), abs(a.y - b.y))
                    drawRect(Color(0x330B5CAD), corner, box)
                    drawRect(Color(0xFF0B5CAD), corner, box, style = Stroke(3.dp.toPx()))
                }
            }
        }
    }
}
