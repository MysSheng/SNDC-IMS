package icdf.sndc.ims.navigation

import icdf.sndc.ims.navigation.RoutingTest.Companion.assertLegalSteps
import icdf.sndc.ims.ui.navigation.ar.ArMarkers
import icdf.sndc.ims.ui.navigation.routing.BuildingMap
import icdf.sndc.ims.ui.navigation.routing.FloorGrid
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.InstructionGenerator
import icdf.sndc.ims.ui.navigation.routing.Maneuver
import icdf.sndc.ims.ui.navigation.routing.Router
import icdf.sndc.ims.ui.navigation.session.FloorChangeDetector
import icdf.sndc.ims.ui.navigation.session.NavDestination
import icdf.sndc.ims.ui.navigation.session.NavigationSession
import icdf.sndc.ims.ui.navigation.session.SimulatedPositionProvider
import icdf.sndc.ims.ui.navigation.routing.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * 用實際的資料中心格子地圖（app/src/main/assets/maps/）測試。
 * 平面圖屬內部資料、不進 Git：檔案不存在時（例如新 clone 的專案）這些測試會被略過。
 */
class RealMapRoutingTest {
    private lateinit var map: BuildingMap

    private fun mapsDir(): File? = listOf(File("src/main/assets/maps"), File("app/src/main/assets/maps"))
        .firstOrNull { File(it, "floor_1F_grid.txt").exists() && File(it, "floor_2F_grid.txt").exists() && File(it, "rooms_nav.json").exists() }

    @Before
    fun load() {
        val dir = mapsDir()
        assumeTrue("indoor map files not present; skipping", dir != null)
        map = BuildingMap(
            listOf(
                FloorGrid.parse(1, File(dir, "floor_1F_grid.txt").readText()),
                FloorGrid.parse(2, File(dir, "floor_2F_grid.txt").readText()),
            ),
            BuildingMap.parseRoomDoors(File(dir, "rooms_nav.json").readText()),
        )
    }

    private fun offices(floor: Int) = map.roomIds(floor).filterNot { it.startsWith("STAIR") }

    @Test
    fun startIsMainGateOn1F() {
        assertEquals(GridPosition(1, 34, 0), map.startCell())
    }

    @Test
    fun roomDoorTable_matchesGrid() {
        for (floor in map.floorNumbers) {
            val table = map.roomIds(floor).flatMap { map.doorCells(floor, it) }
            val gridDoors = map.grid(floor)!!.cellsOf(FloorGrid.DOOR)
            assertEquals("${floor}F: every D cell belongs to exactly one room", gridDoors.toSet(), table.toSet())
            assertEquals("${floor}F: no D cell shared by two rooms", table.size, table.toSet().size)
            for (room in map.roomIds(floor)) {
                assertTrue("${floor}F $room has no corridor-side cell", map.doorOutsideCells(floor, room).isNotEmpty())
            }
        }
    }

    @Test
    fun gateToEvery1FOffice_hasRoute() = assertAllReachable(1, expectedOffices = 9)

    @Test
    fun gateToEvery2FOffice_hasRoute() = assertAllReachable(2, expectedOffices = 8)

    private fun assertAllReachable(floor: Int, expectedOffices: Int) {
        val router = Router(map)
        val start = map.startCell()!!
        val rooms = offices(floor)
        assertEquals(expectedOffices, rooms.size)
        for (room in rooms) {
            val targets = map.doorOutsideCells(floor, room)
            val route = router.route(start, targets)
            assertNotNull("${floor}F $room unreachable", route)
            route!!
            assertTrue("${floor}F $room ends at its door", route.end in targets)
            assertLegalSteps(map, route)
            val ins = InstructionGenerator.generate(route, isStair = map::isStair)
            assertEquals(Maneuver.ARRIVE, ins.last().maneuver)
            if (floor == 2) assertTrue("${floor}F $room needs a stairs instruction", ins.any { it.maneuver == Maneuver.STAIRS_UP && it.toFloor == 2 })
            assertStairCrossingsLegal(route.path)
        }
    }

    @Test
    fun gateTo1FR03_isOneRightTurnThenArrive() {
        // 從大門往南走進大廳，再往西進走廊：兩個 45° 斜轉合併成一個「右轉」，門口前的小轉折不提示
        val route = Router(map).route(map.startCell()!!, map.doorOutsideCells(1, "R03"))!!
        assertEquals(listOf(Maneuver.RIGHT, Maneuver.ARRIVE), InstructionGenerator.generate(route).map { it.maneuver })
    }

