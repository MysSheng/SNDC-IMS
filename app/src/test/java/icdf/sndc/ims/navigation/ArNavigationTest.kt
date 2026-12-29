package icdf.sndc.ims.navigation

import icdf.sndc.ims.ui.navigation.ar.ArAlignment
import icdf.sndc.ims.ui.navigation.ar.ArMarker
import icdf.sndc.ims.ui.navigation.ar.ArMarkerSpec
import icdf.sndc.ims.ui.navigation.ar.ArMarkers
import icdf.sndc.ims.ui.navigation.ar.ArPositionTracker
import icdf.sndc.ims.ui.navigation.ar.NavMode
import icdf.sndc.ims.ui.navigation.ar.NavModeResolver
import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.FloorGrid
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.session.NavDestination
import icdf.sndc.ims.ui.navigation.session.NavigationSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AR 導航的純 Kotlin 部分：圖卡設定、AR 世界 ↔ 格子的座標轉換、AR 定位、模式切換規則。 */
class ArNavigationTest {

    private fun grid(floor: Int, vararg rows: String): FloorGrid =
        FloorGrid.parse(floor, rows.mapIndexed { y, r -> "$y $r" }.joinToString("\n"))

    /** 一條東西向走廊（大門 G 從 (1,0) 進來），北側牆上 (3,1) 貼一張朝南的圖卡；房間 R1 的門在 (5,1)。 */
    private fun corridor(): BuildingMap = BuildingMap(
        listOf(grid(1,
            "#G#########",
            "#.###D#####",
            "#.........#",
            "#.........#",
            "#.........#",
            "###########",
        )),
        roomDoors = mapOf(1 to mapOf("R1" to listOf(GridPosition(1, 5, 1)))),
    )

    private fun spec(cellX: Int = 3, cellY: Int = 1, facing: String = "S") =
        ArMarkerSpec(id = "card", image = "card.jpg", widthM = 0.15f, floor = 1, cellX = cellX, cellY = cellY, facing = facing)

    private fun marker(map: BuildingMap = corridor()): ArMarker = ArMarkers.resolve(spec(), map).getOrThrow()

    // ---- 圖卡設定 ----

    @Test
    fun markers_parseJson() {
        val specs = ArMarkers.parse(
            """{"note":"x","markers":[{"id":"card_2F_R04","image":"a.jpg","widthM":0.15,"heightM":1.5,"floor":2,"room":"R04","cellX":7,"cellY":3,"facing":"S"}]}""",
        )
        assertEquals(1, specs.size)
        assertEquals("card_2F_R04", specs[0].id)
        assertEquals(0.15f, specs[0].widthM, 1e-6f)
        assertEquals(7 to 3, specs[0].cellX to specs[0].cellY)
    }

    @Test
    fun marker_userCellIsOneCellInFrontOfCard() {
        val m = marker()
        assertEquals(Direction.S, m.facing)
        assertEquals(GridPosition(1, 3, 2), m.standCell)
        // 圖卡中心在牆格與前方格子的交界上
        assertEquals(3.5, m.wallX, 1e-9)
        assertEquals(2.0, m.wallY, 1e-9)
        assertEquals(Direction.W, ArMarkers.parseFacing("左"))
        assertEquals(Direction.N, ArMarkers.parseFacing("north"))
    }

    @Test
    fun marker_rejectsBadFacingOrBlockedFront() {
        val map = corridor()
        assertTrue(ArMarkers.resolve(spec(facing = "SE"), map).isFailure)
        // 朝北：前方 (3,0) 是牆 → 不合法
        assertTrue(ArMarkers.resolve(spec(facing = "N"), map).isFailure)
    }

    // ---- 座標轉換 ----

