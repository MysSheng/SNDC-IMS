package icdf.sndc.ims.ui.navigation.routing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.hypot

/** 一群相連的 `S` 格（一座樓梯在某一層的緩衝區）。 */
class StairGroup(val floor: Int, val cells: List<GridPosition>) {
    val centerX: Double = cells.sumOf { it.x }.toDouble() / cells.size
    val centerY: Double = cells.sumOf { it.y }.toDouble() / cells.size
    operator fun contains(p: GridPosition): Boolean = p in cells
    override fun toString(): String = "StairGroup(${floorLabel(floor)} $cells)"
}

/** 兩層樓之間的一座樓梯：[lower] 與 [upper] 互為配對群，[cost] 為跨樓層邊成本。 */
class StairLink(val name: String, val lower: StairGroup, val upper: StairGroup, val horizontalLengthCells: Int, val cost: Double) {
    fun other(group: StairGroup): StairGroup = if (group === lower) upper else lower
}

/** 走進 `S` 格後換樓層的結果。 */
data class StairTransfer(val landing: GridPosition, val link: StairLink)

/**
 * 整棟建築的格子地圖：各樓層 [FloorGrid]、樓梯配對、房間 ↔ 門格對照。純 Kotlin，不依賴 Android。
 *
 * @param roomDoors 樓層 → (房間 id → 門格)，來自 maps/rooms_nav.json。
 */
