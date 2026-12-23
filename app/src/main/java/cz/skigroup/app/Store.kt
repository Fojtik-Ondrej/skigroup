package cz.skigroup.app

import android.content.Context
import java.io.File

enum class GpsMode(val label: String) { AUTO("Automaticky"), LOW("Málo"), HIGH("Hodně") }

/** Každé lyžování je jeden soubor; body se přidávají průběžně, takže o ně pád aplikace nepřipraví. */
object Store {
    private fun dir(c: Context) = File(c.filesDir, "days").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("skigroup", Context.MODE_PRIVATE)

    fun file(c: Context, id: Long) = File(dir(c), "$id.csv")
    fun ids(c: Context): List<Long> =
        dir(c).listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".csv").toLongOrNull() }.sortedDescending()
    fun load(c: Context, id: Long): List<Pt> =
        file(c, id).takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { Pt.parse(it) }
    fun append(c: Context, id: Long, p: Pt) = file(c, id).appendText(p.csv() + "\n")
    fun delete(c: Context, id: Long) { file(c, id).delete(); setFolder(c, id, "") }

    /** Složka dne jako cesta, např. "Lyže/Alpy 2027"; prázdná je hlavní. */
    fun folder(c: Context, id: Long) = prefs(c).getString("folder_$id", "").orEmpty()
    fun setFolder(c: Context, id: Long, path: String) {
        val clean = path.split("/").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")
        prefs(c).edit().putString("folder_$id", clean).apply()
    }

    fun mode(c: Context) = GpsMode.valueOf(prefs(c).getString("gps", GpsMode.AUTO.name)!!)
    fun setMode(c: Context, m: GpsMode) = prefs(c).edit().putString("gps", m.name).apply()
    fun activeId(c: Context) = prefs(c).getLong("active", 0L)
    fun setActiveId(c: Context, id: Long) = prefs(c).edit().putLong("active", id).commit()
}
