package icdf.sndc.ims.ui.navigation

import icdf.sndc.ims.ui.common.tr

// TODO: 確認科技部的正式英文名稱（使用者原文為 "Ministry of ..."）
private const val MINISTRY_EN = "Ministry of Information and Communications Technology"

/**
 * 智慧導航可選的地點。[id] 用於導航路由；[hasFloorPlan] 為 true 才有平面圖（目前只有資料中心的 1F／2F）。
 */
enum class NavLocation(val id: String, val zh: String, val en: String, val hasFloorPlan: Boolean) {
    TTM("ttm", "團部（TTM）", "Taiwan Technical Mission (TTM)", false),
    DATA_CENTER("data-center", "資料中心", "Data Center", true),
    ICT_CENTER("ict-center", "ICT中心", "ICT Center", false),
    MINISTRY("ministry", "科技部", MINISTRY_EN, false),
    PMO("pmo", "PMO辦公室", "PMO Office", false);

    /** 依目前介面語言顯示的名稱。 */
    val displayName: String get() = tr(zh, en)

    companion object {
        fun fromId(id: String?): NavLocation? = entries.firstOrNull { it.id == id }
    }
}

/** 存放辦公室的顯示文字，例如「資料中心｜1F｜辦公室 R03」；房間名稱空白時用房間代碼。 */
fun officeLabel(siteCode: String, floor: String, roomCode: String, name: String?): String =
    listOf(NavLocation.fromId(siteCode)?.displayName ?: siteCode, floor, name?.takeIf { it.isNotBlank() } ?: roomCode)
        .joinToString("｜")

fun icdf.sndc.ims.data.remote.OfficeRefDto.label(): String = officeLabel(siteCode, floor, roomCode, name)

fun icdf.sndc.ims.data.remote.OfficeDto.label(): String = officeLabel(siteCode, floor, roomCode, name)
