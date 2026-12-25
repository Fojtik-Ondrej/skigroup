package cz.skigroup.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*

private const val DB_URL = "https://skigroup-48c3c-default-rtdb.europe-west1.firebasedatabase.app"

data class Member(
    val uid: String, val name: String, val lat: Double?, val lon: Double?, val kmh: Double,
    val battery: Int, val t: Long, val movedAt: Long,
)
data class Msg(val id: String, val uid: String, val name: String, val text: String, val t: Long, val sos: Boolean,
    val lat: Double?, val lon: Double?, val pin: String, val clear: Boolean)
data class MapPin(
    val id: String, val uid: String, val name: String, val title: String, val note: String,
    val lat: Double, val lon: Double, val t: Long, val poll: Boolean, val shared: Boolean, val votes: Map<String, Boolean>,
)

/** Kam se má aplikace přepnout (po klepnutí na oznámení nebo zprávu o špendlíku). */
object Nav {
    val tab = mutableStateOf(0)
    val page = mutableStateOf(0)
    val pin = mutableStateOf<String?>(null)
}

class SkiApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Zprávy napsané bez signálu se odešlou později.
        FirebaseDatabase.getInstance(DB_URL).setPersistenceEnabled(true)
        Group.attach(this)
    }
}

/** Živá data jedné skupiny. */
class Feed(val code: String) {
    val name = mutableStateOf("")
    val members = mutableStateOf<List<Member>>(emptyList())
    val chat = mutableStateOf<List<Msg>>(emptyList())
    val pins = mutableStateOf<List<MapPin>>(emptyList())
    val keepDays = mutableStateOf(0)
    var names = mapOf<String, String>()
    var locations = mapOf<String, DataSnapshot>()
    val listeners = mutableListOf<Pair<Query, ValueEventListener>>()
    val title get() = name.value.ifBlank { "Skupina $code" }
}

val GROUP_COLORS = listOf(0xFF2E8BDB, 0xFFE8641B, 0xFF2E9E5B, 0xFF8B2FC9, 0xFFD7263D, 0xFFD9A400, 0xFF0F9D9A, 0xFFDB4E9C)

object Group {
    /** Kód právě vybrané skupiny. */
    val code = mutableStateOf("")
    val feeds = mutableStateMapOf<String, Feed>()
    val connected = mutableStateOf(false)
    val error = mutableStateOf("")
    var foreground = false
    /** Čas vlastního nezrušeného SOS, jinak 0. */
    val sosAt = mutableStateOf(0L)

    private val none = Feed("")
    val active: Feed get() = feeds[code.value] ?: none
    val members get() = active.members
    val chat get() = active.chat
    val pins get() = active.pins
    val keepDays get() = active.keepDays
    val codes: List<String> get() = feeds.keys.sortedBy { feeds[it]?.title?.lowercase() }

    private lateinit var app: Context
    private val db get() = FirebaseDatabase.getInstance(DB_URL)
    private val colors = mutableStateMapOf<String, Int>()
    private val seen = mutableStateMapOf<String, Long>()
    private var lastSent: Pt? = null
    private var anchor: Pt? = null
    private var movedAt = 0L

    private fun prefs() = app.getSharedPreferences("skigroup", Context.MODE_PRIVATE)
    val uid get() = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val nick get() = prefs().getString("nick", "").orEmpty()
    private fun flag(k: String, default: Boolean = false) = prefs().getBoolean(k, default)
    private fun put(k: String, v: Boolean) = prefs().edit().putBoolean(k, v).commit()

    var sharing: Boolean
        get() = flag("share")
        set(v) { put("share", v); if (!v) stopSharing(feeds.keys) else lastSent = null }
    var notify: Boolean
        get() = flag("notify", true)
        set(v) { put("notify", v) }
    var notifyAll: Boolean
        get() = flag("notifyAll")
        set(v) { put("notifyAll", v) }
    var shareAll: Boolean
        get() = flag("shareAll")
        set(v) { put("shareAll", v); lastSent = null; if (!v) stopSharing(feeds.keys - code.value) }
    var sosAll: Boolean
        get() = flag("sosAll")
        set(v) { put("sosAll", v) }

