package icdf.sndc.ims.ui.navigation.session

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.ar.core.ArCoreApk
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.Floor
import icdf.sndc.ims.ui.navigation.FloorPlanData
import icdf.sndc.ims.ui.navigation.FloorPlanLoader
import icdf.sndc.ims.ui.navigation.ar.ArAlignment
import icdf.sndc.ims.ui.navigation.ar.ArFrameListener
import icdf.sndc.ims.ui.navigation.ar.ArMarker
import icdf.sndc.ims.ui.navigation.ar.ArMarkerImage
import icdf.sndc.ims.ui.navigation.ar.ArMarkers
import icdf.sndc.ims.ui.navigation.ar.ArPositionTracker
import icdf.sndc.ims.ui.navigation.ar.ArStatus
import icdf.sndc.ims.ui.navigation.ar.NavMode
import icdf.sndc.ims.ui.navigation.ar.NavModeController
import icdf.sndc.ims.ui.navigation.ar.NavModeResolver
import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.FloorGrid
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.NavConfig
import icdf.sndc.ims.ui.navigation.routing.floorLabel
import icdf.sndc.ims.ui.navigation.routing.parseFloorLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** 導航畫面的狀態：載入中／錯誤／導航中，以及平面／AR 模式。 */
data class IndoorNavUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    /** 樓層數字 → 平面圖（SVG 渲染與房間範圍）。 */
    val plans: Map<Int, FloorPlanData> = emptyMap(),
    val nav: NavigationState? = null,
    val simulatedMovement: Boolean = NavDebug.simulatedMovement,
    /** 實際使用的模式（不支援 AR 或拒絕相機權限時一律平面）。 */
    val mode: NavMode = NavMode.FLAT,
    /** 使用者選擇的模式（右上角切換鈕）。 */
    val preferredMode: NavMode = NavMode.AR,
    /** 裝置是否支援 ARCore；null = 檢查中。 */
    val arSupported: Boolean? = null,
    /** 相機權限；null = 還沒問。 */
    val cameraGranted: Boolean? = null,
    val arStatus: ArStatus = ArStatus.STARTING,
    /** AR 模式下已掃到圖卡、知道使用者的位置。 */
    val arLocalized: Boolean = false,
    val arMarkerImages: List<ArMarkerImage> = emptyList(),
    /** AR 相關提示（例如沒有圖卡設定、圖卡無法辨識、不支援 AR）。 */
    val arMessage: String? = null,
)

/**
 * 室內導航：讀取格子地圖／門格對照表／平面圖／AR 圖卡，建立 [NavigationSession]。
 *
 * - 位置的唯一來源是 [SimulatedPositionProvider]：平面模式由方向按鈕移動；AR 模式由 ARCore 相機位置換算成格子後寫入。
 *   兩種模式共用同一個位置，所以 AR 掃到圖卡後切回平面，會從 AR 最後的位置繼續。
 * - 起點：平面模式從 1F 大門出發；AR 模式第一次掃到圖卡時，從當下所在的格子重新開始。
 * - 換樓層由 [FloorChangeDetector] 依 S 區＋氣壓（目前為模擬氣壓／「上樓、下樓」按鈕）判定。
 */
