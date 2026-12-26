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
    val unknown: Boolean = false, val drag: Boolean = true)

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

private class Edge(val to: Int, val cost: Double, val way: Way?, val points: List<Pos>)

/** Nejrychlejší trasa; null, když se při zadaných omezeních nikam dojet nedá. */
fun findRoute(ways: List<Way>, start: Pos, goal: Pos, options: RouteOptions): List<Leg>? {
    val nodes = ArrayList<Pos>()
    val index = HashMap<Pos, Int>()
    val edges = ArrayList<MutableList<Edge>>()
    fun node(p: Pos) = index.getOrPut(p) { nodes.add(p); edges.add(mutableListOf()); nodes.size - 1 }
    fun length(p: List<Pos>) = (1 until p.size).sumOf { p[it - 1].to(p[it]) }
    fun edge(a: Int, b: Int, cost: Double, way: Way?, points: List<Pos>) = edges[a].add(Edge(b, cost, way, points))
    val ends = HashSet<Int>()

    ways.filter { allowed(it, options) && it.points.size > 1 }.forEach { w ->
        ends += node(w.points.first())
        ends += node(w.points.last())
        if (w.lift) {
            // Na lanovku se dá nastoupit jen na jejím začátku.
            val a = node(w.points.first())
            val b = node(w.points.last())
            val cost = 240 + length(w.points) / 2.5
            edge(a, b, cost, w, w.points)
            if (w.type in TWO_WAY && !w.oneway) edge(b, a, cost, w, w.points.reversed())
        } else for (i in 1 until w.points.size) {
            val p = w.points[i - 1]
            val q = w.points[i]
            val a = node(p)
            val b = node(q)
            edge(a, b, p.to(q) / 6.0, w, listOf(p, q))
            if (w.type == "connection" && !w.oneway) edge(b, a, p.to(q) / 3.0, w, listOf(q, p))
        }
    }
    if (nodes.isEmpty()) return null

    // Krátké přechody mezi konci, které v mapě nejsou přesně spojené.
    fun cell(p: Pos) = floor(p.lat / 0.001).toInt() to floor(p.lon / 0.0015).toInt()
    val grid = nodes.indices.groupBy { cell(nodes[it]) }
    fun near(p: Pos, meters: Double): List<Int> {
        val (y, x) = cell(p)
        val r = (meters / 100).toInt() + 1
        return (y - r..y + r).flatMap { a -> (x - r..x + r).flatMap { b -> grid[a to b].orEmpty() } }
            .filter { nodes[it].to(p) <= meters }
    }
    fun walk(a: Int, b: Int) {
        val d = nodes[a].to(nodes[b])
        edge(a, b, 20 + d * 2, null, listOf(nodes[a], nodes[b]))
    }
    ends.toList().forEach { e -> near(nodes[e], 60.0).filter { it != e }.forEach { walk(e, it); walk(it, e) } }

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
    if (path.any { it.way == null && length(it.points) > 400 }) return null

    // Sousední úseky téže sjezdovky se spojí do jednoho kroku.
    fun key(w: Way?) = if (w == null) "walk" else "${w.lift}|${w.diff}|" + w.ref.ifEmpty { w.name }.ifEmpty { "#${w.id}" }
    val legs = ArrayList<Leg>()
    for (e in path) {
        val last = legs.lastOrNull()
        if (last != null && e.way?.lift != true && key(last.way) == key(e.way))
            legs[legs.size - 1] = Leg(last.way, last.points + e.points.drop(1), last.meters + length(e.points))
        else legs.add(Leg(e.way, e.points, length(e.points)))
    }
    return legs
}
