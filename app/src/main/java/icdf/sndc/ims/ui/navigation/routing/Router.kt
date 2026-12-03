package icdf.sndc.ims.ui.navigation.routing

import java.util.PriorityQueue
import kotlin.math.sqrt

/**
 * 規劃出的路線。[path] 為逐格路徑（含換樓層前的 `S` 格與換樓層後的落點）；
 * [cumulativeMeters]\[i] 為從起點走到 path\[i] 的距離（公尺）。
 */
class Route(val path: List<GridPosition>, val cost: Double, val cumulativeMeters: DoubleArray) {
    init {
        require(path.isNotEmpty()) { "empty route" }
        require(cumulativeMeters.size == path.size)
    }

    val start: GridPosition get() = path.first()
    val end: GridPosition get() = path.last()
    val totalMeters: Double get() = cumulativeMeters.last()

    /** 經過的樓層（依序、去除連續重複）。 */
    val floors: List<Int> get() = path.map { it.floor }.fold(mutableListOf()) { acc, f -> if (acc.lastOrNull() != f) acc += f; acc }
}

/**
 * Dijkstra 路徑規劃。節點 = (樓層, x, y, 進入方向)，帶方向是為了計算轉彎懲罰。
 *
 * - 8 方向：直走成本 1、斜走 √2；不可斜切牆角（兩個正交鄰格任一不可走就禁止斜走）。
 * - 轉彎懲罰（45°/90°/135°/180°）與貼牆懲罰見 [NavConfig]。
 * - `S` 格（換樓層緩衝區）在同層可以自由走動；另有跨樓層邊連到配對樓梯另一層的同一 (x, y)，
 *   成本為該樓梯的跨樓層成本（每次換樓層只計一次）。實際換樓層由 S 區內的氣壓變化判定（見 FloorChangeDetector）。
 * - 多終點：任一個終點先被取出即結束，即為成本最小者。
 */
class Router(private val map: BuildingMap) {
    private val config = map.config
    private val floorIndex = map.floorNumbers.withIndex().associate { (i, f) -> f to i }
    private val width = map.floors.values.maxOf { it.width }
    private val height = map.floors.values.maxOf { it.height }
    private val dirCount = Direction.entries.size + 1 // 最後一個 = 沒有方向（起點、剛換完樓層）
    private val noDir = Direction.entries.size

    /** 與牆（或建築外）相鄰的可走格。 */
    private val nearWall: BooleanArray = BooleanArray(map.floorNumbers.size * width * height).also { arr ->
        for ((f, grid) in map.floors) for (y in 0 until grid.height) for (x in 0 until grid.width) {
            if (!grid.isWalkable(x, y)) continue
            arr[cellIndex(f, x, y)] = Direction.entries.any { !grid.isWalkable(x + it.dx, y + it.dy) }
        }
    }

    private fun cellIndex(floor: Int, x: Int, y: Int): Int = (floorIndex.getValue(floor) * height + y) * width + x
    private fun stateIndex(p: GridPosition, dir: Int): Int = cellIndex(p.floor, p.x, p.y) * dirCount + dir
    private fun positionOf(state: Int): GridPosition {
        val cell = state / dirCount
        val x = cell % width
        val rest = cell / width
        val y = rest % height
        return GridPosition(map.floorNumbers[rest / height], x, y)
    }

    fun turnPenalty(from: Direction?, to: Direction): Double = when (from?.turnSteps(to) ?: 0) {
        0 -> 0.0
        1 -> config.turnPenalty45
        2 -> config.turnPenalty90
        3 -> config.turnPenalty135
        else -> config.turnPenalty180
    }

    /**
     * 從 [start] 規劃到 [targets] 中成本最小的一個。找不到路徑（或起點不可走）時為 null。
     * @param initialHeading 起點的面向（影響第一步的轉彎懲罰）；null = 不限。
     */
    fun route(start: GridPosition, targets: Collection<GridPosition>, initialHeading: Direction? = null): Route? {
        if (!map.isWalkable(start)) return null
        val targetSet = targets.filter { map.isWalkable(it) }.toSet()
        if (targetSet.isEmpty()) return null
        if (start in targetSet) return Route(listOf(start), 0.0, doubleArrayOf(0.0))

        val n = map.floorNumbers.size * width * height * dirCount
        val dist = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val prev = IntArray(n) { -1 }
        val queue = PriorityQueue<Entry>()
        val startState = stateIndex(start, initialHeading?.ordinal ?: noDir)
        dist[startState] = 0.0
        queue += Entry(startState, 0.0)

        while (queue.isNotEmpty()) {
            val (state, d) = queue.poll()
            if (d > dist[state]) continue
            val pos = positionOf(state)
            if (pos in targetSet) return buildRoute(state, prev, d)
            val dir = state % dirCount

            fun relax(next: GridPosition, nextDir: Int, cost: Double) {
                val ns = stateIndex(next, nextDir)
                val nd = d + cost
                if (nd < dist[ns]) {
                    dist[ns] = nd; prev[ns] = state; queue += Entry(ns, nd)
                }
            }

            // 換樓層：S 格連到另一層同一 (x, y)（每次換樓層只計一次樓梯成本）
            if (map.isStair(pos)) {
                for (t in map.stairTransfers(pos)) relax(t.landing, noDir, t.link.cost)
            }
            val grid = map.grid(pos.floor) ?: continue
            val heading = if (dir == noDir) null else Direction.entries[dir]
            for (nd in Direction.entries) {
                val nx = pos.x + nd.dx; val ny = pos.y + nd.dy
                if (!grid.isWalkable(nx, ny)) continue
                if (nd.isDiagonal && (!grid.isWalkable(pos.x + nd.dx, pos.y) || !grid.isWalkable(pos.x, pos.y + nd.dy))) continue
                val next = GridPosition(pos.floor, nx, ny)
                val step = if (nd.isDiagonal) SQRT2 else 1.0
                val wall = if (nearWall[cellIndex(pos.floor, nx, ny)]) config.wallPenalty else 0.0
                relax(next, nd.ordinal, step + turnPenalty(heading, nd) + wall)
            }
        }
        return null
    }

    private fun buildRoute(endState: Int, prev: IntArray, cost: Double): Route {
        val states = generateSequence(endState) { s -> prev[s].takeIf { it >= 0 } }.toList().asReversed()
        val path = states.map(::positionOf)
        return Route(path, cost, cumulativeMeters(map, path))
    }

    private data class Entry(val state: Int, val cost: Double) : Comparable<Entry> {
        override fun compareTo(other: Entry): Int = cost.compareTo(other.cost)
    }

    companion object {
        private val SQRT2 = sqrt(2.0)

        /** 逐格距離：同層直走 1 格、斜走 √2 格；換樓層計該樓梯的水平長度；× 每格公尺數。 */
        fun cumulativeMeters(map: BuildingMap, path: List<GridPosition>): DoubleArray {
            val out = DoubleArray(path.size)
            for (i in 1 until path.size) {
                val a = path[i - 1]; val b = path[i]
                val cells = if (a.floor != b.floor) (map.stairLinkBetween(a, b)?.horizontalLengthCells ?: 0).toDouble()
                else if (a.x != b.x && a.y != b.y) SQRT2 else 1.0
                out[i] = out[i - 1] + cells * map.config.cellMeters
            }
            return out
        }
    }
}