    var background: Boolean
        get() = flag("background")
        set(v) { put("background", v) }
    var pinsAll: Boolean
        get() = flag("pinsAll")
        set(v) { put("pinsAll", v) }

    private fun ref(c: String) = db.getReference("groups").child(c)

    fun attach(c: Context) {
        app = c.applicationContext
        sosAt.value = prefs().getLong("sosAt", 0)
        val current = prefs().getString("code", "").orEmpty()
        val saved = prefs().getStringSet("groups", emptySet())!!.toMutableSet()
        if (current.isNotEmpty()) saved += current
        db.getReference(".info/connected").addValueEventListener(value { connected.value = it.value == true })
        if (uid.isEmpty()) return
        saved.forEach(::open)
        select(current.ifEmpty { saved.firstOrNull().orEmpty() })
    }

    fun select(c: String) {
        val old = code.value
        code.value = c
        prefs().edit().putString("code", c).apply()
        if (old != c && sharing && !shareAll && old.isNotEmpty()) stopSharing(listOf(old))
        lastSent = null
    }

    private fun value(block: (DataSnapshot) -> Unit) = object : ValueEventListener {
        override fun onDataChange(s: DataSnapshot) = block(s)
        override fun onCancelled(e: DatabaseError) { error.value = "Chyba skupiny: ${e.message}" }
    }

    fun online(on: Boolean) = if (on) db.goOnline() else db.goOffline()

    fun newCode() = (1..6).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")

    fun join(nick: String, wanted: String, create: Boolean, groupName: String = "", done: (String?) -> Unit) {
        val c = wanted.trim().uppercase()
        val me = nick.trim().take(20)
        if (me.isEmpty() || c.length != 6 || c.any { !it.isLetterOrDigit() }) return done("Vyplň přezdívku a šestimístný kód.")
        if (c in feeds) { select(c); return done(null) }
        FirebaseAuth.getInstance().signInAnonymously()
            .addOnFailureListener { done("Přihlášení se nepovedlo: ${it.message}") }
            .addOnSuccessListener {
                val member = ref(c).child("members").child(uid)
                member.setValue(mapOf("name" to me))
                    .addOnFailureListener { done("Připojení se nepovedlo: ${it.message}") }
                    .addOnSuccessListener {
                        ref(c).child("meta").get()
                            .addOnFailureListener { done("Připojení se nepovedlo: ${it.message}") }
                            .addOnSuccessListener { meta ->
                                if (!create && !meta.exists()) {
                                    member.removeValue()
                                    done("Skupina s tímto kódem neexistuje.")
                                } else {
                                    if (create) ref(c).child("meta").setValue(mapOf("keepDays" to 0, "name" to groupName.trim().take(30)))
                                    prefs().edit().putString("nick", me)
                                        .putStringSet("groups", (feeds.keys + c).toSet()).apply()
                                    markSeen(c, "chat", System.currentTimeMillis())
                                    markSeen(c, "pins", System.currentTimeMillis())
                                    open(c)
                                    select(c)
                                    done(null)
                                }
                            }
                    }
            }
    }

    fun leave(c: String) {
        val feed = feeds[c] ?: return
        stopSharing(listOf(c))
        feed.listeners.forEach { (q, l) -> q.removeEventListener(l) }
        ref(c).child("members").child(uid).removeValue()
        feeds.remove(c)
        prefs().edit().putStringSet("groups", feeds.keys.toSet()).apply()
        select(codes.firstOrNull().orEmpty())
        if (feeds.isEmpty()) put("share", false)
    }