    @Test
    fun alignment_mapsCardAndFrontOfCard() {
        val m = marker()
        val cell = m.cellMetersForTest()
        // 圖卡在 AR 世界 (1, -2)，卡面朝 +X
        val a = ArAlignment.fromMarker(m, 1.0, -2.0, 1.0, 0.0, cell)!!
        val (gx, gy) = a.toGrid(1.0, -2.0)
        assertEquals(m.wallX, gx, 1e-9)
        assertEquals(m.wallY, gy, 1e-9)
        // 站在卡前 2 格（沿法線）→ 地圖上往南 2 格
        val (fx, fy) = a.toGrid(1.0 + 2 * cell, -2.0)
        assertEquals(m.wallX, fx, 1e-9)
        assertEquals(m.wallY + 2, fy, 1e-9)
        // 面對圖卡時的右手邊（AR 世界 -Z）= 地圖上的東（+x）
        val (rx, ry) = a.toGrid(1.0 + 2 * cell, -2.0 - 3 * cell)
        assertEquals(m.wallX + 3, rx, 1e-9)
        assertEquals(m.wallY + 2, ry, 1e-9)
        assertEquals(Direction.E, a.toGridDirection(0.0, -1.0))
        assertEquals(Direction.S, a.toGridDirection(1.0, 0.0))
    }

    @Test
    fun alignment_rejectsCardLyingFlat() {
        assertNull(ArAlignment.fromMarker(marker(), 0.0, 0.0, 0.1, 0.1, 0.548))
    }

    @Test
    fun tracker_snapsToWalkableAndCanBePinned() {
        val map = corridor()
        val m = marker(map)
        val cell = 0.548
        val t = ArPositionTracker(map)
        assertNull(t.cellAt(0.0, 0.0, 1)) // 還沒對齊
        t.align(ArAlignment.fromMarker(m, 0.0, 0.0, 0.0, 1.0, cell)!!) // 卡面朝 +Z
        // 卡前 0.5 格：(3.5, 2.5) → (3, 2)
        assertEquals(GridPosition(1, 3, 2), t.cellAt(0.0, 0.5 * cell, 1))
        // 鑽進牆裡（卡後方）→ 吸附到最近的可走格
        assertEquals(GridPosition(1, 3, 2), t.cellAt(0.0, -0.4 * cell, 1))
        // 方向鍵把位置改到 (4, 2) 後，同一個相機位置就對到 (4, 2)
        t.cellAt(0.0, 0.5 * cell, 1)
        t.pinTo(GridPosition(1, 4, 2))
        assertEquals(GridPosition(1, 4, 2), t.cellAt(0.0, 0.5 * cell, 1))
        // 重新掃到圖卡 → 清除手動修正
        t.align(ArAlignment.fromMarker(m, 0.0, 0.0, 0.0, 1.0, cell)!!)
        assertEquals(GridPosition(1, 3, 2), t.cellAt(0.0, 0.5 * cell, 1))
        t.reset()
        assertNull(t.cellAt(0.0, 0.5 * cell, 1))
    }

    // ---- 模式切換與起點 ----

    @Test
    fun modeResolver_fallsBackToFlat() {
        assertEquals(NavMode.AR, NavModeResolver.resolve(NavMode.AR, null, arSupported = null, cameraGranted = null))
        assertEquals(NavMode.FLAT, NavModeResolver.resolve(NavMode.AR, null, arSupported = false, cameraGranted = true))
        assertEquals(NavMode.FLAT, NavModeResolver.resolve(NavMode.AR, null, arSupported = true, cameraGranted = false))
        assertEquals(NavMode.FLAT, NavModeResolver.resolve(NavMode.FLAT, null, arSupported = true, cameraGranted = true))
        // 之後的自動來源（手機朝向）優先於手動選擇，但仍受支援度限制
        assertEquals(NavMode.FLAT, NavModeResolver.resolve(NavMode.AR, NavMode.FLAT, arSupported = true, cameraGranted = true))
        assertEquals(NavMode.FLAT, NavModeResolver.resolve(NavMode.FLAT, NavMode.AR, arSupported = false, cameraGranted = true))
    }

    @Test
    fun session_restartFromCardCell_isNotAReroute() {
        val map = corridor()
        val session = NavigationSession(map, NavDestination(1, "R1", "R1"), map.startCell()!!)
        val stand = marker(map).standCell
        val s = session.restartFrom(stand)
        assertEquals(stand, s.route!!.start)
        assertEquals(0, s.rerouteCount)
        assertNotNull(s.nextInstruction)
        // 之後照常更新
        assertEquals(0, session.update(s.route!!.path[1]).rerouteCount)
    }

    private fun ArMarker.cellMetersForTest(): Double = 0.548
}
