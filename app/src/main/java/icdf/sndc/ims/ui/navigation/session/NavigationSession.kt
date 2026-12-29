package icdf.sndc.ims.ui.navigation.session

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.Instruction
import icdf.sndc.ims.ui.navigation.routing.InstructionGenerator
import icdf.sndc.ims.ui.navigation.routing.Maneuver
import icdf.sndc.ims.ui.navigation.routing.PathSimplifier
import icdf.sndc.ims.ui.navigation.routing.RerouteMonitor
import icdf.sndc.ims.ui.navigation.routing.Route
import icdf.sndc.ims.ui.navigation.routing.Router
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.ceil

/** 導航目的地：資料庫的 site|floor|room 中的樓層與房間 id，[name] 為顯示名稱。 */
data class NavDestination(val floor: Int, val roomId: String, val name: String)

/** 剩餘路線在某一層的折線（已合併共線段），用來畫藍線。 */
data class RouteSegment(val floor: Int, val points: List<GridPosition>)

enum class NavError {
    /** 對照表中找不到此房間的門格（或門外沒有走廊側的格子）。 */
    NO_DOOR,
    /** 從目前位置無法到達目的地。 */
    NO_ROUTE,
}

/** 導航畫面需要的全部狀態；UI 只讀取、不計算。 */
data class NavigationState(
    val position: GridPosition,
    /** 使用者標記的箭頭方向 = 最後一次移動的方向。 */
    val heading: Direction,
    val destination: NavDestination,
    val route: Route? = null,
    /** 使用者在 [route] 上的進度（path 索引），走過的部分不再顯示。 */
    val progressIndex: Int = 0,
    val remainingSegments: List<RouteSegment> = emptyList(),
    /** 上方 bar 顯示的動作：下一個指示很遠時為「直行」，否則為下一個指示本身。 */
    val bannerManeuver: Maneuver? = null,
    val nextInstruction: Instruction? = null,
    val distanceToNextMeters: Double = 0.0,
    val remainingMeters: Double = 0.0,
    val etaSeconds: Int = 0,
    val arrived: Boolean = false,
    val rerouteCount: Int = 0,
    val error: NavError? = null,
    /** 目前站在 S 格（換樓層緩衝區）。 */
    val inStairZone: Boolean = false,
    /** 站在 S 區且這座樓梯可以上樓／下樓（除錯用「上樓／下樓」按鈕據此顯示）。 */
    val canGoUp: Boolean = false,
    val canGoDown: Boolean = false,
    /** 下一個指示是上／下樓，且使用者已經在要使用的那座樓梯的 S 區內（等待氣壓判定換樓層）。 */
    val atStairs: Boolean = false,
) {
    /** 路線終點（門外那一格）。 */
    val routeEnd: GridPosition? get() = route?.end
}

/**
 * 一次導航的狀態機（純 Kotlin）：每收到一個位置就更新進度、偵測偏離並重算、產生下一個指示。
 *
 * @param areaOf 格子所在區域的顯示名稱（「右轉，進入走廊」）；可不提供。
 */
