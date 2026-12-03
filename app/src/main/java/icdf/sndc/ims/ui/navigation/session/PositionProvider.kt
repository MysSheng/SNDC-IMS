package icdf.sndc.ims.ui.navigation.session

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 使用者目前位置的來源。定位模組完成後，實作此介面取代 [SimulatedPositionProvider] 即可；
 * 換樓層時直接回報新樓層的格子。
 */
interface PositionProvider {
    val position: StateFlow<GridPosition>
}

/**
 * 測試用：由畫面上的方向按鈕模擬移動。每次移動一格（只在同一層），目標格不可走就不動。
 * 走進 `S` 格不會自動換樓層；換樓層由 [FloorChangeDetector]（S 區＋氣壓變化）判定後呼叫 [relocate]。
 */
class SimulatedPositionProvider(private val map: BuildingMap, start: GridPosition) : PositionProvider {
    private val _position = MutableStateFlow(start)
    override val position: StateFlow<GridPosition> = _position.asStateFlow()

    /** @return 是否有移動。 */
    fun move(direction: Direction): Boolean {
        val current = _position.value
        val next = GridPosition(current.floor, current.x + direction.dx, current.y + direction.dy)
        if (!map.isWalkable(next)) return false
        _position.value = next
        return true
    }

    /** 直接移到 [to]（換樓層後的落點）。 */
    fun relocate(to: GridPosition) {
        _position.value = to
    }
}

/** 導航除錯開關集中管理：正式版（release）關閉模擬移動與模擬上下樓按鈕。 */
object NavDebug {
    val simulatedMovement: Boolean get() = icdf.sndc.ims.BuildConfig.DEBUG
}
