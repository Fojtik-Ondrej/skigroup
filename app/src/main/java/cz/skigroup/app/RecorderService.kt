package cz.skigroup.app

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.*
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.*
import kotlin.math.abs

/** Stav probíhajícího záznamu, který sleduje obrazovka. */
object Live {
    val recording = mutableStateOf(false)
    val points = mutableStateOf<List<Pt>>(emptyList())
    val stats = mutableStateOf(Stats())
    val last = mutableStateOf<Pt?>(null)
}

class RecorderService : Service(), SensorEventListener {
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var sensors: SensorManager
    private var wake: PowerManager.WakeLock? = null
    private var id = 0L
    private val points = ArrayList<Pt>()
    private var interval = 0L
    private var baroAlt: Double? = null
    private var baroOffset: Double? = null
    private var baroAnchor: Double? = null
    private var lastMoveAt = 0L
    private var lastStatsAt = 0L

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) = result.locations.forEach(::onFix)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Store.setActiveId(this, 0L)
            stopSelf()
            return START_NOT_STICKY
        }
        if (id != 0L) return START_STICKY
        // Po restartu systémem (intent == null) pokračuje rozdělané lyžování.
        id = Store.activeId(this).takeIf { it != 0L } ?: System.currentTimeMillis()
        try {
            ServiceCompat.startForeground(
                this, 1, notification("Zaznamenávám lyžování"),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        Store.setActiveId(this, id)
        points.clear()
        points.addAll(Store.load(this, id))
        lastMoveAt = System.currentTimeMillis()
        Live.recording.value = true
        publish()

        fused = LocationServices.getFusedLocationProviderClient(this)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "skigroup:rec").apply { acquire(14 * 3600_000L) }
        request(when (Store.mode(this)) { GpsMode.LOW -> 10_000L; else -> 1_000L })
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun request(ms: Long) {
        if (ms == interval) return
        interval = ms
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, ms)
            .setMinUpdateIntervalMillis(ms / 2).build()
        fused.removeLocationUpdates(callback)
        try {
            fused.requestLocationUpdates(req, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            stopSelf()
        }
    }

    private fun onFix(l: Location) {
        if (l.accuracy > 40) return
        val gpsAlt = if (l.hasAltitude()) l.altitude else points.lastOrNull()?.alt ?: 0.0
        // Barometr měří změny výšky přesně, GPS ho jen pomalu srovnává na skutečnou nadmořskou výšku.
        val alt = baroAlt?.let { b ->
            val off = baroOffset?.let { it + (gpsAlt - b - it) * 0.02 } ?: (gpsAlt - b)
            baroOffset = off
            b + off
        } ?: gpsAlt
        val p = Pt(System.currentTimeMillis(), l.latitude, l.longitude, alt, l.speed.toDouble(), l.accuracy.toDouble())
        points.add(p)
        Store.append(this, id, p)
        Live.last.value = p
        if (p.speed > 1.0) lastMoveAt = p.t
        if (p.t - lastStatsAt >= 5_000) publish()
        if (Store.mode(this) == GpsMode.AUTO) adapt(p)
    }

    private fun adapt(p: Pt) {
        val recent = points.takeLast(40).filter { p.t - it.t <= 30_000 }
        val rising = recent.size > 2 && p.alt - recent.first().alt > 8 && p.speed in 0.7..7.0
        request(
            when {
                p.t - lastMoveAt > 120_000 -> 20_000L   // oběd, fronta
                rising -> 6_000L                        // lanovka
                else -> 1_000L
            },
        )
    }

    override fun onSensorChanged(e: SensorEvent) {
        val raw = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, e.values[0]).toDouble()
        val alt = baroAlt?.let { it + (raw - it) * 0.15 } ?: raw
        baroAlt = alt
        // Klesání po pauze probudí častější GPS dřív, než přijde další poloha.
        val anchor = baroAnchor ?: alt.also { baroAnchor = it }
        if (abs(alt - anchor) > 6) {
            baroAnchor = alt
            if (id != 0L && interval > 6_000 && Store.mode(this) == GpsMode.AUTO) {
                lastMoveAt = System.currentTimeMillis()
                request(1_000L)
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun publish() {
        lastStatsAt = System.currentTimeMillis()
        val copy = points.toList()
        Live.points.value = copy
        Live.stats.value = Analyzer.stats(copy)
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("rec", "Záznam", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "rec")
            .setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle("Skigroup")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        if (id != 0L) {
            fused.removeLocationUpdates(callback)
            sensors.unregisterListener(this)
            wake?.takeIf { it.isHeld }?.release()
            publish()
        }
        Live.recording.value = false
        super.onDestroy()
    }

    companion object { const val STOP = "stop" }
}
