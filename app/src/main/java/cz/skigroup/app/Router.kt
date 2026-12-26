package cz.skigroup.app

import java.util.PriorityQueue
import kotlin.math.*

data class Pos(val lat: Double, val lon: Double) {
    fun to(o: Pos): Double {
        val x = Math.toRadians(o.lon - lon) * cos(Math.toRadians((lat + o.lat) / 2))
        val y = Math.toRadians(o.lat - lat)
        return 6371000.0 * sqrt(x * x + y * y)
    }
}

/** Jedna sjezdovka, spojka nebo lanovka z OpenStreetMap, body v pořadí jízdy. */
data class Way(val id: Int, val points: List<Pos>, val lift: Boolean, val type: String, val diff: String,
    val name: String, val ref: String, val oneway: Boolean)

data class RouteOptions(val blue: Boolean = true, val red: Boolean = true, val black: Boolean = false,
    val unknown: Boolean = false, val drag: Boolean = true,
    /** Rychlost sjezdu v m/s pro výběr trasy a odhad času. */
    val speed: Double = 20 / 3.6)

data class Leg(val way: Way?, val points: List<Pos>, val meters: Double)

val DRAG_LIFTS = setOf("t-bar", "j-bar", "platter", "drag_lift", "rope_tow")
private val TWO_WAY = setOf("cable_car", "gondola", "mixed_lift", "funicular")
private val NOT_RIDEABLE = setOf("station", "pylon", "goods", "zip_line", "explosive")

fun allowed(w: Way, o: RouteOptions): Boolean = when {
    w.lift -> w.type !in NOT_RIDEABLE && (o.drag || w.type !in DRAG_LIFTS)
    w.type == "connection" -> true
    w.diff == "novice" || w.diff == "easy" -> o.blue
    w.diff == "intermediate" -> o.red
    w.diff == "advanced" || w.diff == "expert" || w.diff == "freeride" -> o.black
    else -> o.unknown
}

/** Čekání na lanovku v sekundách. */
private const val QUEUE = 180.0

/** Odhad doby jednoho kroku v sekundách. */
fun seconds(w: Way?, meters: Double, speed: Double): Double = when {
    w == null -> meters / 1.0
    !w.lift -> meters / speed
    else -> QUEUE + meters / when (w.type) {
        "gondola", "cable_car", "mixed_lift", "funicular" -> 5.0
        "chair_lift" -> 3.5
        "magic_carpet" -> 0.7
        else -> 2.5
    }
}

/** Doplní body, aby se dalo přestoupit i uprostřed dlouhého rovného úseku. */
private fun densify(p: List<Pos>): List<Pos> = listOf(p.first()) + (1 until p.size).flatMap { i ->
    val a = p[i - 1]
    val b = p[i]
    val n = ceil(a.to(b) / 25).toInt().coerceAtLeast(1)
    (1..n).map { k -> if (k == n) b else Pos(a.lat + (b.lat - a.lat) * k / n, a.lon + (b.lon - a.lon) * k / n) }
}

private class Edge(val to: Int, val cost: Double, val way: Way?, val points: List<Pos>)

