package icdf.sndc.ims.ui.navigation

import android.content.Context
import android.graphics.Picture
import android.graphics.RectF
import android.util.Xml
import com.caverock.androidsvg.SVG
import org.xmlpull.v1.XmlPullParser

/** 可切換的樓層；SVG 平面圖放在 app/src/main/assets/maps/。 */
enum class Floor(val label: String, val assetPath: String) {
    F1("1F", "maps/floor_1F.svg"),
    F2("2F", "maps/floor_2F.svg"),
}

/**
 * 平面圖上的一個區域（SVG 中帶 data-room 的 rect）。
 * [bounds] 為 SVG 座標（viewBox 0 0 850 500）；[name] 取自 labels 中對應 text 的各行 tspan，空白時用 [id]。
 */
data class FloorRoom(val id: String, val type: String, val bounds: RectF, val name: String)

/** 一層樓載入後的結果：向量 Picture（縮放後仍清晰）＋ 房間清單。 */
class FloorPlanData(
    val floor: Floor,
    val picture: Picture,
    val width: Float,
    val height: Float,
    val rooms: List<FloorRoom>,
) {
    /** 以 SVG 座標做點擊判定（只考慮 [selectable] 的區域）；多個區域重疊時取面積最小者（較精確的那一間）。 */
    fun roomAt(x: Float, y: Float, selectable: (FloorRoom) -> Boolean = { true }): FloorRoom? =
        rooms.filter { it.bounds.contains(x, y) && selectable(it) }.minByOrNull { it.bounds.width() * it.bounds.height() }
}

object FloorPlanLoader {
    /** 讀取 assets 中的 SVG；需在背景執行緒呼叫。 */
    fun load(context: Context, floor: Floor): FloorPlanData {
        val svg = context.assets.open(floor.assetPath).use { SVG.getFromInputStream(it) }
        val viewBox = svg.documentViewBox ?: RectF(0f, 0f, svg.documentWidth, svg.documentHeight)
        // 以 viewBox 尺寸錄製 Picture，讓 1 單位 = 1 SVG 座標，方便與房間座標對齊
        val picture = svg.renderToPicture(viewBox.width().toInt(), viewBox.height().toInt())
        val rooms = context.assets.open(floor.assetPath).use { parseRooms(it) }
        return FloorPlanData(floor, picture, viewBox.width(), viewBox.height(), rooms)
    }

    /** 用 XmlPullParser 取出 <rect data-room> 的位置與 <text data-room> 的顯示名稱。 */
    private fun parseRooms(input: java.io.InputStream): List<FloorRoom> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(input, null)
        }
        val rects = linkedMapOf<String, Pair<String, RectF>>()
        val names = mutableMapOf<String, String>()

        var labelRoom: String? = null          // 目前所在的 <text data-room>
        val labelLines = mutableListOf<String>()
        val line = StringBuilder()

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "rect" -> {
                        val room = parser.getAttributeValue(null, "data-room")
                        if (!room.isNullOrBlank()) {
                            val x = parser.floatAttr("x"); val y = parser.floatAttr("y")
                            val w = parser.floatAttr("width"); val h = parser.floatAttr("height")
                            rects[room] = (parser.getAttributeValue(null, "data-type").orEmpty()) to RectF(x, y, x + w, y + h)
                        }
                    }
                    "text" -> {
                        labelRoom = parser.getAttributeValue(null, "data-room")?.takeIf { it.isNotBlank() }
                        labelLines.clear(); line.clear()
                    }
                    "tspan" -> if (labelRoom != null) {
                        line.toString().trim().takeIf { it.isNotEmpty() }?.let(labelLines::add)
                        line.clear()
                    }
                }
                XmlPullParser.TEXT -> if (labelRoom != null) line.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name) {
                    "tspan" -> if (labelRoom != null) {
                        line.toString().trim().takeIf { it.isNotEmpty() }?.let(labelLines::add)
                        line.clear()
                    }
                    "text" -> {
                        val room = labelRoom
                        if (room != null) {
                            line.toString().trim().takeIf { it.isNotEmpty() }?.let(labelLines::add)
                            if (labelLines.isNotEmpty()) names[room] = labelLines.joinToString(" ")
                        }
                        labelRoom = null; labelLines.clear(); line.clear()
                    }
                }
            }
        }
        return rects.map { (id, v) -> FloorRoom(id = id, type = v.first, bounds = v.second, name = names[id] ?: id) }
    }

    private fun XmlPullParser.floatAttr(name: String): Float = getAttributeValue(null, name)?.toFloatOrNull() ?: 0f
}