    @Test
    fun stairs_pairedAsSpecified() {
        assertEquals(2, map.stairLinks.size)
        val indoor = map.stairLinks.single { it.name == "indoor" }
        val outdoor = map.stairLinks.single { it.name == "outdoor-exit" }
        // 室內樓梯：1F 的 S 在樓梯間右側（x 較大）、2F 在左側，兩層不重疊
        assertEquals(setOf(34, 35), indoor.lower.cells.map { it.x }.toSet())
        assertEquals(setOf(32, 33), indoor.upper.cells.map { it.x }.toSet())
        assertEquals((19..23).toSet(), indoor.lower.cells.map { it.y }.toSet())
        assertEquals((19..23).toSet(), indoor.upper.cells.map { it.y }.toSet())
        // 室外逃生梯：同樣 1F 在右側、2F 在左側
        assertEquals(setOf(3, 4), outdoor.lower.cells.map { it.x }.toSet())
        assertEquals(setOf(1, 2), outdoor.upper.cells.map { it.x }.toSet())
        assertEquals((16..20).toSet(), outdoor.lower.cells.map { it.y }.toSet())
        assertEquals((16..20).toSet(), outdoor.upper.cells.map { it.y }.toSet())
        assertEquals(9 * 2 + 10.0, indoor.cost, 1e-9)
        assertEquals(10 * 2 + 10.0, outdoor.cost, 1e-9)
    }

    @Test
    fun bothStairs_usableInBothDirections() {
        val router = Router(map)
        // 從室內樓梯間（1F）上 2F R06；從室外逃生梯區（1F）上 2F R05
        val viaIndoor = router.route(GridPosition(1, 33, 18), map.doorOutsideCells(2, "R06"))!!
        val viaOutdoor = router.route(GridPosition(1, 3, 16), map.doorOutsideCells(2, "R05"))!!
        assertEquals("indoor", stairUsed(viaIndoor.path))
        assertEquals("outdoor-exit", stairUsed(viaOutdoor.path))
        // 反方向：2F → 1F
        val downIndoor = router.route(GridPosition(2, 34, 18), map.doorOutsideCells(1, "R07"))!!
        val downOutdoor = router.route(GridPosition(2, 2, 15), map.doorOutsideCells(1, "R04"))!!
        assertEquals("indoor", stairUsed(downIndoor.path))
        assertEquals("outdoor-exit", stairUsed(downOutdoor.path))
        assertTrue(InstructionGenerator.generate(downIndoor, isStair = map::isStair).any { it.maneuver == Maneuver.STAIRS_DOWN && it.toFloor == 1 })
    }

    @Test
    fun simulatedWalk_alongRoute_reachesDestinationWithoutReroute() {
        val start = map.startCell()!!
        val session = NavigationSession(map, NavDestination(2, "R03", "R03"), start)
        val sim = SimulatedPositionProvider(map, start)
        val detector = FloorChangeDetector(map)
        val thr = map.config.floorChangePressureHpa
        var pressure = 1013.25f
        var guard = 0
        while (!session.state.value.arrived && guard++ < 500) {
            val s = session.state.value
            val route = s.route!!
            val pos = sim.position.value
            // 朝剩餘路線的下一格走一步（斜走拆成兩步正交移動）
            val target = route.path.getOrNull(s.progressIndex + 1) ?: break
            if (target.floor != pos.floor) {
                // 在 S 區爬樓梯：模擬氣壓變化，由偵測器換樓層
                pressure += if (target.floor > pos.floor) -1.5f * thr else 1.5f * thr
                val landing = detector.onSample(pos, pressure)
                assertNotNull("no floor change at $pos", landing)
                sim.relocate(landing!!)
                session.update(sim.position.value)
                continue
            }
            val dir = if (target.floor != pos.floor) null
            else if (target.x != pos.x && map.isWalkable(GridPosition(pos.floor, target.x, pos.y))) Direction.of(target.x - pos.x, 0)
            else if (target.y != pos.y) Direction.of(0, target.y - pos.y)
            else Direction.of(target.x - pos.x, 0)
            assertNotNull("stuck at $pos -> $target", dir)
            sim.move(dir!!)
            detector.onSample(sim.position.value, pressure)
            session.update(sim.position.value)
        }
        val end = session.state.value
        assertTrue("did not arrive, at ${end.position}", end.arrived)
        assertEquals(2, end.position.floor)
        assertEquals(0, end.rerouteCount)
    }

