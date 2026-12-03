package icdf.sndc.ims.ui.navigation.session

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.Floor
import icdf.sndc.ims.ui.navigation.FloorPlanData
import icdf.sndc.ims.ui.navigation.FloorPlanLoader
import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.FloorGrid
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.NavConfig
import icdf.sndc.ims.ui.navigation.routing.floorLabel
import icdf.sndc.ims.ui.navigation.routing.parseFloorLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 導航畫面的狀態：載入中／錯誤／導航中。 */
data class IndoorNavUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    /** 樓層數字 → 平面圖（SVG 渲染與房間範圍）。 */
    val plans: Map<Int, FloorPlanData> = emptyMap(),
    val nav: NavigationState? = null,
    val simulatedMovement: Boolean = NavDebug.simulatedMovement,
)

/**
 * 室內導航：讀取格子地圖／門格對照表／平面圖，建立 [NavigationSession]，一律從 1F 大門出發。
 * 位置來源目前為 [SimulatedPositionProvider]（畫面上的方向按鈕）；換樓層由 [FloorChangeDetector] 依 S 區＋模擬氣壓（「上樓／下樓」按鈕）判定。
 */
class IndoorNavViewModel(
    context: Context,
    private val floorLabelArg: String,
    private val roomId: String,
    private val roomName: String,
) : ViewModel() {
    private val appContext = context.applicationContext
    private val _ui = MutableStateFlow(IndoorNavUiState())
    val ui: StateFlow<IndoorNavUiState> = _ui.asStateFlow()

    private var provider: SimulatedPositionProvider? = null
    private val pressure = SimulatedPressureSource()
    private var threshold = NavConfig.DEFAULT.floorChangePressureHpa

    init {
        viewModelScope.launch { start() }
    }

    /** 除錯用方向按鈕：移動一格。 */
    fun move(direction: Direction) {
        provider?.move(direction)
    }

    /**
     * 除錯用「上樓／下樓」：模擬氣壓變化（上樓 = 氣壓下降）。只有站在 S 區時，[FloorChangeDetector] 才會據此換樓層。
     */
    fun simulateFloorChange(up: Boolean) {
        val delta = threshold * 1.5f
        pressure.change(if (up) -delta else delta)
    }

    private suspend fun start() {
        val loaded = withContext(Dispatchers.IO) { runCatching { load() } }
        val (map, plans) = loaded.getOrElse { e ->
            Log.e(TAG, "load indoor map failed", e)
            val msg = if (e is java.io.FileNotFoundException)
                tr("找不到室內地圖檔案（app/src/main/assets/maps/）。", "Indoor map files not found (app/src/main/assets/maps/).")
            else tr("無法載入室內地圖：", "Could not load the indoor map: ") + e.message
            _ui.value = IndoorNavUiState(loading = false, loadError = msg)
            return
        }
        val floor = parseFloorLabel(floorLabelArg)
        val start = map.startCell()
        if (floor == null || map.grid(floor) == null || start == null) {
            _ui.value = IndoorNavUiState(loading = false, loadError = tr("此地點尚無室內地圖。", "No indoor map for this location yet."))
            return
        }
        val name = roomName.ifBlank { plans[floor]?.rooms?.firstOrNull { it.id == roomId }?.name ?: roomId }
        val session = NavigationSession(map, NavDestination(floor, roomId, name), start) { p -> areaName(plans, p, map.config) }
        val sim = SimulatedPositionProvider(map, start).also { provider = it }
        threshold = map.config.floorChangePressureHpa
        _ui.value = IndoorNavUiState(loading = false, plans = plans, nav = session.state.value)
        // 換樓層：S 區內＋氣壓變化超過門檻（正式版改用 SensorPressureSource）
        val detector = FloorChangeDetector(map)
        viewModelScope.launch {
            combine(sim.position, pressure.pressureHpa) { pos, hpa -> pos to hpa }.collect { (pos, hpa) ->
                detector.onSample(pos, hpa)?.let(sim::relocate)
            }
        }
        sim.position.collect { pos ->
            val state = session.update(pos)
            _ui.update { it.copy(nav = state) }
        }
    }

    private fun load(): Pair<BuildingMap, Map<Int, FloorPlanData>> {
        val assets = appContext.assets
        val grids = Floor.entries.map { f ->
            val n = parseFloorLabel(f.label)!!
            FloorGrid.parse(n, assets.open("maps/floor_${floorLabel(n)}_grid.txt").bufferedReader().use { it.readText() })
        }
        val doors = BuildingMap.parseRoomDoors(assets.open("maps/rooms_nav.json").bufferedReader().use { it.readText() })
        val plans = Floor.entries.associate { f -> parseFloorLabel(f.label)!! to FloorPlanLoader.load(appContext, f) }
        return BuildingMap(grids, doors) to plans
    }

    companion object {
        private const val TAG = "IndoorNav"

        /** 格子中心所在的平面圖區域名稱（走廊、大廳等用通用名稱）。 */
        fun areaName(plans: Map<Int, FloorPlanData>, p: GridPosition, config: NavConfig): String? {
            val plan = plans[p.floor] ?: return null
            val u = config.svgUnitsPerCell
            val room = plan.roomAt(p.x * u + u / 2, p.y * u + u / 2) ?: return null
            return when (room.type) {
                "corridor" -> tr("走廊", "the corridor")
                "lobby" -> tr("大廳", "the lobby")
                "stairs" -> tr("樓梯間", "the stairwell")
                "outdoor" -> tr("室外逃生梯", "the outdoor exit stair")
                else -> room.name
            }
        }
    }
}
