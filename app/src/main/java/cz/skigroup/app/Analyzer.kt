package cz.skigroup.app

import kotlin.math.*

/** Jeden zaznamenaný bod. Čas v ms, výška v m, rychlost v m/s, přesnost v m. */
data class Pt(val t: Long, val lat: Double, val lon: Double, val alt: Double, val speed: Double, val acc: Double,
    /** První bod po pozastavení: s předchozím ho nic nespojuje. */
    val gap: Boolean = false) {
    fun csv() = "$t,$lat,$lon,$alt,$speed,$acc" + if (gap) ",g" else ""
    companion object {
        fun parse(s: String): Pt? {
            val p = s.split(",")
            if (p.size != 6 && p.size != 7) return null
            return Pt(
                p[0].toLongOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null,
                p[2].toDoubleOrNull() ?: return null, p[3].toDoubleOrNull() ?: return null,
                p[4].toDoubleOrNull() ?: return null, p[5].toDoubleOrNull() ?: return null, p.size == 7,
            )
        }
    }
}

enum class Kind { SKI, LIFT, OTHER }

data class Stats(
    val runs: Int = 0, val lifts: Int = 0,
    val skiM: Double = 0.0, val totalM: Double = 0.0,
    val dropM: Double = 0.0, val maxKmh: Double = 0.0, val avgSkiKmh: Double = 0.0,
    val skiMs: Long = 0, val liftMs: Long = 0, val durationMs: Long = 0,
    val maxAlt: Double = 0.0, val minAlt: Double = 0.0,
    val longestRunM: Double = 0.0,
)

object Analyzer {
    private const val WINDOW_MS = 20_000L
    private const val MIN_VERTICAL = 30.0

    fun distance(a: Pt, b: Pt): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(min(1.0, sqrt(h)))
    }

    /** kinds[i] popisuje úsek mezi bodem i-1 a i; kinds[0] je vždy OTHER. */
    fun classify(p: List<Pt>): List<Kind> {
        // Části oddělené pauzou se posuzují každá zvlášť.
        val cuts = listOf(0) + (1 until p.size).filter { p[it].gap } + p.size
        return (1 until cuts.size).flatMap { classifyPart(p.subList(cuts[it - 1], cuts[it])) }
    }

    private fun classifyPart(p: List<Pt>): List<Kind> {
        val out = MutableList(p.size) { Kind.OTHER }
        var lo = 0
        var hi = 0
        for (i in 1 until p.size) {
            val mid = (p[i - 1].t + p[i].t) / 2
            while (lo < i - 1 && p[lo + 1].t <= mid - WINDOW_MS / 2) lo++
            if (hi < i) hi = i
            while (hi < p.size - 1 && p[hi].t < mid + WINDOW_MS / 2) hi++
            val sec = (p[hi].t - p[lo].t) / 1000.0
            if (sec <= 0) continue
            val vert = (p[hi].alt - p[lo].alt) / sec          // m/s nahoru
            val horiz = distance(p[lo], p[hi]) / sec
            out[i] = when {
                vert > 0.4 && horiz > 0.7 -> Kind.LIFT
                vert < -0.3 && horiz > 1.5 -> Kind.SKI
                else -> Kind.OTHER
            }
        }
        return smooth(p, out)
    }

    /** Krátké zastávky a rovinky uvnitř jednoho sjezdu nebo jízdy lanovkou je nerozdělí. */
    private fun smooth(p: List<Pt>, k: MutableList<Kind>): List<Kind> {
        var last = -1
        for (i in 1 until k.size) {
            if (k[i] == Kind.OTHER) continue
            if (last >= 0 && i - last > 1 && k[last] == k[i]) {
                val gap = p[i - 1].t - p[last].t
                val limit = if (k[i] == Kind.LIFT) 300_000L else 120_000L
                if (gap <= limit) for (j in last + 1 until i) k[j] = k[i]
            }
            last = i
        }
        return k
    }

    fun stats(p: List<Pt>, kinds: List<Kind> = classify(p)): Stats {
        if (p.size < 2) return Stats()
        val k = kinds.toMutableList()
        var runs = 0
        var lifts = 0
        var drop = 0.0
        // Úseky s malým převýšením nejsou skutečný sjezd ani lanovka.
        var i = 1
        while (i < k.size) {
            var j = i
            while (j + 1 < k.size && k[j + 1] == k[i]) j++
            val dh = p[j].alt - p[i - 1].alt
            if (k[i] == Kind.SKI) {
                if (-dh >= MIN_VERTICAL) { runs++; drop += -dh } else for (x in i..j) k[x] = Kind.OTHER
            } else if (k[i] == Kind.LIFT) {
                if (dh >= MIN_VERTICAL) lifts++ else for (x in i..j) k[x] = Kind.OTHER
            }
            i = j + 1
        }
        var ski = 0.0
        var total = 0.0
        var skiMs = 0L
        var liftMs = 0L
        var max = 0.0
        var paused = 0L
        var run = 0.0
        var longest = 0.0
        for (n in 1 until p.size) {
            if (p[n].gap || k[n] != Kind.SKI) run = 0.0
            if (p[n].gap) { paused += p[n].t - p[n - 1].t; continue }
            val d = distance(p[n - 1], p[n])
            val dt = p[n].t - p[n - 1].t
            val moving = d > 2.0 || p[n].speed > 0.7   // šum GPS při stání se nepočítá
            if (moving) total += d
            when (k[n]) {
                Kind.SKI -> {
                    ski += d; skiMs += dt
                    run += d; longest = maxOf(longest, run)
                    if (p[n].acc <= 25 && p[n].speed < 45) max = maxOf(max, p[n].speed)
                }
                Kind.LIFT -> liftMs += dt
                Kind.OTHER -> {}
            }
        }
        return Stats(
            runs, lifts, ski, total, drop, max * 3.6,
            if (skiMs > 0) ski / (skiMs / 1000.0) * 3.6 else 0.0,
            skiMs, liftMs, p.last().t - p.first().t - paused,
            p.maxOf { it.alt }, p.minOf { it.alt }, longest,
        )
    }
}
