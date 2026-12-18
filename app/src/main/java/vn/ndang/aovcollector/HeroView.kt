package vn.ndang.aovcollector

/**
 * The hero page with its controls hidden, for photos of the hero: a tap on the hero's model opens it. The macro taps
 * empty space at .60, .82 to close a panel, and Thane's legs stand there (the user's run of 10/11): from his overview
 * on, every photo showed him alone, the skills were tapped where nothing was, and the run went on to the next hero.
 * The view keeps only the back arrow at the top left, which brings the page back, and a camera button at the right.
 *
 * Measured on that run's 332 hero photos: on Thane's 14 the page's title ("Chi tiết") lights no pixel and the camera
 * glyph 407 of its box's samples; on the 318 others the title lights 30 or more and the box 34 at most.
 */
object HeroView {
    private const val TITLE_LEFT = .12
    private const val TITLE_RIGHT = .21
    private const val TITLE_TOP = .025
    private const val TITLE_BOTTOM = .085
    private const val CAMERA_LEFT = .89
    private const val CAMERA_RIGHT = .915
    private const val CAMERA_TOP = .48
    private const val CAMERA_BOTTOM = .52

    /** Fewer lit pixels of the title than this, and more of the camera glyph than [CAMERA]: the hero alone. */
    private const val TITLE = 15
    private const val CAMERA = 150

    /**
     * The menu of the "Chi tiết" button at the bottom left, "Đặc biệt" over "Thuộc tính": a slate box, (48, 52, 96).
     * On the user's run of 17/12/2026 the box's samples read slate .88 or more with the menu open, .10 at most without.
     */
    private const val MENU_LEFT = .065
    private const val MENU_RIGHT = .18
    private const val MENU_TOP = .64
    private const val MENU_BOTTOM = .80
    private const val MENU = .5

    /**
     * The buttons at the bottom right, "Ảnh", "Thử", "Trang bị", "Tự th.lập": white glyphs, dimmed when a panel lies
     * over the page (the attributes, a skill's description). Same run: 55 or more of their box's 6966 samples white on
     * the page, none under a panel.
     */
    private const val BUTTONS_LEFT = .735
    private const val BUTTONS_RIGHT = .95
    private const val BUTTONS_TOP = .855
    private const val BUTTONS_BOTTOM = .905
    private const val BUTTONS = .002

    /**
     * The hero page as one screenshot shows it: its open [tab], its skill row [skills], the "Chi tiết" [menu] open, a
     * panel over it ([veiled]), the hero shown [alone] for photos, or the [intro]: a new hero's animation playing full
     * screen as it opens, every control hidden but the back arrow, as a skin's does once chosen ([SkinScreens.Page.video]).
     */
    class Page(
        val tab: SkinScreens.Tab?,
        val skills: SkillRow.Row,
        val menu: Boolean,
        val veiled: Boolean,
        val alone: Boolean,
        val intro: Boolean
    ) {
        /** The page at rest on "Chi tiết", its skill row shown and nothing open over it: a tap to close things is not needed. */
        val clean get() = tab == SkinScreens.Tab.DETAILS && skills.centres != null && !menu && !veiled && !alone
    }

    fun read(width: Int, height: Int, pixels: (y: Int, row: IntArray) -> Unit): Page {
        val cache = HashMap<Int, IntArray>()
        val rows = { y: Int, line: IntArray ->
            val at = y.coerceIn(0, height - 1)
            System.arraycopy(cache.getOrPut(at) { IntArray(width).also { pixels(at, it) } }, 0, line, 0, width)
        }
        val skills = SkillRow.read(width, height, rows)
        val alone = alone(width, height, rows)
        val skin = SkinScreens.read(width, height, rows) { HeroGrid.hasBackArrow(width, height, rows) }
        return Page(
            skin.tab,
            skills,
            share(width, height, rows, MENU_LEFT, MENU_RIGHT, MENU_TOP, MENU_BOTTOM, ::slate) >= MENU,
            share(width, height, rows, BUTTONS_LEFT, BUTTONS_RIGHT, BUTTONS_TOP, BUTTONS_BOTTOM, ::white) < BUTTONS,
            alone,
            !alone && skills.centres == null && skin.video
        )
    }

    private fun slate(p: Int): Boolean {
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        return r in 35..85 && g in 40..90 && b in 75..130 && b - r >= 25
    }

    private fun white(p: Int) = (299 * (p shr 16 and 255) + 587 * (p shr 8 and 255) + 114 * (p and 255)) / 1000 > 200

    private fun share(
        width: Int,
        height: Int,
        rows: (Int, IntArray) -> Unit,
        left: Double,
        right: Double,
        top: Double,
        bottom: Double,
        lit: (Int) -> Boolean
    ): Double {
        val row = IntArray(width)
        var n = 0
        var all = 0
        for (y in (top * height).toInt() until (bottom * height).toInt() step 2) {
            rows(y, row)
            for (x in (left * width).toInt() until (right * width).toInt() step 2) {
                all++
                if (lit(row[x])) n++
            }
        }
        return if (all == 0) 0.0 else n.toDouble() / all
    }

    fun alone(width: Int, height: Int, pixels: (y: Int, row: IntArray) -> Unit): Boolean {
        val row = IntArray(width)
        var title = 0
        var camera = 0
        for (y in (TITLE_TOP * height).toInt() until (TITLE_BOTTOM * height).toInt() step 2) {
            pixels(y, row)
            for (x in (TITLE_LEFT * width).toInt() until (TITLE_RIGHT * width).toInt() step 2) {
                val p = row[x]
                // White or gold letters.
                if ((p shr 16 and 255) > 170 && (p shr 8 and 255) > 150 && (p and 255) > 90) title++
            }
        }
        if (title >= TITLE) return false
        for (y in (CAMERA_TOP * height).toInt() until (CAMERA_BOTTOM * height).toInt() step 2) {
            pixels(y, row)
            for (x in (CAMERA_LEFT * width).toInt() until (CAMERA_RIGHT * width).toInt() step 2) {
                val p = row[x]
                // The glyph's pale blue grey over its dark disc.
                if ((p shr 16 and 255) > 130 && (p shr 8 and 255) > 160 && (p and 255) > 190) camera++
            }
        }
        return camera >= CAMERA
    }
}
