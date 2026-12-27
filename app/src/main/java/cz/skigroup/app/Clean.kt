package cz.skigroup.app

/**
 * Čištění odražené GPS. Surová data se nemění a počet bodů zůstává stejný (časy i indexy sedí),
 * jen se špatné polohy přesunou tam, kde člověk opravdu byl.
 */
object Clean {
    private const val SPIKE_M = 30.0
    private const val REST_M = 40.0
    private const val REST_MS = 120_000L

    fun track(p: List<Pt>): List<Pt> {
        if (p.size < 3) return p
        val out = p.toMutableList()
        // Části oddělené pauzou se čistí každá zvlášť.
        val cuts = listOf(0) + (1 until p.size).filter { p[it].gap } + p.size
        for (c in 1 until cuts.size) {
            val part = out.subList(cuts[c - 1], cuts[c])
            spikes(part)
            rests(part)
        }
        return out
    }

    /** Až tři body, které odskočí stranou a hned se vrátí. */
    private fun spikes(p: MutableList<Pt>) {
        var i = 1
        while (i < p.size - 1) {
            val a = p[i - 1]
            var fixed = 0
            for (n in 1..3) {
                if (i + n >= p.size) break
                val b = p[i + n]
                if (b.t - a.t > 60_000) break
                val away = (i until i + n).minOf { minOf(Analyzer.distance(a, p[it]), Analyzer.distance(b, p[it])) }
                if (away > SPIKE_M && Analyzer.distance(a, b) < away * 0.7) {
                    for (k in i until i + n) {
                        val f = if (b.t > a.t) (p[k].t - a.t).toDouble() / (b.t - a.t) else 0.5
                        p[k] = p[k].copy(lat = a.lat + (b.lat - a.lat) * f, lon = a.lon + (b.lon - a.lon) * f,
                            speed = (a.speed + b.speed) / 2)
                    }
                    fixed = n
                    break
                }
            }
            i += if (fixed > 0) fixed else 1
        }
    }

    /** Aspoň dvě minuty v okruhu pár desítek metrů (i s krátkými odskoky) je stání na jednom místě. */
    private fun rests(p: MutableList<Pt>) {
        var i = 0
        while (i < p.size - 1) {
            var lat = p[i].lat
            var lon = p[i].lon
            var alt = p[i].alt
            var inside = 1
            var last = i
            var j = i + 1
            while (j < p.size) {
                val d = Analyzer.distance(p[i].copy(lat = lat, lon = lon), p[j])
                if (d <= REST_M && kotlin.math.abs(p[j].alt - alt) <= 25) {
                    inside++
                    lat += (p[j].lat - lat) / inside
                    lon += (p[j].lon - lon) / inside
                    alt += (p[j].alt - alt) / inside
                    last = j
                } else if (p[j].t - p[last].t > REST_MS || d > 150 || kotlin.math.abs(p[j].alt - alt) > 25) break
                j++
            }
            if (p[last].t - p[i].t >= REST_MS) {
                for (k in i..last) p[k] = p[k].copy(lat = lat, lon = lon, alt = alt, speed = 0.0)
                i = last + 1
            } else i++
        }
    }
}
