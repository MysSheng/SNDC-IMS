package icdf.sndc.ims.ui.navigation.routing

/**
 * 一座樓梯的水平長度設定。[anchor] 為該樓梯任一樓層的任一個 `S` 格，用來辨認是哪一座樓梯。
 */
data class StairSpec(val name: String, val anchor: GridPosition, val horizontalLengthCells: Int)

/**
 * 室內導航的可調參數（集中在這裡，之後可直接改數值）。
 *
 * 樓梯：跨樓層邊成本 = 水平長度(格) × [stairLengthFactor] + [stairFixedCost]；室內、室外樓梯同一公式，室外不另加權。
 * 樓梯的水平長度目前是依平面圖估計（室內樓梯間 9 格、室外逃生梯 10 格），實際量測後請改 [stairs]。
 */
data class NavConfig(
    /** 一格 = 54.8 cm。 */
    val cellMeters: Double = 0.548,
    /** 一格 = 20 SVG 單位；格子 (x, y) 中心 = SVG (x*20+10, y*20+10)。 */
    val svgUnitsPerCell: Float = 20f,
    /** 預估時間用的步行速度（m/s）。 */
    val walkSpeedMps: Double = 1.2,

    // ---- 路徑成本 ----
    /** 方向改變 45° / 90° / 135° / 180° 的懲罰。 */
    val turnPenalty45: Double = 0.2,
    val turnPenalty90: Double = 0.5,
    val turnPenalty135: Double = 0.8,
    val turnPenalty180: Double = 1.0,
    /** 走進與牆（或建築外）相鄰的格子時加的成本，讓路線走在走廊中間。 */
    val wallPenalty: Double = 0.3,
    val stairLengthFactor: Double = 2.0,
    val stairFixedCost: Double = 10.0,
    /** 未在 [stairs] 中設定的樓梯用此水平長度。 */
    val defaultStairLengthCells: Int = 9,
    val stairs: List<StairSpec> = listOf(
        StairSpec("indoor", GridPosition(1, 34, 22), 9),
        StairSpec("outdoor-exit", GridPosition(1, 3, 16), 10),
    ),

    // ---- 導航中 ----
    /**
     * 換樓層判定：站在 `S` 格時，氣壓相對於進入 S 區前的基準下降（上樓）或上升（下樓）超過此值（hPa）。
     * 0.35 hPa 約等於 3 m 高度差；**需在現場實測校正**。
     */
    val floorChangePressureHpa: Float = 0.35f,

    /**
     * 與剩餘路線的最短 Chebyshev 距離大於此值 → 重新規劃。
     * 0 = 一離開路線就重算（斜走時經過的轉角格不算離開，見 [RerouteMonitor.progress]）；想放寬可改成 1～3。
     */
    val offRouteChebyshev: Int = 0,
    /** 與終點的 Chebyshev 距離小於等於此值 → 已抵達。 */
    val arrivalChebyshev: Int = 1,
    /** 指示用折線簡化（Ramer–Douglas–Peucker）的容許誤差（格），避免斜走鋸齒產生多餘的「稍向左/右」。 */
    val simplifyEpsilonCells: Double = 0.75,
    /** 同方向的連續兩個轉折距離小於此值（格）時合併成一個指示（例如兩個 45° 合成一個「右轉」）。 */
    val turnMergeCells: Double = 5.0,
    /** 距離該層路段終點（樓梯或目的地）小於等於此值（格）的轉折不產生指示。 */
    val ignoreTurnsNearEndCells: Int = 2,
) {
    fun stairCost(horizontalLengthCells: Int): Double = horizontalLengthCells * stairLengthFactor + stairFixedCost

    companion object {
        val DEFAULT = NavConfig()
    }
}
