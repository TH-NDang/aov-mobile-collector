package vn.ndang.aovcollector

internal object PanelOverlayGeometry {
    /** The expanded panel: narrow, so the game stays in sight; the box beside it takes the forms. */
    const val PANEL_WIDTH_DP = 244
    const val COMPACT_SIZE_DP = 56
    const val COMPACT_PADDING_DP = 4
    const val HANDLE_SIZE_DP = 48
    const val TRASH_SIZE_DP = 64
    const val TRASH_BOTTOM_GAP_DP = 80

    // Compose converted pixels: converting 56 dp separately can round differently from its children.
    fun compactSize(handlePixels: Int, paddingPixels: Int) = handlePixels + 2 * paddingPixels

    data class Target(val x: Int, val y: Int, val width: Int, val height: Int)

    fun trash(width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int, size: Int, gap: Int): Target {
        val safeWidth = (width - left - right).coerceAtLeast(1)
        val safeHeight = (height - top - bottom).coerceAtLeast(1)
        val edge = size.coerceAtLeast(1).coerceAtMost(minOf(safeWidth, safeHeight))
        return Target(
            left + (safeWidth - edge) / 2,
            (height - bottom - edge - gap.coerceAtLeast(0)).coerceIn(top, top + safeHeight - edge),
            edge,
            edge
        )
    }

    /**
     * Where the box beside the panel goes ([SideSheet]), in the same space as the panel's window: the safe area of
     * [width] x [height], origin at its top left. The box takes the full height less [margin] above and below, and
     * [preferred] width, on the side of the panel with room for it (the right first). When neither side has room
     * for [least], it lies over the panel instead, as wide as the screen lets it.
     */
    fun sheet(
        width: Int,
        height: Int,
        panelX: Int,
        panelWidth: Int,
        preferred: Int,
        least: Int,
        gap: Int,
        margin: Int
    ): Target {
        val boxWidth = preferred.coerceAtMost(width - 2 * margin).coerceAtLeast(1)
        val boxHeight = (height - 2 * margin).coerceAtLeast(1)
        val top = margin.coerceAtMost(maxOf(0, height - boxHeight))
        val right = width - margin - (panelX + panelWidth + gap)
        val left = panelX - gap - margin
        return when {
            right >= boxWidth -> Target(panelX + panelWidth + gap, top, boxWidth, boxHeight)
            left >= boxWidth -> Target(panelX - gap - boxWidth, top, boxWidth, boxHeight)
            maxOf(left, right) >= least ->
                if (right >= left) {
                    Target(panelX + panelWidth + gap, top, right, boxHeight)
                } else {
                    Target(margin, top, left, boxHeight)
                }
            else -> Target(((width - boxWidth) / 2).coerceAtLeast(0), top, boxWidth, boxHeight)
        }
    }
}
