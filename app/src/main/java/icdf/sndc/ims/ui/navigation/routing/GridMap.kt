package icdf.sndc.ims.ui.navigation.routing

import kotlin.math.abs
import kotlin.math.max

/**
 * 格子座標。[floor] 為樓層數字（1 = 1F），(x, y) 原點在左上，x 往右、y 往下，皆從 0 開始。
 * 兩層樓共用同一座標系。
 */
data class GridPosition(val floor: Int, val x: Int, val y: Int) {
    /** 同層的 Chebyshev 距離（8 方向移動的步數）；不同樓層回傳 [Int.MAX_VALUE]。 */
    fun chebyshev(other: GridPosition): Int =
        if (floor != other.floor) Int.MAX_VALUE else max(abs(x - other.x), abs(y - other.y))

    override fun toString(): String = "${floorLabel(floor)}($x,$y)"
}

/** 樓層數字 → 顯示用標籤（1 → "1F"）。 */
fun floorLabel(floor: Int): String = "${floor}F"

/** "1F" / "2f" / "2" → 樓層數字；無法解析時為 null。 */
fun parseFloorLabel(label: String): Int? = label.trim().uppercase().removeSuffix("F").toIntOrNull()

/**
 * 一層樓的格子地圖（maps/<floor>/floor_<floor>_grid.txt）。
 *
 * 字元：`.` 可走、`#` 牆、`X` 建築外、`D` 門、`E` 出口、`G` 起點（1F 大門）、`S` 換樓層緩衝區。可走 = `. D E G S`。
 */
class FloorGrid(val floor: Int, private val rows: List<String>) {
    val width: Int = rows.maxOfOrNull { it.length } ?: 0
    val height: Int = rows.size

    /** 地圖外一律視為 [OUTSIDE]。 */
    fun charAt(x: Int, y: Int): Char =
        if (y in rows.indices && x >= 0 && x < rows[y].length) rows[y][x] else OUTSIDE

    fun isWalkable(x: Int, y: Int): Boolean = charAt(x, y) in WALKABLE

    /** 所有是 [ch] 的格子（依 y、x 排序）。 */
    fun cellsOf(ch: Char): List<GridPosition> = buildList {
        for (y in rows.indices) for (x in rows[y].indices) if (rows[y][x] == ch) add(GridPosition(floor, x, y))
    }

    companion object {
        const val FLOOR = '.'
        const val WALL = '#'
        const val OUTSIDE = 'X'
        const val DOOR = 'D'
        const val EXIT = 'E'
        const val START = 'G'
        const val STAIR = 'S'
        val WALKABLE: Set<Char> = setOf(FLOOR, DOOR, EXIT, START, STAIR)

        private val SPACES = Regex("\\s+")

        /**
         * 解析格子檔：`#` 開頭（去掉前置空白後）為註解；其餘每行 `<y> <一列字元>`。
         * 列號必須從 0 連續到最後一列，否則丟出 [IllegalArgumentException]。
         */
        fun parse(floor: Int, text: String): FloorGrid {
            val rows = sortedMapOf<Int, String>()
            text.lineSequence().forEachIndexed { lineNo, raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
                val parts = line.split(SPACES)
                require(parts.size == 2) { "grid ${floorLabel(floor)} line ${lineNo + 1}: expected '<y> <row>'" }
                val y = requireNotNull(parts[0].toIntOrNull()) { "grid ${floorLabel(floor)} line ${lineNo + 1}: bad row number" }
                require(rows.put(y, parts[1]) == null) { "grid ${floorLabel(floor)}: duplicate row $y" }
            }
            require(rows.isNotEmpty()) { "grid ${floorLabel(floor)}: empty" }
            require(rows.keys.toList() == (0 until rows.size).toList()) { "grid ${floorLabel(floor)}: rows must be 0..${rows.size - 1}" }
            return FloorGrid(floor, rows.values.toList())
        }
    }
}