/** Nejrychlejší trasa; null, když se při zadaných omezeních nikam dojet nedá. */
fun findRoute(ways: List<Way>, start: Pos, goal: Pos, options: RouteOptions): List<Leg>? {
    val nodes = ArrayList<Pos>()
    val index = HashMap<Pos, Int>()
    val edges = ArrayList<MutableList<Edge>>()
    fun node(p: Pos) = index.getOrPut(p) { nodes.add(p); edges.add(mutableListOf()); nodes.size - 1 }
    fun length(p: List<Pos>) = (1 until p.size).sumOf { p[it - 1].to(p[it]) }
    fun edge(a: Int, b: Int, cost: Double, way: Way?, points: List<Pos>) = edges[a].add(Edge(b, cost, way, points))
    /** Které cesty vedou kterým uzlem. */
    val owners = HashMap<Int, MutableSet<Int>>()
    fun owned(p: Pos, way: Int) = node(p).also { owners.getOrPut(it) { HashSet() }.add(way) }
    val stations = ArrayList<Pair<Int, Int>>()
    val tips = ArrayList<Pair<Int, Int>>()
    val slopeNodes = ArrayList<Pair<Int, Int>>()

    ways.filter { allowed(it, options) && it.points.size > 1 }.forEachIndexed { id, w ->
        if (w.lift) {
            // Na lanovku se dá nastoupit jen na jejím začátku.
            val a = owned(w.points.first(), id)
            val b = owned(w.points.last(), id)
            stations += a to id
            stations += b to id
            val cost = seconds(w, length(w.points), options.speed)
            edge(a, b, cost, w, w.points)
            if (w.type in TWO_WAY && !w.oneway) edge(b, a, cost, w, w.points.reversed())
        } else {
            val points = densify(w.points)
            val ids = points.map { owned(it, id) }
            ids.forEach { slopeNodes += it to id }
            tips += ids.first() to id
            tips += ids.last() to id
            for (i in 1 until points.size) {
                val p = points[i - 1]
                val q = points[i]
                val cost = p.to(q) / options.speed
                edge(ids[i - 1], ids[i], cost, w, listOf(p, q))
                if (w.type == "connection" && !w.oneway) edge(ids[i], ids[i - 1], cost * 2, w, listOf(q, p))
            }
        }
    }
    if (nodes.isEmpty()) return null

    // Přestupy, které v mapě nejsou přesně spojené.
    fun cell(p: Pos) = floor(p.lat / 0.001).toInt() to floor(p.lon / 0.0015).toInt()
    val grid = nodes.indices.groupBy { cell(nodes[it]) }
    fun near(p: Pos, meters: Double): List<Int> {
        val (y, x) = cell(p)
        val r = (meters / 100).toInt() + 1
        return (y - r..y + r).flatMap { a -> (x - r..x + r).flatMap { b -> grid[a to b].orEmpty() } }
            .filter { nodes[it].to(p) <= meters }
    }
    val walked = HashSet<Pair<Int, Int>>()
    fun walk(a: Int, b: Int) {
        if (a == b || !walked.add(a to b)) return
        val d = nodes[a].to(nodes[b])
        edge(a, b, 10 + d * 1.5, null, listOf(nodes[a], nodes[b]))
    }
    /** Z uzlu na nejbližší místo každé jiné cesty v okolí, oběma směry. */
    fun link(list: List<Pair<Int, Int>>, meters: Double) = list.forEach { (n, way) ->
        val closest = HashMap<Int, Int>()
        near(nodes[n], meters).forEach { m ->
            owners[m].orEmpty().filter { it != way }.forEach { other ->
                val old = closest[other]
                if (old == null || nodes[m].to(nodes[n]) < nodes[old].to(nodes[n])) closest[other] = m
            }
        }
        closest.values.forEach { walk(n, it); walk(it, n) }
    }
    link(stations, 120.0)   // nástup a výstup u lanovky
    link(tips, 60.0)        // konec jedné sjezdovky vedle jiné
    link(slopeNodes, 20.0)  // křížení a souběh

    fun around(p: Pos): List<Int> = near(p, 150.0).ifEmpty {
        listOfNotNull(nodes.indices.minByOrNull { nodes[it].to(p) }?.takeIf { nodes[it].to(p) <= 700 })
    }
    val from = around(start)
    val to = around(goal)
    if (from.isEmpty() || to.isEmpty()) return null
    val s = nodes.size.also { nodes.add(start); edges.add(mutableListOf()) }
    val g = nodes.size.also { nodes.add(goal); edges.add(mutableListOf()) }
    from.forEach { walk(s, it) }
    to.forEach { walk(it, g) }

    val best = DoubleArray(nodes.size) { Double.MAX_VALUE }
    val came = arrayOfNulls<Pair<Int, Edge>>(nodes.size)
    val queue = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
    best[s] = 0.0
    queue.add(0.0 to s)
    while (queue.isNotEmpty()) {
        val (d, n) = queue.poll()!!
        if (n == g) break
        if (d > best[n]) continue
        for (e in edges[n]) {
            val next = d + e.cost
            if (next < best[e.to]) { best[e.to] = next; came[e.to] = n to e; queue.add(next to e.to) }
        }
    }
    if (came[g] == null) return null
    val path = ArrayList<Edge>()
    var n = g
    while (n != s) { val (prev, e) = came[n]!!; path.add(e); n = prev }
    path.reverse()

    // Dlouhý pochod není trasa: nabídnout ho by bylo zavádějící.
    val between = path.drop(1).dropLast(1).filter { it.way == null }.map { length(it.points) }
    if (path.any { it.way == null && length(it.points) > 400 } || between.sum() > 700) return null

    // Sousední úseky téže sjezdovky se spojí do jednoho kroku.
    fun key(w: Way?) = if (w == null) "walk" else "${w.lift}|${w.diff}|" + w.ref.ifEmpty { w.name }.ifEmpty { "#${w.id}" }
    val legs = ArrayList<Leg>()
    for (e in path) {
        val last = legs.lastOrNull()
        // Krátké popojití není samostatný krok.
        if (last != null && e.way == null && last.way != null && !last.way.lift && length(e.points) < 30)
            legs[legs.size - 1] = Leg(last.way, last.points + e.points.drop(1), last.meters + length(e.points))
        else if (last != null && e.way?.lift != true && key(last.way) == key(e.way))
            legs[legs.size - 1] = Leg(last.way, last.points + e.points.drop(1), last.meters + length(e.points))
        else legs.add(Leg(e.way, e.points, length(e.points)))
    }
    return legs
}
