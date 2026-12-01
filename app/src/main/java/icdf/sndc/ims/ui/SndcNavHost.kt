package icdf.sndc.ims.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import icdf.sndc.ims.data.AppContainer
import icdf.sndc.ims.ui.agent.AgentChatViewModel
import icdf.sndc.ims.ui.assets.AssetDetailScreen
import icdf.sndc.ims.ui.assets.AssetDetailViewModel
import icdf.sndc.ims.ui.assets.AssetFormScreen
import icdf.sndc.ims.ui.assets.AssetFormViewModel
import icdf.sndc.ims.ui.assets.AssetImportViewModel
import icdf.sndc.ims.ui.assets.AssetListViewModel
import icdf.sndc.ims.ui.assets.OfficeAssetsScreen
import icdf.sndc.ims.ui.assets.OfficeAssetsViewModel
import icdf.sndc.ims.ui.assets.OfficePick
import icdf.sndc.ims.ui.assets.SmartOfficeScreen
import icdf.sndc.ims.ui.auth.LoginScreen
import icdf.sndc.ims.ui.auth.LoginViewModel
import icdf.sndc.ims.ui.auth.RegisterScreen
import icdf.sndc.ims.ui.auth.RegisterViewModel
import icdf.sndc.ims.ui.home.HomeScreen
import icdf.sndc.ims.ui.navigation.FloorPlanScreen
import icdf.sndc.ims.ui.navigation.LocationSelectScreen
import icdf.sndc.ims.ui.navigation.NavLocation
import icdf.sndc.ims.ui.navigation.OfficePickerScreen
import icdf.sndc.ims.ui.navigation.session.IndoorNavViewModel
import icdf.sndc.ims.ui.navigation.ui.NavigationScreen

private object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val HOME = "home"
    const val SMART_OFFICE = "smart-office"
    const val NAVIGATION = "navigation"
    const val FLOOR_PLAN = "navigation/floor-plan/{locationId}"
    const val ASSET_DETAIL = "asset/{id}"
    const val ASSET_FORM = "asset-form?id={id}&year={year}&quarter={quarter}"
    const val INDOOR_NAV = "indoor-nav/{siteId}/{floor}/{roomCode}?name={name}"
    const val OFFICE_PICKER = "office-picker/{siteId}?count={count}"
    const val OFFICE_ASSETS = "office-assets/{siteId}/{floor}/{roomCode}?name={name}"

    fun officePicker(siteId: String, count: Int) = "office-picker/$siteId?count=$count"
    fun officeAssets(siteId: String, floor: String, roomCode: String, name: String) =
        "office-assets/$siteId/$floor/$roomCode?name=${android.net.Uri.encode(name)}"

    fun indoorNav(siteId: String, floor: String, roomCode: String, name: String) =
        "indoor-nav/$siteId/$floor/$roomCode?name=${android.net.Uri.encode(name)}"

    fun floorPlan(locationId: String) = "navigation/floor-plan/$locationId"
    fun assetDetail(id: String) = "asset/$id"
    fun assetForm(id: String? = null, year: Int? = null, quarter: Int? = null): String {
        val params = buildList {
            id?.let { add("id=$it") }
            if (year != null && quarter != null) { add("year=$year"); add("quarter=$quarter") }
        }
        return if (params.isEmpty()) "asset-form" else "asset-form?" + params.joinToString("&")
    }
}

