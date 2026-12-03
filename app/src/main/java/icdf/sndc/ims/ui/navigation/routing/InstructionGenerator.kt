package icdf.sndc.ims.ui.navigation.routing

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** 轉向指示的種類。左右是相對「路線前進方向」，與手機朝向無關。 */
enum class Maneuver { STRAIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, LEFT, RIGHT, U_TURN, STAIRS_UP, STAIRS_DOWN, ARRIVE }

/**
 * 路線上的一個指示：走到 path\[[pathIndex]] 時執行 [maneuver]。
 * 上／下樓指示的 [pathIndex] 為走進 S 區的那一格，[endIndex] 為實際換樓層前的最後一格（在這之前都算「待上樓」）；
 * 其他指示兩者相同。
 * @param toFloor 上／下樓的目的樓層。
 * @param enteringArea 轉彎後進入的區域名稱（例如「走廊」）；未知或沒有換區域時為 null。
 */
data class Instruction(
    val maneuver: Maneuver,
    val pathIndex: Int,
    val floor: Int,
    val toFloor: Int? = null,
    val enteringArea: String? = null,
    val endIndex: Int = pathIndex,
) {
    val isStairs: Boolean get() = maneuver == Maneuver.STAIRS_UP || maneuver == Maneuver.STAIRS_DOWN
}

object InstructionGenerator {
    /** 夾角（度）→ 指示；小於 22.5° 視為直行，不產生指示。 */
    fun classify(signedDegrees: Double): Maneuver? {
        val a = abs(signedDegrees)
        val right = signedDegrees > 0
        return when {
            a < 22.5 -> null
            a < 67.5 -> if (right) Maneuver.SLIGHT_RIGHT else Maneuver.SLIGHT_LEFT
            a < 157.5 -> if (right) Maneuver.RIGHT else Maneuver.LEFT
            else -> Maneuver.U_TURN
        }
    }

    /**
     * 從 a→b 轉向 b→c 的帶號夾角（度）。座標 y 往下，所以正值 = 順時針 = 右轉。
     */
    fun turnAngle(a: GridPosition, b: GridPosition, c: GridPosition): Double {
        val x1 = (b.x - a.x).toDouble(); val y1 = (b.y - a.y).toDouble()
        val x2 = (c.x - b.x).toDouble(); val y2 = (c.y - b.y).toDouble()
        return Math.toDegrees(atan2(x1 * y2 - y1 * x2, x1 * x2 + y1 * y2))
    }

    /**
     * 產生整條路線的指示（依 pathIndex 遞增），最後一個一定是 [Maneuver.ARRIVE]。
     * @param areaOf 格子所在的區域名稱（用於「右轉，進入走廊」）；不提供時不加區域。
     */
    fun generate(
        route: Route,
        config: NavConfig = NavConfig.DEFAULT,
        areaOf: (GridPosition) -> String? = { null },
        isStair: (GridPosition) -> Boolean = { false },
    ): List<Instruction> {
        val path = route.path
        val out = mutableListOf<Instruction>()
        val polylines = PathSimplifier.collinear(path)
        polylines.forEachIndexed { runNo, line ->
            val simple = PathSimplifier.rdp(path, line, config.simplifyEpsilonCells).indices
            val last = line.indices.last()
            for ((i, angle) in mergedTurns(path, simple, config)) {
                // 快到樓梯／目的地的小轉折不提示（抵達判定已涵蓋）
                if (path[i].chebyshev(path[last]) <= config.ignoreTurnsNearEndCells) continue
                val m = classify(angle) ?: continue
                out += Instruction(m, i, path[i].floor, enteringArea = enteringArea(path, i, line.indices.first(), last, areaOf))
            }
            if (runNo < polylines.lastIndex) {
                val to = polylines[runNo + 1].floor
                // 指示放在「走進 S 區」的那一格（這一層路段尾端連續 S 格的第一格）
                var enter = last
                while (enter > line.indices.first() && isStair(path[enter - 1])) enter--
                out += Instruction(if (to > line.floor) Maneuver.STAIRS_UP else Maneuver.STAIRS_DOWN, enter, line.floor, toFloor = to, endIndex = last)
            }
        }
        out += Instruction(Maneuver.ARRIVE, path.lastIndex, route.end.floor)
        return out
    }

    /**
     * 折線各轉折點的帶號夾角；同方向且相距小於 [NavConfig.turnMergeCells] 的連續轉折合併（角度相加，位置取第一個）。
     * 回傳 (path 索引, 角度)。
     */
    private fun mergedTurns(path: List<GridPosition>, simple: List<Int>, config: NavConfig): List<Pair<Int, Double>> {
        val merged = mutableListOf<Pair<Int, Double>>()
        var lastVertex = -1
        for (k in 1 until simple.size - 1) {
            val i = simple[k]
            val angle = turnAngle(path[simple[k - 1]], path[i], path[simple[k + 1]])
            val prev = merged.lastOrNull()
            if (prev != null && lastVertex >= 0 && prev.second * angle > 0 &&
                hypot((path[i].x - path[lastVertex].x).toDouble(), (path[i].y - path[lastVertex].y).toDouble()) < config.turnMergeCells
            ) {
                merged[merged.lastIndex] = prev.first to (prev.second + angle)
            } else {
                merged += i to angle
            }
            lastVertex = i
        }
        return merged
    }

    /** 轉彎前後各看 2 格：區域不同時回傳轉彎後的區域。 */
    private fun enteringArea(path: List<GridPosition>, i: Int, runStart: Int, runEnd: Int, areaOf: (GridPosition) -> String?): String? {
        val before = areaOf(path[(i - 2).coerceAtLeast(runStart)])
        val after = areaOf(path[(i + 2).coerceAtMost(runEnd)]) ?: return null
        return after.takeIf { it != before }
    }
}
