package cz.skigroup.app

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.*
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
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

private fun speedColor(kmh: Double) = when {
    kmh < 15 -> "#2E9E5B"
    kmh < 30 -> "#E0B000"
    kmh < 50 -> "#F07020"
    else -> "#D7263D"
}

private fun line(a: Pt, b: Pt, color: String) = JSONObject()
    .put("type", "Feature")
    .put("properties", JSONObject().put("color", color))
    .put("geometry", JSONObject().put("type", "LineString")
        .put("coordinates", JSONArray().put(JSONArray().put(a.lon).put(a.lat)).put(JSONArray().put(b.lon).put(b.lat))))

private fun collection(f: JSONArray) = JSONObject().put("type", "FeatureCollection").put("features", f).toString()

private fun trackJson(p: List<Pt>): String {
    val kinds = Analyzer.classify(p)
    val f = JSONArray()
    for (i in 1 until p.size) {
        val color = if (kinds[i] == Kind.LIFT) "#6B7280" else speedColor(p[i].speed * 3.6)
        f.put(line(p[i - 1], p[i], color))
    }
    return collection(f)
}

private fun pisteFile(c: Context) = File(c.filesDir, "pistes.geojson")

/** Stáhne sjezdovky a lanovky z OpenStreetMap a uloží je pro použití bez internetu. */
private fun downloadPistes(c: Context, b: DoubleArray) {
    val box = "${b[0]},${b[1]},${b[2]},${b[3]}"
    val query = "[out:json][timeout:60];(way[\"piste:type\"=\"downhill\"]($box);way[\"aerialway\"]($box););out geom;"
    val con = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
    con.requestMethod = "POST"
    con.doOutput = true
    con.connectTimeout = 20_000
    con.readTimeout = 90_000
    con.setRequestProperty("User-Agent", "Skigroup/0.1")
    con.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
    val elements = JSONObject(con.inputStream.bufferedReader().readText()).getJSONArray("elements")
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
        f.put(JSONObject().put("type", "Feature").put("properties", JSONObject().put("color", color))
            .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coords)))
    }
    pisteFile(c).writeText(collection(f))
}

/** Stáhne podklad mapy a sjezdovky pro Szczyrk. Zprávy o průběhu vrací na hlavním vlákně. */
fun downloadOffline(c: Context, report: (String) -> Unit) {
    MapLibre.getInstance(c)
    val main = Handler(Looper.getMainLooper())
    report("Stahuji sjezdovky…")
    Thread {
        val pistes = runCatching { downloadPistes(c.applicationContext, SZCZYRK) }.isSuccess
        main.post {
            val note = if (pistes) "" else " (sjezdovky se stáhnout nepodařilo, zkus to znovu)"
            val bounds = LatLngBounds.from(SZCZYRK[2], SZCZYRK[3], SZCZYRK[0], SZCZYRK[1])
            val def = OfflineTilePyramidRegionDefinition(STYLE, bounds, 9.0, 15.0, c.resources.displayMetrics.density)
            OfflineManager.getInstance(c).createOfflineRegion(def, "szczyrk".toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) {
                    offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                        override fun onStatusChanged(status: OfflineRegionStatus) {
                            if (status.isComplete) report("Mapa Szczyrku je stažená$note")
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

@Composable
fun TrackMap(points: List<Pt>, here: Pt?, modifier: Modifier = Modifier, onPick: (Pt?) -> Unit = {}) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centered by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(points)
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
            m.cameraPosition = org.maplibre.android.camera.CameraPosition.Builder()
                .target(LatLng(49.715, 19.02)).zoom(12.0).build()
            m.addOnMapClickListener { at ->
                val tap = Pt(0, at.latitude, at.longitude, 0.0, 0.0, 0.0)
                val near = current.minByOrNull { Analyzer.distance(it, tap) }
                onPick(near?.takeIf { Analyzer.distance(it, tap) < 60 })
                true
            }
            m.setStyle(STYLE) { s ->
                fun layer(id: String, width: Float, opacity: Float) {
                    s.addSource(GeoJsonSource(id))
                    s.addLayer(LineLayer(id, id).withProperties(
                        lineColor(Expression.get("color")), lineWidth(width), lineOpacity(opacity),
                        lineCap(Property.LINE_CAP_ROUND)))
                }
                layer("pistes", 3f, 0.45f)
                layer("track", 5f, 1f)
                layer("me", 16f, 1f)
                pisteFile(context).takeIf { it.exists() }?.let { (s.getSource("pistes") as GeoJsonSource).setGeoJson(it.readText()) }
                style = s
            }
        }
    }
    LaunchedEffect(style, points, here) {
        val s = style ?: return@LaunchedEffect
        (s.getSource("track") as? GeoJsonSource)?.setGeoJson(trackJson(points))
        val me = here?.let { JSONArray().put(line(it, it.copy(lat = it.lat + 0.0000001), "#0B5CAD")) } ?: JSONArray()
        (s.getSource("me") as? GeoJsonSource)?.setGeoJson(collection(me))
        val target = here ?: points.firstOrNull()
        if (!centered && target != null) {
            map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.lat, target.lon), 14.0))
            centered = true
        }
    }
    AndroidView(factory = { view }, modifier = modifier)
}
