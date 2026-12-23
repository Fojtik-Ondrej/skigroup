package cz.skigroup.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*

private const val DB_URL = "https://skigroup-48c3c-default-rtdb.europe-west1.firebasedatabase.app"

data class Member(
    val uid: String, val name: String, val lat: Double?, val lon: Double?, val kmh: Double,
    val battery: Int, val t: Long, val movedAt: Long,
)
data class Msg(val id: String, val uid: String, val name: String, val text: String, val t: Long, val sos: Boolean, val lat: Double?, val lon: Double?)
data class MapPin(
    val id: String, val uid: String, val name: String, val title: String, val note: String,
    val lat: Double, val lon: Double, val t: Long, val poll: Boolean, val votes: Map<String, Boolean>,
)

class SkiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Zprávy napsané bez signálu se odešlou později.
        FirebaseDatabase.getInstance(DB_URL).setPersistenceEnabled(true)
        Group.attach(this)
    }
}

object Group {
    val code = mutableStateOf("")
    val members = mutableStateOf<List<Member>>(emptyList())
    val chat = mutableStateOf<List<Msg>>(emptyList())
    val pins = mutableStateOf<List<MapPin>>(emptyList())
    val keepDays = mutableStateOf(0)
    val connected = mutableStateOf(false)
    val error = mutableStateOf("")
    var foreground = false

    private lateinit var app: Context
    private val db get() = FirebaseDatabase.getInstance(DB_URL)
    private val listeners = mutableListOf<Pair<Query, ValueEventListener>>()
    private var names = mapOf<String, String>()
    private var locations = mapOf<String, DataSnapshot>()
    private var lastSent: Pt? = null
    private var anchor: Pt? = null
    private var movedAt = 0L

    private fun prefs() = app.getSharedPreferences("skigroup", Context.MODE_PRIVATE)
    val uid get() = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val nick get() = prefs().getString("nick", "").orEmpty()
    var sharing: Boolean
        get() = prefs().getBoolean("share", false)
        set(v) { prefs().edit().putBoolean("share", v).commit(); if (!v) stopSharing() }
    var notify: Boolean
        get() = prefs().getBoolean("notify", true)
        set(v) { prefs().edit().putBoolean("notify", v).apply() }

    private fun ref(c: String = code.value) = db.getReference("groups").child(c)

    fun attach(c: Context) {
        app = c.applicationContext
        code.value = prefs().getString("code", "").orEmpty()
        db.getReference(".info/connected").addValueEventListener(value { connected.value = it.value == true })
        if (code.value.isNotEmpty() && uid.isNotEmpty()) listen()
    }

    private fun value(block: (DataSnapshot) -> Unit) = object : ValueEventListener {
        override fun onDataChange(s: DataSnapshot) = block(s)
        override fun onCancelled(e: DatabaseError) { error.value = "Chyba skupiny: ${e.message}" }
    }

    fun online(on: Boolean) = if (on) db.goOnline() else db.goOffline()

    fun newCode() = (1..6).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")

    fun join(nick: String, wanted: String, create: Boolean, done: (String?) -> Unit) {
        val c = wanted.trim().uppercase()
        if (nick.isBlank() || c.length != 6 || c.any { !it.isLetterOrDigit() }) return done("Vyplň přezdívku a šestimístný kód.")
        FirebaseAuth.getInstance().signInAnonymously()
            .addOnFailureListener { done("Přihlášení se nepovedlo: ${it.message}") }
            .addOnSuccessListener {
                val me = ref(c).child("members").child(uid)
                me.setValue(mapOf("name" to nick.trim().take(20)))
                    .addOnFailureListener { done("Připojení se nepovedlo: ${it.message}") }
                    .addOnSuccessListener {
                        ref(c).child("meta").get()
                            .addOnFailureListener { done("Připojení se nepovedlo: ${it.message}") }
                            .addOnSuccessListener { meta ->
                                if (!create && !meta.exists()) {
                                    me.removeValue()
                                    done("Skupina s tímto kódem neexistuje.")
                                } else {
                                    if (create) ref(c).child("meta").setValue(mapOf("keepDays" to 0))
                                    prefs().edit().putString("code", c).putString("nick", nick.trim().take(20)).apply()
                                    code.value = c
                                    listen()
                                    done(null)
                                }
                            }
                    }
            }
    }

    fun leave() {
        stopSharing()
        prefs().edit().putBoolean("share", false).remove("code").apply()
        listeners.forEach { (q, l) -> q.removeEventListener(l) }
        listeners.clear()
        ref().child("members").child(uid).removeValue()
        code.value = ""
        members.value = emptyList(); chat.value = emptyList(); pins.value = emptyList()
        names = emptyMap(); locations = emptyMap()
    }

    private fun listen() {
        if (listeners.isNotEmpty()) return
        fun on(q: Query, block: (DataSnapshot) -> Unit) { listeners += q to q.addValueEventListener(value(block)) }
        on(ref().child("members")) { s -> names = s.children.associate { it.key!! to it.str("name") }; rebuild() }
        on(ref().child("loc")) { s -> locations = s.children.associateBy { it.key!! }; rebuild() }
        on(ref().child("meta").child("keepDays")) { keepDays.value = (it.value as? Number)?.toInt() ?: 0; cleanUp() }
        on(ref().child("chat").limitToLast(200)) { s ->
            chat.value = s.children.map {
                Msg(it.key!!, it.str("uid"), it.str("name"), it.str("text"), it.long("t"),
                    it.child("sos").value == true, it.num("lat"), it.num("lon"))
            }
            cleanUp()
            chat.value.forEach(::announce)
        }
        on(ref().child("pins")) { s ->
            pins.value = s.children.mapNotNull {
                MapPin(it.key!!, it.str("uid"), it.str("name"), it.str("title"), it.str("note"),
                    it.num("lat") ?: return@mapNotNull null, it.num("lon") ?: return@mapNotNull null, it.long("t"),
                    it.child("poll").value == true,
                    it.child("votes").children.associate { v -> v.key!! to (v.value == true) })
            }
            cleanUp()
            pins.value.forEach(::announce)
        }
    }

