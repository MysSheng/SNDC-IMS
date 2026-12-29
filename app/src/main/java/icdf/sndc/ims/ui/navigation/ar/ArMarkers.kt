package icdf.sndc.ims.ui.navigation.ar

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 圖卡設定檔 `app/src/main/assets/maps/ar/ar_markers.json`（與平面圖同屬內部資料，不進 Git）的一筆。
 *
 * 圖卡一律貼在辦公室外牆上、卡面朝走廊：
 * - ([cellX], [cellY]) = 圖卡所在的牆格（格子檔中的那一格，通常是 `#` 或 `D`）。
 * - [facing] = 卡面朝向（地圖方向 N/E/S/W，也可寫 上/右/下/左）。
 * - 掃到圖卡時使用者的位置 = 牆格往 [facing] 走一格（不另外存）。
 */
@Serializable
data class ArMarkerSpec(
    /** 圖卡 id（ARCore 圖片資料庫中的名稱，不可重複）。 */
    val id: String,
    /** 圖檔，相對於 `maps/ar/`。 */
    val image: String,
    /** 圖片「寬度」方向的實際長度（公尺）；直式圖卡就是短邊。 */
    val widthM: Float,
    val floor: Int,
    val cellX: Int,
    val cellY: Int,
    val facing: String,
    /** 所屬辦公室（只做記錄，方便辨認）。 */
    val room: String? = null,
    /** 圖卡中心離地高度（公尺）；目前只做記錄。 */
    val heightM: Float = 1.5f,
)

@Serializable
data class ArMarkerFile(val markers: List<ArMarkerSpec> = emptyList())

/**
 * 解析後可直接使用的圖卡。
 *
 * @param wallX 圖卡中心在牆面上的格子連續座標（格子 (i, j) 的範圍是 i..i+1、j..j+1）：牆格中心往 [facing] 推半格
 * @param standCell 掃到圖卡時使用者所在的格子 = 牆格往 [facing] 一格
 */
data class ArMarker(
    val id: String,
    val image: String,
    val widthM: Float,
    val heightM: Float,
    val floor: Int,
    val cell: GridPosition,
    val facing: Direction,
    val wallX: Double,
    val wallY: Double,
    val standCell: GridPosition,
)

object ArMarkers {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): List<ArMarkerSpec> = json.decodeFromString(ArMarkerFile.serializer(), text).markers

    /** "S" / "south" / "下" → [Direction.S]；只接受四個正方向。 */
    fun parseFacing(s: String): Direction? = when (s.trim().uppercase()) {
        "N", "NORTH", "UP", "上" -> Direction.N
        "E", "EAST", "RIGHT", "右" -> Direction.E
        "S", "SOUTH", "DOWN", "下" -> Direction.S
        "W", "WEST", "LEFT", "左" -> Direction.W
        else -> null
    }

    /** 檢查並換算；朝向不合法、樓層不存在或圖卡前方那一格不可走時失敗。 */
    fun resolve(spec: ArMarkerSpec, map: BuildingMap): Result<ArMarker> = runCatching {
        val facing = requireNotNull(parseFacing(spec.facing)) { "${spec.id}: facing must be N/E/S/W" }
        require(map.grid(spec.floor) != null) { "${spec.id}: no grid for floor ${spec.floor}" }
        require(spec.widthM > 0f) { "${spec.id}: widthM must be > 0" }
        val cell = GridPosition(spec.floor, spec.cellX, spec.cellY)
        val stand = GridPosition(spec.floor, spec.cellX + facing.dx, spec.cellY + facing.dy)
        require(map.isWalkable(stand)) { "${spec.id}: the cell in front of the card ($stand) is not walkable" }
        ArMarker(
            id = spec.id, image = spec.image, widthM = spec.widthM, heightM = spec.heightM, floor = spec.floor,
            cell = cell, facing = facing,
            wallX = spec.cellX + 0.5 + facing.dx * 0.5,
            wallY = spec.cellY + 0.5 + facing.dy * 0.5,
            standCell = stand,
        )
    }
}
