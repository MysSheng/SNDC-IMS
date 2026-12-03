package icdf.sndc.ims.ui.navigation.session

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.NavConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 氣壓來源（hPa）；尚無讀數時為 null。 */
interface PressureSource {
    val pressureHpa: StateFlow<Float?>
}

/** 測試用：由導航畫面的「上樓／下樓」除錯按鈕模擬氣壓變化（上樓 = 氣壓下降）。 */
class SimulatedPressureSource(initialHpa: Float = 1013.25f) : PressureSource {
    private val _pressure = MutableStateFlow<Float?>(initialHpa)
    override val pressureHpa: StateFlow<Float?> = _pressure.asStateFlow()

    fun change(deltaHpa: Float) {
        _pressure.value = (_pressure.value ?: 1013.25f) + deltaHpa
    }
}

/**
 * 換樓層判定：使用者站在 `S` 格（換樓層緩衝區）內，且氣壓相對於「進入 S 區前」的基準
 * 下降超過 [NavConfig.floorChangePressureHpa] → 上樓；上升超過門檻 → 下樓。
 *
 * - 在 S 區外，基準隨時更新（抵銷天氣造成的緩慢氣壓漂移）。
 * - 在 S 區內走動不會重設基準，所以邊爬樓梯邊移動也能累積到門檻。
 * - 換樓層後以當下氣壓為新基準，可連續換多層。
 * - S 區外的氣壓變化一律不換樓層。
 *
 * 純 Kotlin，不依賴 Android；感測器的實作見 [SensorPressureSource]。
 */
class FloorChangeDetector(private val map: BuildingMap, private val config: NavConfig = map.config) {
    private var baseline: Float? = null

    /**
     * 收到一筆（位置, 氣壓）。判定要換樓層時回傳另一層的落點（同一 (x, y)），否則為 null。
     */
    fun onSample(position: GridPosition, pressureHpa: Float?): GridPosition? {
        if (pressureHpa == null) return null
        if (!map.isStair(position)) {
            baseline = pressureHpa
            return null
        }
        val base = baseline ?: run { baseline = pressureHpa; return null }
        val delta = pressureHpa - base
        val toFloor = when {
            delta <= -config.floorChangePressureHpa -> position.floor + 1
            delta >= config.floorChangePressureHpa -> position.floor - 1
            else -> return null
        }
        baseline = pressureHpa
        return map.stairTransfer(position, toFloor)?.landing
    }
}