    private fun DataSnapshot.str(k: String) = child(k).value as? String ?: ""
    private fun DataSnapshot.num(k: String) = (child(k).value as? Number)?.toDouble()
    private fun DataSnapshot.long(k: String) = (child(k).value as? Number)?.toLong() ?: 0L

    private fun rebuild() {
        members.value = names.map { (id, name) ->
            val l = locations[id]
            Member(id, name, l?.num("lat"), l?.num("lon"), l?.num("kmh") ?: 0.0,
                l?.num("bat")?.toInt() ?: -1, l?.long("t") ?: 0, l?.long("moved") ?: 0)
        }.sortedBy { it.name.lowercase() }
    }

    private fun cleanUp() {
        val days = keepDays.value
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 86_400_000L
        chat.value.filter { it.t in 1 until limit }.forEach { ref().child("chat").child(it.id).removeValue() }
        pins.value.filter { it.t in 1 until limit }.forEach { ref().child("pins").child(it.id).removeValue() }
    }

    fun setKeepDays(d: Int) { ref().child("meta").child("keepDays").setValue(d) }
    fun clearChat() { ref().child("chat").removeValue() }

    fun send(text: String, sos: Boolean = false, lat: Double? = null, lon: Double? = null) {
        if (code.value.isEmpty() || text.isBlank()) return
        ref().child("chat").push().setValue(mapOf(
            "uid" to uid, "name" to nick, "text" to text.take(500), "t" to ServerValue.TIMESTAMP,
            "sos" to sos, "lat" to lat, "lon" to lon,
        ))
    }

    fun addPin(title: String, note: String, lat: Double, lon: Double, poll: Boolean) {
        ref().child("pins").push().setValue(mapOf(
            "uid" to uid, "name" to nick, "title" to title.take(80), "note" to note.take(200),
            "lat" to lat, "lon" to lon, "poll" to poll, "t" to ServerValue.TIMESTAMP,
        ))
        send("📍 $title" + if (note.isBlank()) "" else " – $note")
    }

    fun removePin(id: String) { ref().child("pins").child(id).removeValue() }
    fun vote(pin: String, yes: Boolean) {
        if (code.value.isNotEmpty()) ref().child("pins").child(pin).child("votes").child(uid).setValue(yes)
    }

    fun battery(): Int = (app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    /** Šetří data: posílá jen po posunu o 25 m (nejdříve po 10 s), jinak jednou za minutu. */
    fun publish(p: Pt, force: Boolean = false) {
        if (code.value.isEmpty() || !sharing || uid.isEmpty()) return
        val a = anchor
        if (a == null || Analyzer.distance(a, p) > 30) { anchor = p; movedAt = p.t }
        val last = lastSent
        if (!force && last != null) {
            val age = p.t - last.t
            if (age < 10_000 || (age < 60_000 && Analyzer.distance(last, p) < 25)) return
        }
        lastSent = p
        ref().child("loc").child(uid).setValue(mapOf(
            "lat" to p.lat, "lon" to p.lon, "kmh" to Math.round(p.speed * 3.6), "bat" to battery(),
            "t" to p.t, "moved" to movedAt,
        ))
    }

    private fun stopSharing() {
        lastSent = null; anchor = null
        if (code.value.isNotEmpty() && uid.isNotEmpty()) ref().child("loc").child(uid).removeValue()
    }

    private fun announce(m: Msg) {
        if (m.uid == uid || !fresh(m.id, m.t)) return
        if (m.sos) show(m.id, "sos", "SOS: ${m.name}", m.text) {}
        else if (!m.text.startsWith("📍")) show(m.id, "chat", m.name, m.text) {}
    }

    private fun announce(p: MapPin) {
        if (p.uid == uid || !fresh(p.id, p.t)) return
        show(p.id, "pins", "${p.name}: ${p.title}", p.note) {
            if (p.poll) {
                addAction(0, "Přijdu", voteIntent(p.id, true))
                addAction(0, "Nepřijdu", voteIntent(p.id, false))
            }
        }
    }

    /** Oznámí jen nové položky, každou jednou. */
    private fun fresh(id: String, t: Long): Boolean {
        val seen = prefs().getStringSet("seen", emptySet())!!
        if (id in seen || System.currentTimeMillis() - t > 30 * 60_000) return false
        prefs().edit().putStringSet("seen", (seen.toList().takeLast(300) + id).toSet()).apply()
        return true
    }

    private fun voteIntent(pin: String, yes: Boolean) = PendingIntent.getBroadcast(
        app, (pin + yes).hashCode(),
        Intent(app, VoteReceiver::class.java).putExtra("pin", pin).putExtra("yes", yes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun show(id: String, channel: String, title: String, text: String, extra: NotificationCompat.Builder.() -> Unit) {
        if (foreground || (!notify && channel != "sos")) return
        val nm = app.getSystemService(NotificationManager::class.java)
        val name = when (channel) { "sos" -> "SOS"; "pins" -> "Špendlíky"; else -> "Chat" }
        nm.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(id.hashCode(), NotificationCompat.Builder(app, channel).setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(true).apply(extra).build())
    }
}

class VoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pin = intent.getStringExtra("pin") ?: return
        Group.vote(pin, intent.getBooleanExtra("yes", false))
        context.getSystemService(NotificationManager::class.java).cancel(pin.hashCode())
    }
}
