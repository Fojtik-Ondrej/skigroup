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
    val pausedAt = mutableStateOf(0L)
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
    private var pauseAlt: Double? = null
    private var reminded = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) = result.locations.forEach(::onFix)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var started = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Služba běží, dokud se nahrává nebo sdílí poloha; po restartu systémem se stav čte z nastavení.
        when (intent?.action) {
            START -> if (Store.activeId(this) == 0L) {
                Store.setActiveId(this, System.currentTimeMillis())
                Store.setPausedAt(this, 0L)
                Store.setGapNext(this, false)
                if (Group.code.value.isNotEmpty()) Group.sharing = true
            }
            PAUSE -> if (Store.activeId(this) != 0L) {
                Store.setPausedAt(this, System.currentTimeMillis())
                pauseAlt = null
                reminded = false
            }
            RESUME -> if (Store.pausedAt(this) != 0L) {
                Store.setPausedAt(this, 0L)
                Store.setGapNext(this, true)
                lastMoveAt = System.currentTimeMillis()
            }
            STOP -> { Store.setActiveId(this, 0L); Store.setPausedAt(this, 0L); Group.sharing = false }
            DISCARD -> {
                val old = Store.activeId(this)
                id = 0L
                points.clear()
                Store.setActiveId(this, 0L)
                Store.setPausedAt(this, 0L)
                if (old != 0L) Store.delete(this, old)
                Group.sharing = false
            }
        }
        val active = Store.activeId(this)
        val paused = if (active != 0L) Store.pausedAt(this) else 0L
        val text = when {
            paused != 0L -> "Lyžování je pozastavené"
            active != 0L -> "Zaznamenávám lyžování"
            else -> "Sdílím polohu se skupinou"
        }
        try {
            ServiceCompat.startForeground(
                this, 1, notification(text, if (active == 0L) null else if (paused != 0L) RESUME else PAUSE),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active == 0L && !Group.sharing) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active != id) {
            if (id != 0L) publish()
            id = active
            points.clear()
            if (id != 0L) { points.addAll(Store.raw(this, id)); publish() }
        }
        Live.recording.value = id != 0L
        Live.pausedAt.value = paused
        if (paused == 0L) getSystemService(NotificationManager::class.java).cancel(REMINDER)
        if (!started) begin()
        power()
        return START_STICKY
    }

    private fun begin() {
        started = true
        lastMoveAt = System.currentTimeMillis()
        fused = LocationServices.getFusedLocationProviderClient(this)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "skigroup:rec").apply { setReferenceCounted(false) }
    }

    /** Nastaví GPS podle toho, jestli se nahrává, pauzuje nebo jen sdílí; při pauze bez sdílení ji vypne. */
    private fun power() {
        val paused = Live.pausedAt.value != 0L
        if (paused && !Group.sharing) {
            fused.removeLocationUpdates(callback)
            interval = 0L
            wake?.acquire(14 * 3600_000L)   // barometr hlídá, jestli nezapomněl pokračovat
            return
        }
        wake?.acquire(14 * 3600_000L)
        request(when { paused -> 20_000L; Store.mode(this) == GpsMode.LOW -> 10_000L; interval in 1L..6_000L -> interval; else -> 1_000L })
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
        if (l.accuracy > 100) return
        val gpsAlt = if (l.hasAltitude()) l.altitude else points.lastOrNull()?.alt ?: 0.0
        // Barometr měří změny výšky přesně, GPS ho jen pomalu srovnává na skutečnou nadmořskou výšku.
        val alt = baroAlt?.let { b ->
            val off = baroOffset?.let { it + (gpsAlt - b - it) * 0.02 } ?: (gpsAlt - b)
            baroOffset = off
            b + off
        } ?: gpsAlt
        val p = Pt(System.currentTimeMillis(), l.latitude, l.longitude, alt, l.speed.toDouble(), l.accuracy.toDouble())
        Live.last.value = p
        Group.publish(p)
        if (Live.pausedAt.value != 0L) return   // poloha se jen sdílí, nic se neukládá
        if (id != 0L && l.accuracy <= 40) {
            val saved = if (Store.gapNext(this) && points.isNotEmpty()) p.copy(gap = true) else p
            Store.setGapNext(this, false)
            points.add(saved); Store.append(this, id, saved)
        }
        else if (id == 0L) { points.add(p); if (points.size > 60) points.removeAt(0) }
        if (p.speed > 1.0) lastMoveAt = p.t
        if (id != 0L && p.t - lastStatsAt >= 5_000) publish()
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
        if (Live.pausedAt.value != 0L) {
            val from = pauseAlt ?: alt.also { pauseAlt = it }
            if (!reminded && abs(alt - from) > 30) { reminded = true; remind() }
            return
        }
        // Klesání po pauze probudí častější GPS dřív, než přijde další poloha.
        val anchor = baroAnchor ?: alt.also { baroAnchor = it }
        if (abs(alt - anchor) > 6) {
            baroAnchor = alt
            if (Live.pausedAt.value == 0L && interval > 6_000 && Store.mode(this) == GpsMode.AUTO) {
                lastMoveAt = System.currentTimeMillis()
                request(1_000L)
            }
        }
    }

    private fun remind() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("remind", "Připomenutí pauzy", NotificationManager.IMPORTANCE_HIGH))
        val resume = PendingIntent.getService(this, 2, Intent(this, RecorderService::class.java).setAction(RESUME), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(REMINDER, NotificationCompat.Builder(this, "remind")
            .setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle("Nezapomněl jsi pokračovat?")
            .setContentText("Měníš výšku, ale lyžování je pozastavené.")
            .setContentIntent(open).addAction(0, "Pokračovat", resume).setAutoCancel(true).build())
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun publish() {
        lastStatsAt = System.currentTimeMillis()
        val copy = Clean.track(points)
            .let { if (it === points) points.toList() else it }
        Live.points.value = copy
        Live.stats.value = Analyzer.stats(copy)
    }

    private fun notification(text: String, action: String?): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("rec", "Záznam", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "rec")
            .setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle("Skigroup")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .apply {
                if (action != null) addAction(0, if (action == PAUSE) "Pozastavit" else "Pokračovat",
                    PendingIntent.getService(this@RecorderService, if (action == PAUSE) 1 else 2,
                        Intent(this@RecorderService, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE))
            }
            .build()
    }

    override fun onDestroy() {
        if (started) {
            fused.removeLocationUpdates(callback)
            sensors.unregisterListener(this)
            wake?.takeIf { it.isHeld }?.release()
            if (id != 0L) publish()
        }
        getSystemService(NotificationManager::class.java).cancel(REMINDER)
        Live.recording.value = false
        Live.pausedAt.value = 0L
        super.onDestroy()
    }

    companion object {
        private const val REMINDER = 7
        const val START = "start"
        const val STOP = "stop"
        const val DISCARD = "discard"
        const val PAUSE = "pause"
        const val RESUME = "resume"
        const val REFRESH = "refresh"
    }
}
