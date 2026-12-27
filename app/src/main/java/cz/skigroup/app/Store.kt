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
    /** Vyčištěná trasa pro mapu a statistiky; raw zůstává tak, jak ji telefon změřil. */
    fun load(c: Context, id: Long): List<Pt> = Clean.track(raw(c, id))
    fun raw(c: Context, id: Long): List<Pt> =
        file(c, id).takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { Pt.parse(it) }
    fun append(c: Context, id: Long, p: Pt) = file(c, id).appendText(p.csv() + "\n")
    fun delete(c: Context, id: Long) { file(c, id).delete(); setFolder(c, id, "") }

    /** Všechny složky včetně prázdných a nadřazených. */
    fun folders(c: Context): List<String> =
        (prefs(c).getStringSet("folders", emptySet())!! + ids(c).map { folder(c, it) })
            .filter { it.isNotEmpty() }
            .flatMap { path -> path.split("/").let { parts -> (1..parts.size).map { parts.take(it).joinToString("/") } } }
            .distinct().sorted()
    fun addFolder(c: Context, path: String) {
        val clean = path.split("/").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")
        if (clean.isNotEmpty()) prefs(c).edit().putStringSet("folders", prefs(c).getStringSet("folders", emptySet())!! + clean).apply()
    }
    /** Smaže složku; záznamy z ní se přesunou o úroveň výš. */
    fun removeFolder(c: Context, path: String) {
        val parent = path.substringBeforeLast("/", "")
        ids(c).filter { folder(c, it) == path || folder(c, it).startsWith("$path/") }.forEach { setFolder(c, it, parent) }
        val rest = prefs(c).getStringSet("folders", emptySet())!!.filter { it != path && !it.startsWith("$path/") }.toSet()
        prefs(c).edit().putStringSet("folders", rest).apply()
    }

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
    /** Čas pozastavení; 0, když se nepauzuje. */
    fun pausedAt(c: Context) = prefs(c).getLong("paused", 0L)
    fun setPausedAt(c: Context, t: Long) = prefs(c).edit().putLong("paused", t).commit()
    /** Další uložený bod má začít nový úsek trasy. */
    fun gapNext(c: Context) = prefs(c).getBoolean("gap", false)
    fun setGapNext(c: Context, on: Boolean) = prefs(c).edit().putBoolean("gap", on).commit()
}
