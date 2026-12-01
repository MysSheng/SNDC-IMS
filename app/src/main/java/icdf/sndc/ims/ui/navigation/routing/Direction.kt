package icdf.sndc.ims.ui.navigation.routing

/** 8 個方向，依順時針排列（北朝上、y 往下）。[ordinal] × 45° = 與正北的夾角。 */
enum class Direction(val dx: Int, val dy: Int) {
    N(0, -1), NE(1, -1), E(1, 0), SE(1, 1), S(0, 1), SW(-1, 1), W(-1, 0), NW(-1, -1);

    val isDiagonal: Boolean get() = dx != 0 && dy != 0
    val degrees: Float get() = ordinal * 45f

    /** 兩方向的夾角，以 45° 為單位（0..4）。 */
    fun turnSteps(other: Direction): Int {
        val d = Math.floorMod(other.ordinal - ordinal, 8)
        return minOf(d, 8 - d)
    }

    companion object {
        /** 由位移的正負號取方向；(0,0) 為 null。 */
        fun of(dx: Int, dy: Int): Direction? {
            val sx = Integer.signum(dx); val sy = Integer.signum(dy)
            return entries.firstOrNull { it.dx == sx && it.dy == sy }
        }
    }
}