    private fun open(c: String) {
        if (c.isEmpty() || c in feeds) return
        val feed = Feed(c)
        feeds[c] = feed
        colors[c] = prefs().getInt("color_$c", (feeds.size - 1) % GROUP_COLORS.size)
        listOf("chat", "pins").forEach { k ->
            if (!prefs().contains("seen_${c}_$k")) markSeen(c, k, System.currentTimeMillis())
            else seen["$c/$k"] = prefs().getLong("seen_${c}_$k", 0)
        }
        fun on(q: Query, block: (DataSnapshot) -> Unit) { feed.listeners += q to q.addValueEventListener(value(block)) }
        on(ref(c).child("members")) { s -> feed.names = s.children.associate { it.key!! to it.str("name") }; rebuild(feed) }
        on(ref(c).child("loc")) { s -> feed.locations = s.children.associateBy { it.key!! }; rebuild(feed) }
        on(ref(c).child("meta")) {
            feed.name.value = it.str("name")
            feed.keepDays.value = it.num("keepDays")?.toInt() ?: 0
            cleanUp(feed)
        }
        on(ref(c).child("chat").limitToLast(200)) { s ->
            feed.chat.value = s.children.map {
                Msg(it.key!!, it.str("uid"), it.str("name"), it.str("text"), it.long("t"),
                    it.child("sos").value == true, it.num("lat"), it.num("lon"), it.str("pin"), it.child("clear").value == true)
            }
            cleanUp(feed)
            feed.chat.value.forEach { announce(feed, it) }
        }
        on(ref(c).child("pins")) { s ->
            feed.pins.value = s.children.mapNotNull {
                MapPin(it.key!!, it.str("uid"), it.str("name"), it.str("title"), it.str("note"),
                    it.num("lat") ?: return@mapNotNull null, it.num("lon") ?: return@mapNotNull null, it.long("t"),
                    it.child("poll").value == true, it.child("shared").value == true,
                    it.child("votes").children.associate { v -> v.key!! to (v.value == true) })
            }
            cleanUp(feed)
            feed.pins.value.forEach { announce(feed, it) }
        }
    }

    private fun DataSnapshot.str(k: String) = child(k).value as? String ?: ""
    private fun DataSnapshot.num(k: String) = (child(k).value as? Number)?.toDouble()
    private fun DataSnapshot.long(k: String) = (child(k).value as? Number)?.toLong() ?: 0L

    private fun rebuild(f: Feed) {
        f.members.value = f.names.map { (id, name) ->
            val l = f.locations[id]
            Member(id, name, l?.num("lat"), l?.num("lon"), l?.num("kmh") ?: 0.0,
                l?.num("bat")?.toInt() ?: -1, l?.long("t") ?: 0, l?.long("moved") ?: 0)
        }.sortedBy { it.name.lowercase() }
    }

    private fun cleanUp(f: Feed) {
        val days = f.keepDays.value
        if (days <= 0) return
        val limit = System.currentTimeMillis() - days * 86_400_000L
        f.chat.value.filter { it.t in 1 until limit }.forEach { ref(f.code).child("chat").child(it.id).removeValue() }
        f.pins.value.filter { it.t in 1 until limit }.forEach { ref(f.code).child("pins").child(it.id).removeValue() }
    }

    // Barva skupiny (jen v tomto telefonu) a nepřečtené položky.
    fun color(c: String) = GROUP_COLORS[(colors[c] ?: 0) % GROUP_COLORS.size]
    fun setColor(c: String, i: Int) { colors[c] = i; prefs().edit().putInt("color_$c", i).apply() }
    fun rename(c: String, name: String) { ref(c).child("meta").child("name").setValue(name.trim().take(30)) }