    /** 每次換樓層都是「本層 S 格 → 配對樓梯在另一層的落點 S 格」，不會把另一層的樓梯位置當成本層的樓梯。 */
    private fun assertStairCrossingsLegal(path: List<GridPosition>) {
        for ((a, b) in path.zipWithNext().filter { (p, q) -> p.floor != q.floor }) {
            assertTrue("$a is not a stair cell on ${a.floor}F", map.isStair(a))
            assertTrue("$b is not a stair cell on ${b.floor}F", map.isStair(b))
            assertEquals(map.stairTransfer(a, b.floor)!!.landing, b)
        }
    }

    @Test
    fun otherFloorsStairCells_cannotChangeFloor() {
        // 1F 樓梯間左半（2F 的樓梯位置）在 1F 是一般走道，不能上樓；2F 樓梯間右半同理不能下樓
        for (y in 19..23) for (x in 32..33) {
            val p = GridPosition(1, x, y)
            assertTrue(map.isWalkable(p))
            assertNull(map.stairTransfer(p, 2))
        }
        for (y in 19..23) for (x in 34..35) {
            val p = GridPosition(2, x, y)
            assertTrue(map.isWalkable(p))
            assertNull(map.stairTransfer(p, 1))
        }
        // 室外逃生梯同理：1F 的 x 1–2、2F 的 x 3–4 不能換樓層
        for (y in 16..20) {
            for (x in 1..2) assertNull(map.stairTransfer(GridPosition(1, x, y), 2))
            for (x in 3..4) assertNull(map.stairTransfer(GridPosition(2, x, y), 1))
        }
        assertEquals(GridPosition(2, 2, 18), map.stairTransfer(GridPosition(1, 3, 18), 2)!!.landing)
        assertEquals(GridPosition(1, 3, 17), map.stairTransfer(GridPosition(2, 1, 17), 1)!!.landing)
        // 1F 樓梯 S 上樓：落在 2F 樓梯同一列最近的 S 格
        assertEquals(GridPosition(2, 33, 20), map.stairTransfer(GridPosition(1, 34, 20), 2)!!.landing)
        assertEquals(GridPosition(1, 34, 21), map.stairTransfer(GridPosition(2, 32, 21), 1)!!.landing)
    }

    @Test
    fun arMarkers_resolveAndStandNextToTheirOfficeDoor() {
        val file = listOf(File("src/main/assets/maps/ar/ar_markers.json"), File("app/src/main/assets/maps/ar/ar_markers.json")).firstOrNull { it.exists() }
        assumeTrue("ar_markers.json not present; skipping", file != null)
        val specs = ArMarkers.parse(file!!.readText())
        assertTrue(specs.isNotEmpty())
        val router = Router(map)
        for (spec in specs) {
            val m = ArMarkers.resolve(spec, map).getOrThrow()
            assertTrue("${spec.id}: image ${spec.image} missing", File(file.parentFile, spec.image).exists())
            // 圖卡貼在辦公室門上或門旁一格的外牆、朝走廊：掃到後所在的格子就是該辦公室的門外格，或緊鄰門外格。
            // 沒有門的位置（例如大廳）不檢查。
            val outside = spec.room?.let { map.doorOutsideCells(spec.floor, it) }.orEmpty()
            if (outside.isNotEmpty()) {
                assertTrue("${spec.id} not next to the door of ${spec.room}", outside.any { abs(it.x - m.standCell.x) + abs(it.y - m.standCell.y) <= 1 })
            }
            // 從圖卡處可以導航到每一間辦公室
            for (f in map.floorNumbers) for (room in offices(f)) {
                assertNotNull("${spec.id} -> ${f}F $room", router.route(m.standCell, map.doorOutsideCells(f, room)))
            }
        }
    }

    private fun stairUsed(path: List<GridPosition>): String? =
        path.zipWithNext().firstNotNullOfOrNull { (a, b) -> map.stairLinkBetween(a, b)?.name }
}
