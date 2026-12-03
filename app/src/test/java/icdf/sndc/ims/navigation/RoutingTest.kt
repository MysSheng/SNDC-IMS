package icdf.sndc.ims.navigation

import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.FloorGrid
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.InstructionGenerator
import icdf.sndc.ims.ui.navigation.routing.Maneuver
import icdf.sndc.ims.ui.navigation.routing.RerouteMonitor
import icdf.sndc.ims.ui.navigation.routing.Route
import icdf.sndc.ims.ui.navigation.routing.Router
import icdf.sndc.ims.ui.navigation.session.FloorChangeDetector
import icdf.sndc.ims.ui.navigation.session.NavDestination
import icdf.sndc.ims.ui.navigation.session.NavigationSession
import icdf.sndc.ims.ui.navigation.session.SimulatedPositionProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 純 Kotlin 路徑規劃的單元測試（用小型合成地圖，不依賴實際平面圖檔）。 */
class RoutingTest {

    private fun grid(floor: Int, vararg rows: String): FloorGrid =
        FloorGrid.parse(floor, rows.mapIndexed { y, r -> "$y $r" }.joinToString("\n"))

    @Test
    fun parse_skipsCommentsAndReadsRows() {
        val g = FloorGrid.parse(1, "# comment\n#    0123\n 0   #G##\n 1   #..#\n")
        assertEquals(4, g.width)
        assertEquals(2, g.height)
        assertEquals('G', g.charAt(1, 0))
        assertTrue(g.isWalkable(1, 1))
        assertFalse(g.isWalkable(0, 1))
        assertEquals(FloorGrid.OUTSIDE, g.charAt(-1, 0))
    }

    @Test
    fun diagonal_cannotCutWallCorner() {
        val map = BuildingMap(listOf(grid(1, "...", ".#.", "...")))
        val route = Router(map).route(GridPosition(1, 0, 1), listOf(GridPosition(1, 1, 0)))!!
        // (0,1) → (1,0) 斜走會切過 (1,1) 的牆角，必須繞 (0,0)
        assertEquals(listOf(GridPosition(1, 0, 1), GridPosition(1, 0, 0), GridPosition(1, 1, 0)), route.path)
        assertLegalSteps(map, route)
    }

    @Test
    fun diagonal_allowedInOpenSpace() {
        val map = BuildingMap(listOf(grid(1, "...", "...", "...")))
        val route = Router(map).route(GridPosition(1, 0, 0), listOf(GridPosition(1, 2, 2)))!!
        assertEquals(3, route.path.size)
    }

    @Test
    fun multiTarget_picksCheapest() {
        val map = BuildingMap(listOf(grid(1, "..........")))
        val route = Router(map).route(GridPosition(1, 2, 0), listOf(GridPosition(1, 9, 0), GridPosition(1, 0, 0)))!!
        assertEquals(GridPosition(1, 0, 0), route.end)
    }

    @Test
    fun noRoute_returnsNull() {
        val map = BuildingMap(listOf(grid(1, "..#..")))
        assertNull(Router(map).route(GridPosition(1, 0, 0), listOf(GridPosition(1, 4, 0))))
    }

    @Test
    fun distance_usesCellSizeAndDiagonals() {
        val map = BuildingMap(listOf(grid(1, "....", "....", "....")))
        val straight = Router(map).route(GridPosition(1, 0, 0), listOf(GridPosition(1, 3, 0)))!!
        assertEquals(3 * 0.548, straight.totalMeters, 1e-9)
    }

    @Test
    fun turnAngle_leftAndRightRelativeToTravel() {
        val a = GridPosition(1, 0, 5); val b = GridPosition(1, 5, 5)
        // 往東走，再往南（畫面下方）= 右轉；再往北 = 左轉
        assertEquals(Maneuver.RIGHT, InstructionGenerator.classify(InstructionGenerator.turnAngle(a, b, GridPosition(1, 5, 9))))
        assertEquals(Maneuver.LEFT, InstructionGenerator.classify(InstructionGenerator.turnAngle(a, b, GridPosition(1, 5, 1))))
        assertEquals(Maneuver.SLIGHT_RIGHT, InstructionGenerator.classify(InstructionGenerator.turnAngle(a, b, GridPosition(1, 9, 9))))
        assertEquals(Maneuver.U_TURN, InstructionGenerator.classify(InstructionGenerator.turnAngle(a, b, GridPosition(1, 1, 5))))
        assertNull(InstructionGenerator.classify(InstructionGenerator.turnAngle(a, b, GridPosition(1, 9, 5))))
    }