class NavigationSession(
    private val map: BuildingMap,
    val destination: NavDestination,
    start: GridPosition,
    private val areaOf: (GridPosition) -> String? = { null },
) {
    private val config = map.config
    private val router = Router(map)
    private val targets: List<GridPosition> = map.doorOutsideCells(destination.floor, destination.roomId)
    private var instructions: List<Instruction> = emptyList()

    private val _state = MutableStateFlow(NavigationState(position = start, heading = Direction.S, destination = destination))
    val state: StateFlow<NavigationState> = _state.asStateFlow()

    init {
        restartFrom(start)
    }

    /**
     * 從 [start] 重新開始（不算偏離重算），例如 AR 模式掃到圖卡、得知使用者真正的位置時。
     * 箭頭朝向路線的第一步。
     */
    fun restartFrom(start: GridPosition): NavigationState {
        val first = plan(start, rerouteCount = _state.value.rerouteCount)
        val path = first.route?.path
        val heading = if (path != null && path.size > 1) Direction.of(path[1].x - path[0].x, path[1].y - path[0].y) else null
        return first.copy(heading = heading ?: Direction.S).also { _state.value = it }
    }

    /** 收到新的位置。 */
    fun update(position: GridPosition): NavigationState {
        val prev = _state.value
        val heading = if (position.floor == prev.position.floor)
            Direction.of(position.x - prev.position.x, position.y - prev.position.y) ?: prev.heading
        else prev.heading

        val route = prev.route
        val next = if (route == null) {
            plan(position, prev.rerouteCount)
        } else {
            val progress = RerouteMonitor.progress(route, prev.progressIndex, position)
            val stairIndex = waitingStairIndex(route, prev.progressIndex, position)
            when {
                RerouteMonitor.hasArrived(route, position, config) ->
                    derive(prev.copy(position = position), route, route.path.lastIndex)
                // 在路線要使用的樓梯 S 區內走動（等待換樓層）不算偏離
                stairIndex != null -> derive(prev.copy(position = position), route, progress?.index ?: stairIndex)
                // 離開路線（超過 offRouteChebyshev），或換到路線此刻沒有的樓層 → 重算
                RerouteMonitor.isOffRoute(progress, config) -> plan(position, prev.rerouteCount + 1)
                else -> derive(prev.copy(position = position), route, progress!!.index)
            }
        }
        return next.copy(heading = heading).also { _state.value = it }
    }

    private fun plan(from: GridPosition, rerouteCount: Int): NavigationState {
        val base = NavigationState(position = from, heading = _state.value.heading, destination = destination, rerouteCount = rerouteCount)
        if (targets.isEmpty()) return base.copy(error = NavError.NO_DOOR).withStairFlags()
        val route = router.route(from, targets) ?: return base.copy(error = NavError.NO_ROUTE).withStairFlags()
        instructions = InstructionGenerator.generate(route, config, areaOf, map::isStair)
        return derive(base, route, 0)
    }

    private fun derive(base: NavigationState, route: Route, progressIndex: Int): NavigationState {
        val cum = route.cumulativeMeters
        val arrived = RerouteMonitor.hasArrived(route, base.position, config)
        val next = if (arrived) instructions.last()
        else instructions.firstOrNull { it.pathIndex > progressIndex || (it.isStairs && it.endIndex >= progressIndex) } ?: instructions.last()
        val toNext = (cum[next.pathIndex] - cum[progressIndex]).coerceAtLeast(0.0)
        val pos = base.position
        val inStair = map.isStair(pos)
        val atStairs = !arrived && next.isStairs && inStair &&
            map.stairGroupAt(pos) === map.stairGroupAt(route.path[next.endIndex])
        val remaining = if (arrived) 0.0 else (route.totalMeters - cum[progressIndex]).coerceAtLeast(0.0)
        val banner = when {
            arrived -> Maneuver.ARRIVE
            toNext > STRAIGHT_BANNER_METERS -> Maneuver.STRAIGHT
            else -> next.maneuver
        }
        return base.copy(
            route = route,
            progressIndex = progressIndex,
            remainingSegments = if (arrived) emptyList() else segments(route.path.subList(progressIndex, route.path.size)),
            bannerManeuver = banner,
            nextInstruction = next,
            distanceToNextMeters = toNext,
            remainingMeters = remaining,
            etaSeconds = ceil(remaining / config.walkSpeedMps).toInt(),
            arrived = arrived,
            error = null,
            atStairs = atStairs,
        ).withStairFlags()
    }

    /** 依目前位置填入 S 區相關旗標（也用於規劃失敗的狀態）。 */
    private fun NavigationState.withStairFlags(): NavigationState {
        val inStair = map.isStair(position)
        return copy(
            inStairZone = inStair,
            canGoUp = inStair && map.stairTransfer(position, position.floor + 1) != null,
            canGoDown = inStair && map.stairTransfer(position, position.floor - 1) != null,
        )
    }

    /**
     * 使用者站在路線下一次換樓層所用樓梯的 S 區內時，回傳對應的路線索引（否則 null）：
     * - 在出發層的 S 區（等待換樓層）→ 換樓層前最後一格；
     * - 在抵達層的 S 區（剛換完樓層，落點不一定剛好是路線上的那一格）→ 換樓層後第一格。
     * 這兩種情況都不算偏離。
     */
    private fun waitingStairIndex(route: Route, fromIndex: Int, position: GridPosition): Int? {
        if (!map.isStair(position)) return null
        val path = route.path
        val group = map.stairGroupAt(position) ?: return null
        val start = (fromIndex - 1).coerceAtLeast(0)
        val cross = (start until path.lastIndex).firstOrNull { path[it].floor != path[it + 1].floor } ?: return null
        return when {
            // 已經走過這次換樓層（進度在抵達層）又回到出發層 → 不豁免，視為換到非預期樓層
            fromIndex <= cross && path[cross].floor == position.floor && map.stairGroupAt(path[cross]) === group -> cross
            path[cross + 1].floor == position.floor && map.stairGroupAt(path[cross + 1]) === group -> cross + 1
            else -> null
        }
    }

    private fun segments(path: List<GridPosition>): List<RouteSegment> =
        PathSimplifier.collinear(path).map { RouteSegment(it.floor, it.points(path)) }

    companion object {
        /** 下一個指示超過這個距離時，上方 bar 先顯示「直行」。 */
        const val STRAIGHT_BANNER_METERS = 15.0
    }
}
