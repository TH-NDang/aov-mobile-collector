package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelOverlayGeometryTest {
    @Test fun compactWindowIncludesPaddingWithoutReducingTouchTarget() {
        assertEquals(56, PanelOverlayGeometry.COMPACT_SIZE_DP)
        assertEquals(48, PanelOverlayGeometry.COMPACT_SIZE_DP - 2 * PanelOverlayGeometry.COMPACT_PADDING_DP)
        assertEquals(48, PanelOverlayGeometry.HANDLE_SIZE_DP)
    }

    @Test fun fractionalDensityComposesPixelsWithoutShrinkingHandleOrChangingWindowShape() {
        for (density in listOf(1f, 1.5f, 2.625f, 2.75f, 3f)) {
            val handle = (PanelOverlayGeometry.HANDLE_SIZE_DP * density).toInt()
            val padding = (PanelOverlayGeometry.COMPACT_PADDING_DP * density).toInt()
            val composed = PanelOverlayGeometry.compactSize(handle, padding)
            assertEquals(handle, composed - 2 * padding)
            assertTrue(kotlin.math.abs(composed - (PanelOverlayGeometry.COMPACT_SIZE_DP * density).toInt()) <= 1)
            // The same composition also protects callers using rounded Android dimension pixels.
            val roundedHandle = (PanelOverlayGeometry.HANDLE_SIZE_DP * density + .5f).toInt()
            val roundedPadding = (PanelOverlayGeometry.COMPACT_PADDING_DP * density + .5f).toInt()
            assertEquals(roundedHandle, PanelOverlayGeometry.compactSize(roundedHandle, roundedPadding) - 2 * roundedPadding)
        }
    }

    @Test fun targetStaysAboveNavigationAndWithinPortraitLandscapeAndCutoutInsets() {
        for (density in listOf(1, 2, 3)) {
            for ((width, height) in listOf(360 to 800, 800 to 360)) {
                val target = PanelOverlayGeometry.trash(
                    width * density,
                    height * density,
                    24 * density,
                    30 * density,
                    10 * density,
                    24 * density,
                    64 * density,
                    80 * density
                )
                assertEquals(64 * density, target.width)
                assertEquals(80 * density, height * density - 24 * density - target.y - target.height)
                assertTrue(target.x >= 24 * density && target.x + target.width <= (width - 10) * density)
                assertTrue(target.y >= 30 * density)
            }
        }
    }

    @Test fun tinySafeAreaClampsGapAndTargetRatherThanEscapingDisplay() {
        val target = PanelOverlayGeometry.trash(120, 100, 20, 20, 20, 30, 64, 80)
        assertEquals(50, target.width)
        assertEquals(20, target.y)
        assertTrue(target.x >= 20 && target.x + target.width <= 100)
        assertEquals(70, target.y + target.height)
    }

    @Test fun sheetOpensBesideThePanelOnTheSideWithRoom() {
        // Landscape phone, 914 x 411 dp safe area at density 1; panel at the left edge.
        val right = PanelOverlayGeometry.sheet(914, 411, 8, 8, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(260, 8, 330, 395), right)
        // Panel dragged to the right edge: the box opens on its left.
        val left = PanelOverlayGeometry.sheet(914, 411, 662, 8, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(324, 8, 330, 395), left)
    }

    @Test fun narrowScreenNarrowsTheBoxThenPutsItUnderOrOverThePanel() {
        // 300 dp free on the right: narrower than wished, still beside the panel.
        val narrow = PanelOverlayGeometry.sheet(600, 400, 40, 8, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(292, 8, 300, 384), narrow)
        // Portrait phone, panel at the top: no side has room, the box goes under the panel, never on it.
        val under = PanelOverlayGeometry.sheet(411, 900, 8, 8, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(8, 276, 330, 616), under)
        // Panel dragged low: more room above, the box goes over it.
        val over = PanelOverlayGeometry.sheet(411, 900, 120, 600, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(73, 8, 330, 584), over)
        for (box in listOf(under, over)) {
            assertTrue(box.x >= 0 && box.x + box.width <= 411)
            assertTrue(box.y >= 276 || box.y + box.height <= 592)
        }
        // Small phone turned sideways, panel in the middle, no height under or over it: the wider side, narrowed.
        val sideways = PanelOverlayGeometry.sheet(683, 387, 168, 8, 244, 260, 330, 280, 8, 8)
        assertEquals(PanelOverlayGeometry.Target(420, 8, 255, 371), sideways)
        // Tiny: no room anywhere, it lies over the panel but never wider than the screen.
        val tiny = PanelOverlayGeometry.sheet(200, 120, 0, 0, 120, 100, 330, 280, 8, 8)
        assertTrue(tiny.width <= 200 - 16 && tiny.height == 104)
    }
}
