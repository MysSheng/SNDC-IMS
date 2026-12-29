package icdf.sndc.ims.ui.navigation.ar

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 導航畫面模式：平面圖或 AR（相機畫面＋疊加指示）。 */
enum class NavMode { FLAT, AR }

/**
 * 自動選擇模式的來源（預留）：之後可依手機俯仰角實作，例如相機朝地 → [NavMode.FLAT]、朝前 → [NavMode.AR]。
 * [suggested] 為 null 表示沒有建議，照使用者手動選擇。目前沒有實作，切換一律手動。
 */
interface NavModeSuggestion {
    val suggested: StateFlow<NavMode?>
}

/** 決定實際使用的模式（純函式）。 */
object NavModeResolver {
    /**
     * @param preferred 使用者選擇（或記住的上次選擇）
     * @param suggestion 自動來源的建議；有值時優先於 [preferred]
     * @param arSupported 裝置是否支援 AR；null = 還在檢查
     * @param cameraGranted 相機權限；null = 還沒問
     * @return 不支援 AR 或拒絕相機權限時一律平面
     */
    fun resolve(preferred: NavMode, suggestion: NavMode?, arSupported: Boolean?, cameraGranted: Boolean?): NavMode {
        val wanted = suggestion ?: preferred
        if (wanted == NavMode.AR && (arSupported == false || cameraGranted == false)) return NavMode.FLAT
        return wanted
    }
}

/** 記住使用者上次選擇的模式（預設 AR）。 */
class NavModeController(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _preferred = MutableStateFlow(
        prefs.getString(KEY_MODE, null)?.let { runCatching { NavMode.valueOf(it) }.getOrNull() } ?: NavMode.AR,
    )
    val preferred: StateFlow<NavMode> = _preferred.asStateFlow()

    fun setPreferred(mode: NavMode) {
        _preferred.value = mode
        prefs.edit().putString(KEY_MODE, mode.name).apply()
    }

    private companion object {
        const val PREFS = "indoor_nav"
        const val KEY_MODE = "nav_mode"
    }
}