    @Test
    fun instructions_lShapedCorridor_singleTurnThenArrive() {
        val map = BuildingMap(listOf(grid(1,
            "#######",
            "#.....#",
            "#####.#",
            "#####.#",
            "#####.#",
        )))
        val route = Router(map).route(GridPosition(1, 1, 1), listOf(GridPosition(1, 5, 4)))!!
        val ins = InstructionGenerator.generate(route)
        assertEquals(listOf(Maneuver.RIGHT, Maneuver.ARRIVE), ins.map { it.maneuver })
    }

    @Test
    fun reroute_anyDeviationIsOffRoute() {
        val map = BuildingMap(listOf(grid(1, *Array(8) { "...................." })))
        // 固定一條沿 y = 0 的路線（避免貼牆懲罰影響路線位置）
        val path = (0..19).map { GridPosition(1, it, 0) }
        val route = Route(path, 0.0, Router.cumulativeMeters(map, path))
        val on = RerouteMonitor.progress(route, 0, GridPosition(1, 10, 0))
        val off1 = RerouteMonitor.progress(route, 0, GridPosition(1, 10, 1))
        assertEquals(0, on!!.distance)
        assertFalse(RerouteMonitor.isOffRoute(on))
        // 預設門檻 0：離開路線 1 格就重算
        assertEquals(1, off1!!.distance)
        assertTrue(RerouteMonitor.isOffRoute(off1))
        // 門檻仍可在 NavConfig 調整
        assertFalse(RerouteMonitor.isOffRoute(off1, map.config.copy(offRouteChebyshev = 1)))
        // 剩餘路線沒有同層的格子 → 視同偏離
        assertTrue(RerouteMonitor.isOffRoute(RerouteMonitor.progress(route, 0, GridPosition(2, 10, 0))))
    }

    @Test
    fun reroute_diagonalCornerCellsCountAsOnRoute() {
        val map = BuildingMap(listOf(grid(1, "....", "....", "....", "....")))
        // 斜線路線 (0,0) → (1,1) → (2,2)
        val path = listOf(GridPosition(1, 0, 0), GridPosition(1, 1, 1), GridPosition(1, 2, 2))
        val route = Route(path, 0.0, Router.cumulativeMeters(map, path))
        // 只能上下左右走時會經過的轉角格 (1,0)、(0,1)、(2,1)、(1,2) 都不算偏離
        for (p in listOf(GridPosition(1, 1, 0), GridPosition(1, 0, 1), GridPosition(1, 2, 1), GridPosition(1, 1, 2))) {
            val pr = RerouteMonitor.progress(route, 0, p)!!
            assertEquals("$p", 0, pr.distance)
            assertFalse(RerouteMonitor.isOffRoute(pr))
        }
        // 不是轉角格 → 偏離
        assertTrue(RerouteMonitor.isOffRoute(RerouteMonitor.progress(route, 0, GridPosition(1, 2, 0))))
    }

    // ---- 合成的兩層樓地圖：1F 起點 G、樓梯 S；2F 有出口 E 與房間 R9 ----

    private fun twoFloors(): BuildingMap = BuildingMap(
        listOf(
            grid(1,
                "#G#######",
                "#.......#",
                "#.....SS#",
                "#.....SS#",
                "#########",
                "#########",
            ),
            grid(2,
                "#########",
                "E.......#",
                "#.....SS#",
                "#.....SS#",
                "#DD######",
                "#..######",
            ),
        ),
        roomDoors = mapOf(2 to mapOf("R9" to listOf(GridPosition(2, 1, 4), GridPosition(2, 2, 4)))),
    )

