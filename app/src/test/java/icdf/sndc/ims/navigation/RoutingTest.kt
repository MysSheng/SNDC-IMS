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
    fun reroute_boundaryIsThreeCells() {
        val map = BuildingMap(listOf(grid(1, *Array(8) { "...................." })))
        // 固定一條沿 y = 0 的路線（避免貼牆懲罰影響路線位置）
        val path = (0..19).map { GridPosition(1, it, 0) }
        val route = Route(path, 0.0, Router.cumulativeMeters(map, path))
        val at3 = RerouteMonitor.progress(route, 0, GridPosition(1, 10, 3))
        val at4 = RerouteMonitor.progress(route, 0, GridPosition(1, 10, 4))
        assertEquals(3, at3!!.distance)
        assertFalse(RerouteMonitor.isOffRoute(at3))
        assertEquals(4, at4!!.distance)
        assertTrue(RerouteMonitor.isOffRoute(at4))
        // 剩餘路線沒有同層的格子 → 視同偏離
        assertTrue(RerouteMonitor.isOffRoute(RerouteMonitor.progress(route, 0, GridPosition(2, 10, 0))))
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
    fun crossFloorRoute_usesStairsAndEmitsStairsUp() {
        val map = twoFloors()
        val start = map.startCell()!!
        val route = Router(map).route(start, map.doorOutsideCells(2, "R9"))!!
        assertEquals(listOf(1, 2), route.floors)
        assertLegalSteps(map, route)
        val ins = InstructionGenerator.generate(route)
        val up = ins.single { it.maneuver == Maneuver.STAIRS_UP }
        assertEquals(2, up.toFloor)
        assertEquals(Maneuver.ARRIVE, ins.last().maneuver)
        // 換樓層邊成本 = 預設水平長度 9 × 2 + 10
        assertEquals(28.0, map.stairLinks.single().cost, 1e-9)
    }

    @Test
    fun simulatedMovement_entersStairsSwitchesFloorOnce() {
        val map = twoFloors()
        val sim = SimulatedPositionProvider(map, GridPosition(1, 5, 2))
        assertTrue(sim.move(Direction.E)) // (6,2) 是 S → 換到 2F
        assertEquals(2, sim.position.value.floor)
        val landing = sim.position.value
        assertTrue(map.isStair(landing))
        // 在落點的 S 群內移動不會再換樓層
        sim.move(if (map.isStair(GridPosition(2, landing.x + 1, landing.y))) Direction.E else Direction.S)
        assertEquals(2, sim.position.value.floor)
        // 目標格不可走就不動
        val blocked = SimulatedPositionProvider(map, GridPosition(2, 1, 1))
        assertFalse(blocked.move(Direction.N))
        assertEquals(GridPosition(2, 1, 1), blocked.position.value)
    }

    @Test
    fun session_reroutesOnlyBeyondThreeCells() {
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
        // 與路線距離 3 → 不重算
        val s3 = session.update(GridPosition(1, 9, 3))
        assertEquals(0, s3.rerouteCount)
        // 距離 4 → 重算，新路線從目前位置出發
        val s4 = session.update(GridPosition(1, 10, 3))
        assertEquals(1, s4.rerouteCount)
        assertEquals(GridPosition(1, 10, 3), s4.route!!.start)
        // 走到終點旁 1 格內 → 已抵達
        val done = session.update(GridPosition(1, 7, 5))
        assertTrue(done.arrived)
        assertEquals(0.0, done.remainingMeters, 1e-9)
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
