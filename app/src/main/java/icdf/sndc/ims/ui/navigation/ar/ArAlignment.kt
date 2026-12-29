package icdf.sndc.ims.ui.navigation.ar

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * ARCore 世界座標（公尺，Y 朝上）的水平面 (X, Z) → 格子連續座標（格，x 往右、y 往下）。
 *
 * 由上往下看，ARCore 的 X 朝右、Z 朝畫面下方，與格子的 x、y 同為「右、下」，所以只需旋轉＋平移（不需鏡射），
 * 再除以一格的公尺數。
 *
 * 由一張圖卡建立：圖卡中心在 AR 世界的位置 (px, pz) 對到格子的牆面位置 (wallX, wallY)，
 * 圖卡法線（ARCore AugmentedImage 中心姿態的 +Y 軸，從卡面朝外）的水平分量對到地圖上的卡面朝向。
 */
class ArAlignment private constructor(
    private val cosT: Double,
    private val sinT: Double,
    private val originX: Double,
    private val originZ: Double,
    private val gridX: Double,
    private val gridY: Double,
    private val cellMeters: Double,
) {
    /** AR 世界 (x, z) → 格子連續座標。 */
    fun toGrid(worldX: Double, worldZ: Double): Pair<Double, Double> {
        val dx = worldX - originX
        val dz = worldZ - originZ
        val rx = dx * cosT - dz * sinT
        val ry = dx * sinT + dz * cosT
        return (gridX + rx / cellMeters) to (gridY + ry / cellMeters)
    }

    /** AR 世界中的水平方向 (dx, dz) → 地圖上的方向（8 方向取最接近的）。 */
    fun toGridDirection(worldDx: Double, worldDz: Double): Direction? {
        val rx = worldDx * cosT - worldDz * sinT
        val ry = worldDx * sinT + worldDz * cosT
        if (hypot(rx, ry) < 1e-6) return null
        val deg = Math.toDegrees(atan2(rx, -ry)) // 與正北（-y）的順時針夾角
        val idx = Math.floorMod(Math.round(deg / 45.0).toInt(), 8)
        return Direction.entries[idx]
    }

    companion object {
        /** 法線的水平分量小於此值（圖卡平放在桌上、天花板）時無法判斷朝向。 */
        const val MIN_HORIZONTAL_NORMAL = 0.5

        /**
         * @param imageX 圖卡中心在 AR 世界的 X、Z
         * @param normalX 圖卡法線（從卡面朝外）在 AR 世界的 X、Z 分量
         * @return 法線太接近垂直時為 null
         */
        fun fromMarker(
            marker: ArMarker,
            imageX: Double, imageZ: Double,
            normalX: Double, normalZ: Double,
            cellMeters: Double,
        ): ArAlignment? {
            if (hypot(normalX, normalZ) < MIN_HORIZONTAL_NORMAL) return null
            val theta = atan2(marker.facing.dy.toDouble(), marker.facing.dx.toDouble()) - atan2(normalZ, normalX)
            return ArAlignment(cos(theta), sin(theta), imageX, imageZ, marker.wallX, marker.wallY, cellMeters)
        }
    }
}

/**
 * AR 定位：把 ARCore 相機位置換成格子。純 Kotlin，方便單元測試。
 *
 * - 掃到圖卡 → [align] 建立座標轉換（並清除手動修正）。
 * - 每一幀 → [cellAt] 算出相機所在的格子；不可走時吸附到最近的可走格（VIO 誤差、貼牆）。
 * - 方向鍵或換樓層把位置改到某格時 → [pinTo] 加上修正量，讓下一幀的結果停在那一格。
 */
class ArPositionTracker(private val map: BuildingMap) {
    var alignment: ArAlignment? = null
        private set
    private var offsetX = 0.0
    private var offsetY = 0.0
    private var lastRaw: Pair<Double, Double>? = null

    val isAligned: Boolean get() = alignment != null

    fun align(alignment: ArAlignment) {
        this.alignment = alignment
        offsetX = 0.0
        offsetY = 0.0
    }

    fun reset() {
        alignment = null
        lastRaw = null
        offsetX = 0.0
        offsetY = 0.0
    }

    /** 相機在 AR 世界的 (x, z) → [floor] 上的格子；尚未對齊或附近沒有可走格時為 null。 */
    fun cellAt(worldX: Double, worldZ: Double, floor: Int): GridPosition? {
        val a = alignment ?: return null
        val raw = a.toGrid(worldX, worldZ)
        lastRaw = raw
        return snap(floor, raw.first + offsetX, raw.second + offsetY)
    }

    /** 調整修正量，讓最近一次的相機位置落在 [cell]。 */
    fun pinTo(cell: GridPosition) {
        val raw = lastRaw ?: return
        offsetX = cell.x + 0.5 - raw.first
        offsetY = cell.y + 0.5 - raw.second
    }

    private fun snap(level: Int, gx: Double, gy: Double): GridPosition? {
        val cx = floor(gx).toInt()
        val cy = floor(gy).toInt()
        val here = GridPosition(level, cx, cy)
        if (map.isWalkable(here)) return here
        for (r in 1..SNAP_RADIUS) {
            val ring = (-r..r).flatMap { dy -> (-r..r).map { dx -> GridPosition(level, cx + dx, cy + dy) } }
                .filter { maxOf(kotlin.math.abs(it.x - cx), kotlin.math.abs(it.y - cy)) == r && map.isWalkable(it) }
            ring.minWithOrNull(compareBy<GridPosition> { hypot(it.x + 0.5 - gx, it.y + 0.5 - gy) }.thenBy { it.y }.thenBy { it.x })
                ?.let { return it }
        }
        return null
    }

    companion object {
        /** 相機落在不可走格時，往外找可走格的最大距離（格）。 */
        const val SNAP_RADIUS = 3
    }
}