    @Test
    fun doorOutside_isCorridorSideOnly() {
        val map = twoFloors()
        assertEquals(setOf(GridPosition(2, 1, 3), GridPosition(2, 2, 3)), map.doorOutsideCells(2, "R9").toSet())
    }

    @Test
    fun crossFloorRoute_crossesAtSameCellAndEmitsStairsUp() {
        val map = twoFloors()
        val start = map.startCell()!!
        val route = Router(map).route(start, map.doorOutsideCells(2, "R9"))!!
        assertEquals(listOf(1, 2), route.floors)
        assertLegalSteps(map, route)
        // 兩層 S 區相同 → 在同一個 (x, y) 換樓層，且只換一次
        val (a, b) = route.path.zipWithNext().single { (p, q) -> p.floor != q.floor }
        assertEquals(a.x to a.y, b.x to b.y)
        assertTrue(map.isStair(a) && map.isStair(b))
        val ins = InstructionGenerator.generate(route, isStair = map::isStair)
        val up = ins.single { it.maneuver == Maneuver.STAIRS_UP }
        assertEquals(2, up.toFloor)
        assertTrue(map.isStair(route.path[up.pathIndex]))
        assertEquals(Maneuver.ARRIVE, ins.last().maneuver)
        // 換樓層邊成本 = 預設水平長度 9 × 2 + 10（每次換樓層計一次）
        assertEquals(28.0, map.stairLinks.single().cost, 1e-9)
    }

    @Test
    fun simulatedMovement_enteringStairsDoesNotSwitchFloor() {
        val map = twoFloors()
        val sim = SimulatedPositionProvider(map, GridPosition(1, 5, 2))
        assertTrue(sim.move(Direction.E)) // (6,2) 是 S，但沒有氣壓變化 → 仍在 1F
        assertEquals(GridPosition(1, 6, 2), sim.position.value)
        assertTrue(sim.move(Direction.E)) // S 區內可自由走動
        assertEquals(GridPosition(1, 7, 2), sim.position.value)
        // 目標格不可走就不動
        val blocked = SimulatedPositionProvider(map, GridPosition(2, 1, 1))
        assertFalse(blocked.move(Direction.N))
        assertEquals(GridPosition(2, 1, 1), blocked.position.value)
    }

    @Test
    fun floorChange_requiresStairZoneAndPressureThreshold() {
        val map = twoFloors()
        val detector = FloorChangeDetector(map)
        val thr = map.config.floorChangePressureHpa
        val corridor = GridPosition(1, 3, 2)
        val stair = GridPosition(1, 6, 3)
        // S 區外：氣壓再怎麼變都不換樓層
        assertNull(detector.onSample(corridor, 1013.0f))
        assertNull(detector.onSample(corridor, 1013.0f - 2 * thr))
        // 走進 S 區（基準 = 進入前的氣壓），變化未達門檻 → 不換
        assertNull(detector.onSample(stair, 1013.0f - 2 * thr))
        assertNull(detector.onSample(stair, 1013.0f - 2 * thr - thr * 0.5f))
        // 下降超過門檻 → 上樓，落在 2F 同一格
        assertEquals(GridPosition(2, 6, 3), detector.onSample(stair, 1013.0f - 3.1f * thr))
        // 換樓層後以新氣壓為基準：上升超過門檻 → 下樓
        val up2 = GridPosition(2, 6, 3)
        assertNull(detector.onSample(up2, 1013.0f - 3.1f * thr))
        assertEquals(GridPosition(1, 6, 3), detector.onSample(up2, 1013.0f - 2.0f * thr))
        // 1F 再「下樓」：沒有更低的樓層 → 不換
        assertNull(detector.onSample(GridPosition(1, 6, 3), 1013.0f))
    }