    private fun markSeen(c: String, kind: String, t: Long) {
        if (t <= (seen["$c/$kind"] ?: 0)) return
        seen["$c/$kind"] = t
        prefs().edit().putLong("seen_${c}_$kind", t).apply()
    }
    fun readChat() = markSeen(code.value, "chat", chat.value.maxOfOrNull { it.t } ?: 0)
    fun readPins() = markSeen(code.value, "pins", pins.value.maxOfOrNull { it.t } ?: 0)
    fun unreadChat(c: String): Int {
        val since = seen["$c/chat"] ?: 0
        return feeds[c]?.chat?.value?.count { it.uid != uid && it.t > since } ?: 0
    }
    fun unreadPins(c: String): Int {
        val since = seen["$c/pins"] ?: 0
        return feeds[c]?.pins?.value?.count { it.uid != uid && it.t > since } ?: 0
    }
    fun unread(c: String) = unreadChat(c) + unreadPins(c)

    fun setKeepDays(d: Int) { ref(code.value).child("meta").child("keepDays").setValue(d) }
    fun clearChat() { ref(code.value).child("chat").removeValue() }

    private fun message(c: String, text: String, sos: Boolean, lat: Double?, lon: Double?, pin: String?, clear: Boolean = false) {
        ref(c).child("chat").push().setValue(mapOf(
            "uid" to uid, "name" to (feeds[c]?.names?.get(uid) ?: nick), "text" to text.take(500),
            "t" to ServerValue.TIMESTAMP, "sos" to sos, "lat" to lat, "lon" to lon, "pin" to pin, "clear" to clear,
        ))
    }

    fun deleteMessage(id: String) { ref(code.value).child("chat").child(id).removeValue() }

    fun send(text: String) {
        if (code.value.isNotEmpty() && text.isNotBlank()) message(code.value, text, false, null, null, null)
    }

    private fun setSosAt(t: Long) { sosAt.value = t; prefs().edit().putLong("sosAt", t).apply() }

    /** Začne poplach a vrátí jeho čas; poloha se může doplnit o chvíli později. */
    fun startSos(): Long {
        val t = System.currentTimeMillis()
        setSosAt(t)
        val targets = if (sosAll) feeds.keys.toSet() else setOf(code.value)
        prefs().edit().putStringSet("sosTargets", targets).apply()
        return t
    }

    private fun sosTargets() = prefs().getStringSet("sosTargets", emptySet())!!.filter { it in feeds }

    fun sos(started: Long, text: String, lat: Double?, lon: Double?) {
        if (sosAt.value != started) return   // poplach mezitím zrušen
        sosTargets().forEach { message(it, text, true, lat, lon, null) }
    }

    fun allClear() {
        sosTargets().forEach { message(it, "✅ Jsem v pořádku, poplach ruším.", false, null, null, null, true) }
        setSosAt(0)
    }

    fun addPin(title: String, note: String, lat: Double, lon: Double, poll: Boolean, everywhere: Boolean) {
        val id = ref(code.value).child("pins").push().key ?: return
        val targets = if (everywhere) feeds.keys.toList() else listOf(code.value)
        targets.forEach { c ->
            ref(c).child("pins").child(id).setValue(mapOf(
                "uid" to uid, "name" to (feeds[c]?.names?.get(uid) ?: nick), "title" to title.take(80), "note" to note.take(200),
                "lat" to lat, "lon" to lon, "poll" to poll, "shared" to everywhere, "t" to ServerValue.TIMESTAMP,
            ))
            message(c, "📍 $title" + if (note.isBlank()) "" else " – $note", false, null, null, id)
        }
    }

    /** Špendlík sdílený do všech skupin zmizí všude. */
    fun removePin(p: MapPin) {
        val targets = if (p.shared && p.uid == uid) feeds.keys.toList() else listOf(code.value)
        targets.forEach { ref(it).child("pins").child(p.id).removeValue() }
    }

    fun vote(pin: String, yes: Boolean, c: String = code.value) {
        if (c.isNotEmpty()) ref(c).child("pins").child(pin).child("votes").child(uid).setValue(yes)
    }