class IndoorNavViewModel(
    context: Context,
    private val floorLabelArg: String,
    private val roomId: String,
    private val roomName: String,
) : ViewModel(), ArFrameListener {
    private val appContext = context.applicationContext
    private val _ui = MutableStateFlow(IndoorNavUiState())
    val ui: StateFlow<IndoorNavUiState> = _ui.asStateFlow()

    private val modeController = NavModeController(appContext)
    private var provider: SimulatedPositionProvider? = null
    private var session: NavigationSession? = null
    private var tracker: ArPositionTracker? = null
    private var config: NavConfig = NavConfig.DEFAULT
    private var markers: Map<String, ArMarker> = emptyMap()
    private val pressure = SimulatedPressureSource()

    /** ARCore 回呼（GL 執行緒）與按鈕（主執行緒）都會動到 AR 定位狀態，用這個鎖保護。 */
    private val arLock = Any()
    private var lastCamera: Pair<Double, Double>? = null
    private var everLocalized = false

    init {
        _ui.update { it.copy(preferredMode = modeController.preferred.value) }
        recomputeMode()
        viewModelScope.launch { start() }
        viewModelScope.launch { checkArAvailability() }
    }

    // ---- 按鈕 ----

    /** 方向按鈕：移動一格。AR 模式下同時修正 AR 定位，讓相機位置對到新的格子。 */
    fun move(direction: Direction) {
        val sim = provider ?: return
        if (!sim.move(direction)) return
        synchronized(arLock) { tracker?.takeIf { it.isAligned }?.pinTo(sim.position.value) }
    }

    /** 除錯用「上樓／下樓」：模擬氣壓變化（上樓 = 氣壓下降）。只有站在 S 區時，[FloorChangeDetector] 才會據此換樓層。 */
    fun simulateFloorChange(up: Boolean) {
        val delta = config.floorChangePressureHpa * 1.5f
        pressure.change(if (up) -delta else delta)
    }

    /** 右上角切換鈕。 */
    fun setPreferredMode(mode: NavMode) {
        modeController.setPreferred(mode)
        _ui.update {
            // 再次選 AR 時，重新詢問相機權限
            val camera = if (mode == NavMode.AR && it.cameraGranted == false) null else it.cameraGranted
            it.copy(preferredMode = mode, cameraGranted = camera)
        }
        recomputeMode()
    }

    fun onCameraPermission(granted: Boolean) {
        _ui.update {
            it.copy(cameraGranted = granted, arMessage = if (granted) it.arMessage else tr("沒有相機權限，改用平面導航。", "No camera permission; using the floor plan."))
        }
        recomputeMode()
    }

    private fun recomputeMode() {
        val before = _ui.value.mode
        _ui.update { it.copy(mode = NavModeResolver.resolve(it.preferredMode, null, it.arSupported, it.cameraGranted)) }
        if (before == NavMode.AR && _ui.value.mode != NavMode.AR) {
            // 離開 AR：ARCore Session 會被關閉，座標系失效；位置保留，平面模式從這裡繼續
            synchronized(arLock) {
                tracker?.reset()
                lastCamera = null
            }
            _ui.update { it.copy(arLocalized = false, arStatus = ArStatus.STARTING) }
        }
    }

    private suspend fun checkArAvailability() {
        val supported = withContext(Dispatchers.Default) {
            var availability = ArCoreApk.getInstance().checkAvailability(appContext)
            var tries = 0
            while (availability.isTransient && tries++ < 25) {
                delay(200)
                availability = ArCoreApk.getInstance().checkAvailability(appContext)
            }
            // SUPPORTED_NOT_INSTALLED / APK_TOO_OLD 也算支援：開啟 AR 時會請使用者安裝
            availability.isSupported
        }
        _ui.update {
            it.copy(arSupported = supported, arMessage = if (supported) it.arMessage else tr("此裝置不支援 AR，改用平面導航。", "AR is not supported on this device; using the floor plan."))
        }
        recomputeMode()
    }

    // ---- ARCore 回呼（GL 執行緒） ----

    override fun onArStatus(status: ArStatus) {
        when (status) {
            ArStatus.UNSUPPORTED -> _ui.update { it.copy(arSupported = false, arStatus = status, arMessage = tr("此裝置不支援 AR，改用平面導航。", "AR is not supported on this device; using the floor plan.")) }
            ArStatus.INSTALL_DECLINED -> _ui.update { it.copy(arSupported = false, arStatus = status, arMessage = tr("未安裝 Google Play Services for AR，改用平面導航。", "Google Play Services for AR is not installed; using the floor plan.")) }
            else -> _ui.update { it.copy(arStatus = status) }
        }
        if (status == ArStatus.UNSUPPORTED || status == ArStatus.INSTALL_DECLINED) viewModelScope.launch { recomputeMode() }
    }

    override fun onCameraPose(x: Double, z: Double) {
        val sim = provider ?: return
        val cell = synchronized(arLock) {
            lastCamera = x to z
            tracker?.cellAt(x, z, sim.position.value.floor)
        } ?: return
        if (cell != sim.position.value) sim.relocate(cell)
    }

    override fun onImageDetected(id: String, x: Double, z: Double, nx: Double, nz: Double) {
        val sim = provider ?: return
        val s = session ?: return
        val marker = markers[id] ?: return
        val alignment = ArAlignment.fromMarker(marker, x, z, nx, nz, config.cellMeters)
        if (alignment == null) {
            _ui.update { it.copy(arMessage = tr("請把圖卡貼在牆上（直立）再掃描。", "Mount the card upright on a wall, then scan it.")) }
            return
        }
        val (cell, first) = synchronized(arLock) {
            val t = tracker ?: return
            t.align(alignment)
            val cam = lastCamera
            val c = cam?.let { t.cellAt(it.first, it.second, marker.floor) } ?: marker.standCell
            val wasFirst = !everLocalized
            everLocalized = true
            c to wasFirst
        }
        // NavigationSession 只在主執行緒操作。第一次定位：從圖卡處重新開始導航；之後再掃到圖卡只是校正位置
        viewModelScope.launch {
            if (first) s.restartFrom(cell)
            sim.relocate(cell)
            _ui.update { it.copy(nav = s.state.value, arLocalized = true, arMessage = null) }
        }
    }

    override fun onMarkerRejected(id: String, reason: String) {
        _ui.update { it.copy(arMessage = tr("圖卡「$id」特徵太少，ARCore 無法辨識：$reason", "Card \"$id\" cannot be tracked: $reason")) }
    }

    // ---- 載入 ----

    private suspend fun start() {
        val loaded = withContext(Dispatchers.IO) { runCatching { load() } }
        val data = loaded.getOrElse { e ->
            Log.e(TAG, "load indoor map failed", e)
            val msg = if (e is FileNotFoundException)
                tr("找不到室內地圖檔案（app/src/main/assets/maps/）。", "Indoor map files not found (app/src/main/assets/maps/).")
            else tr("無法載入室內地圖：", "Could not load the indoor map: ") + e.message
            _ui.update { it.copy(loading = false, loadError = msg) }
            return
        }
        val map = data.map
        val plans = data.plans
        val floor = parseFloorLabel(floorLabelArg)
        val start = map.startCell()
        if (floor == null || map.grid(floor) == null || start == null) {
            _ui.update { it.copy(loading = false, loadError = tr("此地點尚無室內地圖。", "No indoor map for this location yet.")) }
            return
        }
        config = map.config
        markers = data.markers.associateBy { it.id }
        val name = roomName.ifBlank { plans[floor]?.rooms?.firstOrNull { it.id == roomId }?.name ?: roomId }
        val nav = NavigationSession(map, NavDestination(floor, roomId, name), start) { p -> areaName(plans, p, map.config) }
        val sim = SimulatedPositionProvider(map, start)
        synchronized(arLock) { tracker = ArPositionTracker(map) }
        session = nav
        provider = sim
        _ui.update {
            it.copy(
                loading = false, plans = plans, nav = nav.state.value,
                arMarkerImages = data.images,
                arMessage = it.arMessage ?: data.markerMessage,
            )
        }
        // 換樓層：S 區內＋氣壓變化超過門檻（正式版改用 SensorPressureSource）
        val detector = FloorChangeDetector(map)
        viewModelScope.launch {
            combine(sim.position, pressure.pressureHpa) { pos, hpa -> pos to hpa }.collect { (pos, hpa) ->
                detector.onSample(pos, hpa)?.let { landing ->
                    sim.relocate(landing)
                    synchronized(arLock) { tracker?.takeIf { it.isAligned }?.pinTo(landing) }
                }
            }
        }
        sim.position.collect { pos ->
            val state = nav.update(pos)
            _ui.update { it.copy(nav = state) }
        }
    }

    private class Loaded(
        val map: BuildingMap,
        val plans: Map<Int, FloorPlanData>,
        val markers: List<ArMarker>,
        val images: List<ArMarkerImage>,
        val markerMessage: String?,
    )

    private fun load(): Loaded {
        val assets = appContext.assets
        val grids = Floor.entries.map { f ->
            val n = parseFloorLabel(f.label)!!
            FloorGrid.parse(n, assets.open("maps/floor_${floorLabel(n)}_grid.txt").bufferedReader().use { it.readText() })
        }
        val doors = BuildingMap.parseRoomDoors(assets.open("maps/rooms_nav.json").bufferedReader().use { it.readText() })
        val plans = Floor.entries.associate { f -> parseFloorLabel(f.label)!! to FloorPlanLoader.load(appContext, f) }
        val map = BuildingMap(grids, doors)

        // AR 圖卡（選用）：maps/ar/ar_markers.json ＋ 圖檔；缺檔時 AR 模式只顯示提示
        val problems = mutableListOf<String>()
        val specs = try {
            ArMarkers.parse(assets.open("maps/ar/ar_markers.json").bufferedReader().use { it.readText() })
        } catch (e: FileNotFoundException) {
            problems += tr("找不到圖卡設定 maps/ar/ar_markers.json", "maps/ar/ar_markers.json not found")
            emptyList()
        } catch (e: Exception) {
            problems += tr("圖卡設定格式錯誤：", "Bad ar_markers.json: ") + e.message
            emptyList()
        }
        val markers = mutableListOf<ArMarker>()
        val images = mutableListOf<ArMarkerImage>()
        for (spec in specs) {
            val marker = ArMarkers.resolve(spec, map).getOrElse { problems += it.message ?: spec.id; null } ?: continue
            val bitmap = try {
                decodeMarker("maps/ar/${spec.image}")
            } catch (e: Exception) {
                problems += tr("找不到圖卡圖片 maps/ar/${spec.image}", "Card image maps/ar/${spec.image} not found")
                null
            } ?: continue
            markers += marker
            images += ArMarkerImage(marker.id, bitmap, marker.widthM)
        }
        problems.forEach { Log.w(TAG, it) }
        return Loaded(map, plans, markers, images, problems.firstOrNull())
    }

    /** 讀圖卡圖片並縮小到長邊不超過 [MAX_MARKER_PX]（ARCore 不需要大圖，加入資料庫也比較快）。 */
    private fun decodeMarker(path: String): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_MARKER_PX) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        return appContext.assets.open(path).use { BitmapFactory.decodeStream(it, null, opts) }
    }

    companion object {
        private const val TAG = "IndoorNav"
        private const val MAX_MARKER_PX = 1024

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