    @Test
    fun session_waitsInStairZoneThenFollowsNewFloor() {
        val map = twoFloors()
        val session = NavigationSession(map, NavDestination(2, "R9", "R9"), map.startCell()!!)
        val route = session.state.value.route!!
        val cross = route.path.indices.first { route.path[it].floor != route.path[it + 1].floor }
        val stairCell = route.path[cross]
        // 走到 S 區：提示上樓、可按「上樓」，不重算
        val s1 = session.update(stairCell)
        assertTrue(s1.atStairs && s1.canGoUp && !s1.canGoDown)
        assertEquals(Maneuver.STAIRS_UP, s1.nextInstruction!!.maneuver)
        // 在 S 區內稍微走動（另一個 S 格）仍視為等待上樓
        val other = map.stairGroupAt(stairCell)!!.cells.first { it != stairCell }
        val s2 = session.update(other)
        assertEquals(0, s2.rerouteCount)
        assertTrue(s2.atStairs)
        // 換到 2F 同一格：繼續沿路線，不重算
        val s3 = session.update(GridPosition(2, other.x, other.y))
        assertEquals(0, s3.rerouteCount)
        assertFalse(s3.atStairs)
        assertTrue(s3.canGoDown)
        assertEquals(Maneuver.ARRIVE, s3.nextInstruction!!.maneuver)
    }

    @Test
    fun session_reroutesWhenOnUnexpectedFloor() {
        val map = twoFloors()
        val session = NavigationSession(map, NavDestination(2, "R9", "R9"), map.startCell()!!)
        val route = session.state.value.route!!
        val landing = route.path.first { it.floor == 2 }
        session.update(GridPosition(1, landing.x, landing.y))
        session.update(landing) // 照路線上樓
        assertEquals(0, session.state.value.rerouteCount)
        // 又下樓回到 1F：剩餘路線沒有 1F 的格子 → 重算
        val back = session.update(GridPosition(1, landing.x, landing.y))
        assertEquals(1, back.rerouteCount)
        assertEquals(1, back.route!!.start.floor)
    }

    @Test
    fun session_reroutesAsSoonAsUserLeavesRoute() {
        val map = BuildingMap(
            listOf(grid(1,
                "######G#######",
                "#............#",
                "#............#",
                "#............#",
                "#............#",
                "#............#",
                "#............#",
                "#####DD#######",
                "#............#",
                "##############",
            )),
            roomDoors = mapOf(1 to mapOf("R1" to listOf(GridPosition(1, 5, 7), GridPosition(1, 6, 7)))),
        )
        val session = NavigationSession(map, NavDestination(1, "R1", "R1"), map.startCell()!!)
        val route = session.state.value.route!!
        assertTrue(route.path.all { it.x in 5..6 })
        // 沿路線走 → 不重算
        val onRoute = route.path[2]
        assertEquals(0, session.update(onRoute).rerouteCount)
        // 往旁邊離開路線一格 → 立刻重算，新路線從目前位置出發
        val off = GridPosition(1, 8, onRoute.y)
        val s1 = session.update(off)
        assertEquals(1, s1.rerouteCount)
        assertEquals(off, s1.route!!.start)
        // 照新路線走一步 → 不再重算
        val s2 = session.update(s1.route!!.path[1])
        assertEquals(1, s2.rerouteCount)
        // 走到終點旁 1 格內 → 已抵達
        val done = session.update(GridPosition(1, 7, 5))
        assertTrue(done.arrived)
        assertEquals(0.0, done.remainingMeters, 1e-9)
    }

    // ---- 兩層樓的樓梯在不同位置：1F 的 S 在樓梯間右側、2F 的 S 在左側（同實際平面圖） ----

    private fun offsetStairs(): BuildingMap = BuildingMap(
        listOf(
            grid(1,
                "#G#######",
                "#.......#",
                "#.....SS#",
                "#.....SS#",
                "#########",
                "#########",
            ),
            grid(2,
                "#########",
                "E.......#",
                "#...SS..#",
                "#...SS..#",
                "#DD######",
                "#..######",
            ),
        ),
        roomDoors = mapOf(2 to mapOf("R9" to listOf(GridPosition(2, 1, 4), GridPosition(2, 2, 4)))),
    )