class BuildingMap(
    grids: List<FloorGrid>,
    roomDoors: Map<Int, Map<String, List<GridPosition>>> = emptyMap(),
    val config: NavConfig = NavConfig.DEFAULT,
) {
    val floors: Map<Int, FloorGrid> = grids.associateBy { it.floor }.toSortedMap()
    val floorNumbers: List<Int> = floors.keys.toList()
    private val roomDoors: Map<Int, Map<String, List<GridPosition>>> = roomDoors

    val stairGroups: List<StairGroup> = floors.values.flatMap { stairGroupsOf(it) }
    val stairLinks: List<StairLink> = pairStairs()

    /** 由出口 `E`／起點 `G` 出發、不經過門可到達的格子（走廊、大廳、室外逃生梯）。 */
    private val publicCells: Set<GridPosition> = floors.values.flatMap { publicCellsOf(it) }.toSet()

    fun grid(floor: Int): FloorGrid? = floors[floor]

    fun charAt(p: GridPosition): Char = floors[p.floor]?.charAt(p.x, p.y) ?: FloorGrid.OUTSIDE
    fun isWalkable(p: GridPosition): Boolean = charAt(p) in FloorGrid.WALKABLE
    fun isStair(p: GridPosition): Boolean = charAt(p) == FloorGrid.STAIR
    fun isPublic(p: GridPosition): Boolean = p in publicCells

    /** 導航起點：最低樓層的第一個 `G` 格（1F 大門）。 */
    fun startCell(): GridPosition? = floorNumbers.firstNotNullOfOrNull { f -> floors.getValue(f).cellsOf(FloorGrid.START).firstOrNull() }

    fun stairGroupAt(p: GridPosition): StairGroup? = stairGroups.firstOrNull { p in it }

    /**
     * 站在 `S` 格 [from] 時換到 [toFloor]（必須是配對樓梯所在的相鄰樓層）：
     * 落在配對群（另一層同一座樓梯的 `S` 區）中與 [from] 距離最近的 `S` 格（同距離取較小的 y、再取較小的 x）；
     * 兩層 `S` 區重疊時就是同一個 (x, y)。例如 1F 樓梯在樓梯間右側、2F 在左側時，會落在 2F 同一列最靠近的那一格。
     * 不是 `S` 格、或這座樓梯沒有通往 [toFloor] 時為 null。
     */
    fun stairTransfer(from: GridPosition, toFloor: Int): StairTransfer? {
        val group = stairGroupAt(from) ?: return null
        val link = stairLinks.firstOrNull { (it.lower === group || it.upper === group) && it.other(group).floor == toFloor } ?: return null
        val target = link.other(group)
        val same = GridPosition(toFloor, from.x, from.y)
        val landing = if (same in target) same else target.cells.minWith(
            compareBy<GridPosition> { hypot((it.x - from.x).toDouble(), (it.y - from.y).toDouble()) }.thenBy { it.y }.thenBy { it.x },
        )
        return StairTransfer(landing, link)
    }

    /** 從 `S` 格 [from] 可以換到的所有樓層（上樓、下樓）。 */
    fun stairTransfers(from: GridPosition): List<StairTransfer> =
        listOf(from.floor + 1, from.floor - 1).mapNotNull { stairTransfer(from, it) }

    /** 相鄰兩格之間（不同樓層）的樓梯；不是樓梯轉換時為 null。 */
    fun stairLinkBetween(a: GridPosition, b: GridPosition): StairLink? {
        if (a.floor == b.floor) return null
        val ga = stairGroupAt(a) ?: return null
        val gb = stairGroupAt(b) ?: return null
        return stairLinks.firstOrNull { (it.lower === ga && it.upper === gb) || (it.lower === gb && it.upper === ga) }
    }

    fun roomIds(floor: Int): Set<String> = roomDoors[floor]?.keys.orEmpty()

    /** 房間的門格（`D`）；對照表中有、但格子檔已不是 `D` 的格子會被略過（以 txt 為準）。 */
    fun doorCells(floor: Int, roomId: String): List<GridPosition> =
        roomDoors[floor]?.get(roomId).orEmpty().filter { charAt(it) == FloorGrid.DOOR }

    /** 門外那一格：與門格上下左右相鄰、位於走廊／大廳側（[isPublic]）的可走格。多個門格時全部列出。 */
    fun doorOutsideCells(floor: Int, roomId: String): List<GridPosition> =
        doorCells(floor, roomId).flatMap { d ->
            ORTHOGONAL.map { (dx, dy) -> GridPosition(d.floor, d.x + dx, d.y + dy) }
                .filter { isWalkable(it) && charAt(it) != FloorGrid.DOOR && isPublic(it) }
        }.distinct()

    // ---------------------------------------------------------------------------------------------

    private fun stairGroupsOf(grid: FloorGrid): List<StairGroup> {
        val remaining = grid.cellsOf(FloorGrid.STAIR).toMutableSet()
        val groups = mutableListOf<StairGroup>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.minWith(compareBy<GridPosition> { it.y }.thenBy { it.x })
            val cells = mutableListOf<GridPosition>()
            val queue = ArrayDeque(listOf(seed))
            remaining.remove(seed)
            while (queue.isNotEmpty()) {
                val c = queue.removeFirst()
                cells += c
                for ((dx, dy) in ALL_DIRS) {
                    val n = GridPosition(c.floor, c.x + dx, c.y + dy)
                    if (remaining.remove(n)) queue.addLast(n)
                }
            }
            groups += StairGroup(grid.floor, cells.sortedWith(compareBy<GridPosition> { it.y }.thenBy { it.x }))
        }
        return groups
    }

    /** 相鄰樓層的 `S` 群以中心位置最近者配對。 */
    private fun pairStairs(): List<StairLink> {
        val links = mutableListOf<StairLink>()
        for (i in 0 until floorNumbers.size - 1) {
            val lowers = stairGroups.filter { it.floor == floorNumbers[i] }
            val uppers = stairGroups.filter { it.floor == floorNumbers[i + 1] }
            if (uppers.isEmpty()) continue
            for (lower in lowers) {
                val upper = uppers.minBy { hypot(it.centerX - lower.centerX, it.centerY - lower.centerY) }
                val spec = config.stairs.firstOrNull { it.anchor in lower || it.anchor in upper }
                val length = spec?.horizontalLengthCells ?: config.defaultStairLengthCells
                links += StairLink(spec?.name ?: "stair-${links.size + 1}", lower, upper, length, config.stairCost(length))
            }
        }
        return links
    }

    private fun publicCellsOf(grid: FloorGrid): Set<GridPosition> {
        val seen = (grid.cellsOf(FloorGrid.EXIT) + grid.cellsOf(FloorGrid.START)).toMutableSet()
        val queue = ArrayDeque(seen.toList())
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            for ((dx, dy) in ORTHOGONAL) {
                val n = GridPosition(c.floor, c.x + dx, c.y + dy)
                val ch = grid.charAt(n.x, n.y)
                if (ch in FloorGrid.WALKABLE && ch != FloorGrid.DOOR && seen.add(n)) queue.addLast(n)
            }
        }
        return seen
    }

    companion object {
        val ORTHOGONAL = listOf(0 to -1, 1 to 0, 0 to 1, -1 to 0)
        private val ALL_DIRS = Direction.entries.map { it.dx to it.dy }

        /**
         * 解析 rooms_nav.json：`{"floors": {"1F": {"R01": [[12,10],[13,10]], ...}, ...}}`。
         */
        fun parseRoomDoors(json: String): Map<Int, Map<String, List<GridPosition>>> {
            val floorsObj = Json.parseToJsonElement(json).jsonObject["floors"]?.jsonObject ?: return emptyMap()
            return floorsObj.mapNotNull { (label, rooms) ->
                val floor = parseFloorLabel(label) ?: return@mapNotNull null
                floor to rooms.jsonObject.mapValues { (_, cells) ->
                    cells.jsonArray.map { c ->
                        val xy = c as JsonArray
                        GridPosition(floor, xy[0].jsonPrimitive.int, xy[1].jsonPrimitive.int)
                    }
                }
            }.toMap()
        }
    }
}
