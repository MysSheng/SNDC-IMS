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
 * 測試用：由畫面上的方向按鈕模擬移動。每次移動一格，目標格不可走就不動。
 * 從非 `S` 格走進 `S` 格 → 自動換到另一層，落在配對樓梯群中距離最近的 `S` 格。
 */
class SimulatedPositionProvider(private val map: BuildingMap, start: GridPosition) : PositionProvider {
    private val _position = MutableStateFlow(start)
    override val position: StateFlow<GridPosition> = _position.asStateFlow()

    /** @return 是否有移動。 */
    fun move(direction: Direction): Boolean {
        val current = _position.value
        val next = GridPosition(current.floor, current.x + direction.dx, current.y + direction.dy)
        if (!map.isWalkable(next)) return false
        _position.value = if (map.isStair(next) && !map.isStair(current)) map.stairTransfer(next)?.landing ?: next else next
        return true
    }

    fun reset(to: GridPosition) {
        _position.value = to
    }
}

/** 導航除錯開關集中管理：正式版（release）關閉模擬移動按鈕。 */
object NavDebug {
    val simulatedMovement: Boolean get() = icdf.sndc.ims.BuildConfig.DEBUG
}