    @Test
    fun offsetStairs_otherFloorsStairCellsAreNotStairs() {
        val map = offsetStairs()
        // 1F 的 (4,2)、(5,2) 是 2F 的樓梯位置，在 1F 只是一般走道：不能從這裡換樓層
        assertFalse(map.isStair(GridPosition(1, 4, 2)))
        assertNull(map.stairTransfer(GridPosition(1, 4, 2), 2))
        // 2F 的 (6,2)、(7,2) 是 1F 的樓梯位置，在 2F 也不能換樓層
        assertNull(map.stairTransfer(GridPosition(2, 6, 2), 1))
        // 從 1F 的 S 上樓：落在 2F 樓梯同一列最近的 S 格
        assertEquals(GridPosition(2, 5, 2), map.stairTransfer(GridPosition(1, 6, 2), 2)!!.landing)
        assertEquals(GridPosition(2, 5, 3), map.stairTransfer(GridPosition(1, 7, 3), 2)!!.landing)
        // 從 2F 的 S 下樓：落在 1F 樓梯同一列最近的 S 格
        assertEquals(GridPosition(1, 6, 2), map.stairTransfer(GridPosition(2, 4, 2), 1)!!.landing)
    }

    @Test
    fun offsetStairs_routeCrossesFromStairToStairOnce() {
        val map = offsetStairs()
        val route = Router(map).route(map.startCell()!!, map.doorOutsideCells(2, "R9"))!!
        assertLegalSteps(map, route)
        val crossings = route.path.zipWithNext().filter { (p, q) -> p.floor != q.floor }
        assertEquals(1, crossings.size)
        val (a, b) = crossings.single()
        assertTrue(map.isStair(a) && map.isStair(b))
        assertEquals(map.stairTransfer(a, 2)!!.landing, b)
        // 換樓層邊成本只計一次
        assertEquals(28.0, map.stairLinks.single().cost, 1e-9)
    }

    @Test
    fun offsetStairs_sessionWithPressureLandsOnRouteWithoutReroute() {
        val map = offsetStairs()
        val session = NavigationSession(map, NavDestination(2, "R9", "R9"), map.startCell()!!)
        val route = session.state.value.route!!
        val cross = route.path.indices.first { route.path[it].floor != route.path[it + 1].floor }
        val detector = FloorChangeDetector(map)
        val thr = map.config.floorChangePressureHpa
        detector.onSample(GridPosition(1, 5, 2), 1013.0f) // S 區外的基準
        // 在 S 區另一格（不是路線上換樓層的那一格）上樓
        val stair = map.stairGroupAt(route.path[cross])!!.cells.first { it != route.path[cross] }
        assertEquals(0, session.update(stair).rerouteCount)
        val landing = detector.onSample(stair, 1013.0f - 1.5f * thr)!!
        assertEquals(2, landing.floor)
        // 落點在 2F 樓梯 S 區內（不一定是路線上的那一格）：不算偏離
        val s = session.update(landing)
        assertEquals(0, s.rerouteCount)
        assertTrue(s.canGoDown)
    }

    companion object {
        /** 路徑每一步都相鄰、可走，斜走時兩個正交鄰格也可走（不切牆角）。 */
        fun assertLegalSteps(map: BuildingMap, route: Route) {
            route.path.forEach { assertTrue("not walkable: $it", map.isWalkable(it)) }
            route.path.zipWithNext().forEach { (a, b) ->
                if (a.floor != b.floor) {
                    assertNotNull("floor change must be a stair link: $a -> $b", map.stairLinkBetween(a, b))
                    return@forEach
                }
                val dx = b.x - a.x; val dy = b.y - a.y
                assertTrue("not adjacent: $a -> $b", dx in -1..1 && dy in -1..1 && (dx != 0 || dy != 0))
                if (dx != 0 && dy != 0) {
                    assertTrue("corner cut: $a -> $b", map.isWalkable(GridPosition(a.floor, a.x + dx, a.y)))
                    assertTrue("corner cut: $a -> $b", map.isWalkable(GridPosition(a.floor, a.x, a.y + dy)))
                }
            }
        }
    }
}