@Composable
fun SndcNavHost(container: AppContainer) {
    val nav = rememberNavController()
    val session by container.session.session.collectAsStateWithLifecycle()
    val loggedIn = session != null

    // 依登入狀態切換：登入／註冊成功 → 首頁；登出或 Token 失效 → 登入頁
    LaunchedEffect(loggedIn) {
        val target = if (loggedIn) Routes.HOME else Routes.LOGIN
        val current = nav.currentDestination?.route
        val onAuthPage = current == Routes.LOGIN || current == Routes.REGISTER
        if ((loggedIn && (current == null || onAuthPage)) || (!loggedIn && current != null && !onAuthPage)) {
            nav.navigate(target) {
                popUpTo(nav.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(navController = nav, startDestination = Routes.LOGIN) {
        composable(Routes.LOGIN) {
            val vm = viewModel { LoginViewModel(container.authRepository) }
            LoginScreen(vm, onGoRegister = { nav.navigate(Routes.REGISTER) })
        }
        composable(Routes.REGISTER) {
            val vm = viewModel { RegisterViewModel(container.authRepository) }
            RegisterScreen(vm, onBack = { nav.popBackStack() })
        }
        composable(Routes.HOME) {
            HomeScreen(
                username = session?.user?.username.orEmpty(),
                onOpenSmartOffice = { nav.navigate(Routes.SMART_OFFICE) },
                onOpenNavigation = { nav.navigate(Routes.NAVIGATION) },
                onLogout = { container.authRepository.logout() },
            )
        }
        composable(Routes.SMART_OFFICE) { entry ->
            val vm = viewModel { AssetListViewModel(container.assetRepository) }
            // 從平面圖選好辦公室後回到這裡：把結果交給 ViewModel（存放辦公室對話框仍開著）
            val picked by entry.savedStateHandle.getStateFlow<ArrayList<String>?>(OfficePick.RESULT_KEY, null)
                .collectAsStateWithLifecycle()
            LaunchedEffect(picked) {
                OfficePick.fromList(picked)?.let {
                    vm.setStoreOfficePick(it)
                    entry.savedStateHandle.remove<ArrayList<String>>(OfficePick.RESULT_KEY)
                }
            }
            val agentVm = viewModel { AgentChatViewModel(container.agentRepository) }
            val importVm = viewModel { AssetImportViewModel(container.assetRepository) }
            SmartOfficeScreen(
                viewModel = vm,
                agentViewModel = agentVm,
                importViewModel = importVm,
                onBack = { nav.popBackStack() },
                onOpen = { id -> nav.navigate(Routes.assetDetail(id)) },
                // 新增時帶入清單目前選的盤點期別（若已選到季度）
                onCreate = { nav.navigate(Routes.assetForm(year = vm.state.value.year, quarter = vm.state.value.quarter)) },
                onEdit = { id -> nav.navigate(Routes.assetForm(id)) },
                onPickOffice = { siteId, count -> nav.navigate(Routes.officePicker(siteId, count)) },
            )
        }
        // 批次存放辦公室：在平面圖上選房間，結果經由上一頁的 SavedStateHandle 傳回
        composable(
            Routes.OFFICE_PICKER,
            arguments = listOf(
                navArgument("siteId") { type = NavType.StringType },
                navArgument("count") { type = NavType.IntType; defaultValue = 0 },
            ),
        ) { entry ->
            val location = NavLocation.fromId(entry.arguments?.getString("siteId")) ?: NavLocation.DATA_CENTER
            OfficePickerScreen(
                location = location,
                count = entry.arguments?.getInt("count") ?: 0,
                onBack = { nav.popBackStack() },
                onPicked = { floor, room ->
                    val pick = OfficePick(location.id, floor.label, room.id, room.name.take(100))
                    nav.previousBackStackEntry?.savedStateHandle?.set(OfficePick.RESULT_KEY, pick.toList())
                    nav.popBackStack()
                },
            )
        }
        composable(
            Routes.OFFICE_ASSETS,
            arguments = listOf(
                navArgument("siteId") { type = NavType.StringType },
                navArgument("floor") { type = NavType.StringType },
                navArgument("roomCode") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val siteId = entry.arguments?.getString("siteId").orEmpty()
            val floor = entry.arguments?.getString("floor").orEmpty()
            val roomCode = entry.arguments?.getString("roomCode").orEmpty()
            val name = entry.arguments?.getString("name")?.takeIf { it.isNotBlank() } ?: roomCode
            val vm = viewModel { OfficeAssetsViewModel(container.assetRepository, siteId, floor, roomCode) }
            OfficeAssetsScreen(
                viewModel = vm,
                floor = floor,
                roomName = name,
                onBack = { nav.popBackStack() },
                onOpen = { id -> nav.navigate(Routes.assetDetail(id)) },
            )
        }
        composable(
            Routes.ASSET_DETAIL,
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            val vm = viewModel { AssetDetailViewModel(container.assetRepository, id) }
            AssetDetailScreen(
                viewModel = vm,
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate(Routes.assetForm(id)) },
                onDeleted = { nav.popBackStack() },
                onGuide = { siteId, floor, roomCode, name -> nav.navigate(Routes.indoorNav(siteId, floor, roomCode, name)) },
            )
        }
        // 室內導航：一律從 1F 大門出發，導引到 site|floor|room 指定的辦公室門口
        composable(
            Routes.INDOOR_NAV,
            arguments = listOf(
                navArgument("siteId") { type = NavType.StringType },
                navArgument("floor") { type = NavType.StringType },
                navArgument("roomCode") { type = NavType.StringType },
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val context = LocalContext.current
            val floor = entry.arguments?.getString("floor").orEmpty()
            val roomCode = entry.arguments?.getString("roomCode").orEmpty()
            val name = entry.arguments?.getString("name").orEmpty()
            val vm = viewModel { IndoorNavViewModel(context, floor, roomCode, name) }
            NavigationScreen(viewModel = vm, onExit = { nav.popBackStack() })
        }
        composable(
            Routes.ASSET_FORM,
            arguments = listOf(
                navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("year") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("quarter") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            val id = entry.arguments?.getString("id")
            val year = entry.arguments?.getString("year")?.toIntOrNull()
            val quarter = entry.arguments?.getString("quarter")?.toIntOrNull()
            val vm = viewModel { AssetFormViewModel(container.assetRepository, id, year, quarter) }
            AssetFormScreen(
                viewModel = vm,
                onBack = { nav.popBackStack() },
                onSaved = { nav.popBackStack() },
            )
        }
        // 智慧導航：先選地點，有平面圖的地點（目前只有資料中心）再進入平面圖
        composable(Routes.NAVIGATION) {
            LocationSelectScreen(
                onBack = { nav.popBackStack() },
                onOpenFloorPlan = { location -> nav.navigate(Routes.floorPlan(location.id)) },
            )
        }
        composable(
            Routes.FLOOR_PLAN,
            arguments = listOf(navArgument("locationId") { type = NavType.StringType }),
        ) { entry ->
            val location = NavLocation.fromId(entry.arguments?.getString("locationId")) ?: NavLocation.DATA_CENTER
            FloorPlanScreen(
                location = location,
                onBack = { nav.popBackStack() },
                onViewAssets = { floor, room ->
                    nav.navigate(Routes.officeAssets(location.id, floor.label, room.id, room.name))
                },
                onNavigate = { floor, room ->
                    nav.navigate(Routes.indoorNav(location.id, floor.label, room.id, room.name))
                },
            )
        }
    }
}