    fun battery(): Int = (app.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
        .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    /** Šetří data: posílá jen po posunu o 25 m (nejdříve po 10 s), jinak jednou za minutu. */
    fun publish(p: Pt) {
        if (code.value.isEmpty() || !sharing || uid.isEmpty()) return
        val a = anchor
        if (a == null || Analyzer.distance(a, p) > 30) { anchor = p; movedAt = p.t }
        val last = lastSent
        if (last != null) {
            val age = p.t - last.t
            if (age < 10_000 || (age < 60_000 && Analyzer.distance(last, p) < 25)) return
        }
        lastSent = p
        val data = mapOf(
            "lat" to p.lat, "lon" to p.lon, "kmh" to Math.round(p.speed * 3.6), "bat" to battery(),
            "t" to p.t, "moved" to movedAt,
        )
        val targets = if (shareAll) feeds.keys.toList() else listOf(code.value)
        targets.forEach { ref(it).child("loc").child(uid).setValue(data) }
    }

    private fun stopSharing(from: Collection<String>) {
        lastSent = null; anchor = null
        if (uid.isNotEmpty()) from.toList().filter { it.isNotEmpty() }.forEach { ref(it).child("loc").child(uid).removeValue() }
    }

    private fun announce(f: Feed, m: Msg) {
        if (m.uid == uid || !fresh(m.id, m.t)) return
        if (m.sos) show(f, m.id, "sos", "SOS: ${m.name}", m.text, 1) {
            setStyle(NotificationCompat.BigTextStyle().bigText(m.text))
        }
        else if (m.clear) show(f, m.id, "sos", "Poplach zrušen: ${m.name}", m.text, 1) {}
        else if (!m.text.startsWith("📍")) show(f, m.id, "chat", m.name, m.text, 1) {}
    }

    private fun announce(f: Feed, p: MapPin) {
        if (p.uid == uid || !fresh(p.id, p.t)) return
        show(f, p.id, "pins", "${p.name}: ${p.title}", p.note, 2) {
            if (p.poll) {
                addAction(0, "Přijdu", voteIntent(f.code, p.id, true))
                addAction(0, "Nepřijdu", voteIntent(f.code, p.id, false))
            }
        }
    }

    /** Oznámí jen nové položky, každou jednou. */
    private fun fresh(id: String, t: Long): Boolean {
        val known = prefs().getStringSet("seen", emptySet())!!
        if (id in known || System.currentTimeMillis() - t > 30 * 60_000) return false
        prefs().edit().putStringSet("seen", (known.toList().takeLast(300) + id).toSet()).apply()
        return true
    }

    private fun voteIntent(c: String, pin: String, yes: Boolean) = PendingIntent.getBroadcast(
        app, (c + pin + yes).hashCode(),
        Intent(app, VoteReceiver::class.java).putExtra("group", c).putExtra("pin", pin).putExtra("yes", yes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun show(f: Feed, id: String, channel: String, title: String, text: String, page: Int,
                     extra: NotificationCompat.Builder.() -> Unit) {
        val wanted = channel == "sos" || (notify && (notifyAll || f.code == code.value))
        if (foreground || !wanted) return
        val nm = app.getSystemService(NotificationManager::class.java)
        val name = when (channel) { "sos" -> "SOS"; "pins" -> "Špendlíky"; else -> "Chat" }
        nm.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(app, (f.code + id).hashCode(),
            Intent(app, MainActivity::class.java).putExtra("group", f.code).putExtra("page", page)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(id.hashCode(), NotificationCompat.Builder(app, channel).setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle(title).setContentText(text).setSubText(if (feeds.size > 1) f.title else null)
            .setContentIntent(open).setAutoCancel(true).apply(extra).build())
    }
}

class VoteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pin = intent.getStringExtra("pin") ?: return
        Group.vote(pin, intent.getBooleanExtra("yes", false), intent.getStringExtra("group").orEmpty())
        context.getSystemService(NotificationManager::class.java).cancel(pin.hashCode())
    }
}
