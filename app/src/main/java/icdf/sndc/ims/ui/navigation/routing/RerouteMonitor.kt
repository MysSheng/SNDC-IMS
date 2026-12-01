package icdf.sndc.ims.ui.navigation.routing

/** 使用者在路線上的進度：[index] = 剩餘路線上最近的格子，[distance] = 與它的 Chebyshev 距離。 */
data class RouteProgress(val index: Int, val distance: Int)

/** 偏離判斷與進度追蹤（純函式）。 */
object RerouteMonitor {
    /**
     * 在剩餘路線（path\[[fromIndex]..]）上找與 [position] 同層、Chebyshev 距離最短的格子；
     * 距離相同時取較前面的。剩餘路線沒有同一層的格子時回傳 null（例如換到別層）。
     */
    fun progress(route: Route, fromIndex: Int, position: GridPosition): RouteProgress? {
        var best: RouteProgress? = null
        for (i in fromIndex.coerceIn(0, route.path.lastIndex)..route.path.lastIndex) {
            val d = route.path[i].chebyshev(position)
            if (d == Int.MAX_VALUE) continue
            if (best == null || d < best.distance) best = RouteProgress(i, d)
        }
        return best
    }

    /** 偏離：剩餘路線上沒有同層格子，或最短距離大於門檻（預設 3 格）。 */
    fun isOffRoute(progress: RouteProgress?, config: NavConfig = NavConfig.DEFAULT): Boolean =
        progress == null || progress.distance > config.offRouteChebyshev

    /** 抵達：與終點同層且距離小於等於門檻（預設 1 格）。 */
    fun hasArrived(route: Route, position: GridPosition, config: NavConfig = NavConfig.DEFAULT): Boolean =
        route.end.chebyshev(position) <= config.arrivalChebyshev
}
