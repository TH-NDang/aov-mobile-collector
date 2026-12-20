package vn.ndang.aovcollector

import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinScreensTest {
    private class Shot(val width: Int, val height: Int, val pixels: IntArray) {
        val rows: (Int, IntArray) -> Unit = { y, row -> System.arraycopy(pixels, y * width, row, 0, width) }

        fun page() = SkinScreens.read(width, height, rows) { HeroGrid.hasBackArrow(width, height, rows) }
    }

    /**
     * The user's screenshots of Marja's skin tab (13/12/2026), brought to the phone's 2400x1080 from the smaller
     * pictures sent, the UID at the bottom blanked: [default] the default skin in the small-square view, [effects]
     * Phù Quang Mạc Ảnh with its strip of effect icons, [open] the same with the effect list open, [plain] Yêu nữ săn mồi
     * without effects (the heart where the strip would be), [cards] the large-card view; [video] a skin's animation
     * playing full screen once chosen, [strip3] Huyết Mẫu Tà Linh, whose three icons sit in the middle of the strip
     * (both sent later the same day at 2400x1080, UID blanked; the round "AOV" on them is this app's own floating
     * button, not in its screenshots). From the user's run of 13/12/2026 (aov-skin-v1, UID blanked): [tall] Tel'Annas
     * Thứ nguyên vệ thần with its nine-line list over the tabs, [pick1] and [pick2] Marja's grid with the first and then
     * the second skin chosen; [alike] Mina at the end of her grid, two red-haired skins one under the other (14/12/2026,
     * with this app's own "AOV" button). [dark1] and [dark2]: the user's screenshots of 14/12/2026 where the run stopped
     * with "Không thấy lưới trang phục", the grid one row apart, a dark helmet on dark art in the left column (this
     * app's panel over the right of the page, UID blanked). [warm]: Zip's orange skin "Cá siêu quậy" from the user's run
     * of 17/12/2026, where the run stopped with "game rời tab Tr.phục" (UID blanked). JPEG decoded by the JDK's ImageIO,
     * reached by reflection as in [GameEntryTest].
     */
    private fun shot(name: String): Shot {
        System.setProperty("java.awt.headless", "true")
        val image = javaClass.getResourceAsStream("/screens/skin-$name.jpg")!!.use {
            Class.forName("javax.imageio.ImageIO").getMethod("read", InputStream::class.java).invoke(null, it)!!
        }
        val type = image.javaClass
        val w = type.getMethod("getWidth").invoke(image) as Int
        val h = type.getMethod("getHeight").invoke(image) as Int
        val get = type.getMethod(
            "getRGB",
            Int::class.java,
            Int::class.java,
            Int::class.java,
            Int::class.java,
            IntArray::class.java,
            Int::class.java,
            Int::class.java
        )
        return Shot(w, h, get.invoke(image, 0, 0, w, h, null, 0, w) as IntArray)
    }

    private val default by lazy { shot("default").page() }
    private val effects by lazy { shot("effects").page() }
    private val open by lazy { shot("effects-open").page() }
    private val plain by lazy { shot("plain").page() }
    private val cards by lazy { shot("cards").page() }
    private val video by lazy { shot("video").page() }
    private val strip3 by lazy { shot("strip3").page() }
    private val tall by lazy { shot("tall-list").page() }
    private val pick1 by lazy { shot("pick-1").page() }
    private val pick2 by lazy { shot("pick-2").page() }
    private val alike by lazy { shot("alike").page() }
    private val dark1 by lazy { shot("dark-1").page() }
    private val dark2 by lazy { shot("dark-2").page() }
    private val warm by lazy { shot("warm").page() }

    @Test fun theOpenTabIsToldOverWarmArt() {
        // The orange art comes out gold enough under "Chi tiết" for its grey line to read 0.42 gold: the lines' lift tells.
        assertEquals(SkinScreens.Tab.SKINS, warm.tab)
        assertFalse(warm.video)
        assertTrue(warm.cells.isNotEmpty())
    }

    @Test fun twoSkinsThatLookAlikeStayTwo() {
        // Mina's two red-haired skins, one under the other in the right column, read 13 apart: two skins.
        assertEquals(listOf(0, 1, 0, 1), alike.cells.map { it.column })
        assertEquals(listOf(false, false, true, false), alike.cells.map { it.chosen })
        for (i in 0..3) for (j in 0..3) if (i != j) assertFalse("$i $j", alike.cells[i].same(alike.cells[j]))
        assertTrue(alike.cells[1].distanceTo(alike.cells[3]) > 10)
    }

    @Test fun aDarkPictureWithNoOutlineKeepsItsRow() {
        // The dark helmet at the left of the second row shows almost no outline, the picture beside it does: the row
        // is there with both pictures, at one top.
        assertEquals(listOf(0, 1, 0, 1), dark1.cells.map { it.column })
        assertEquals(listOf(false, true, false, false), dark1.cells.map { it.chosen })
        assertEquals(dark1.cells[2].top, dark1.cells[3].top, 1e-9)
        for (i in 0..3) for (j in 0..3) if (i != j) assertFalse("$i $j", dark1.cells[i].same(dark1.cells[j]))
    }

    @Test fun theRightColumnAloneCanTellTheGrid() {
        // No left picture shows a clear outline; the right one of the top row, cut by the box by a few pixels, does.
        assertEquals(listOf(0, 1, 0, 1), dark2.cells.map { it.column })
        assertTrue(dark2.cells.all { it.loaded })
        // One row further down the grid: its top row is the bottom row of the screenshot before.
        assertTrue(dark1.cells[2].same(dark2.cells[0]))
        assertTrue(dark1.cells[3].same(dark2.cells[1]))
        for (i in 0..3) for (j in 0..3) if (i != j) assertFalse("$i $j", dark2.cells[i].same(dark2.cells[j]))
    }

    @Test fun aListLongEnoughToCoverTheTabsIsStillTheList() {
        // Its longest line reaches the right margin; the band and rim at its bottom tell it.
        assertTrue(tall.panel)
        assertNull(tall.tab)
        assertTrue(tall.strip)
        assertTrue(tall.cells.isEmpty())
        assertFalse(tall.video)
    }

    @Test fun aChosenPictureKeepsItsRowAndItsBlocks() {
        assertEquals(listOf(false, true, false, false), pick1.cells.map { it.chosen })
        assertEquals(listOf(false, false, true, false), pick2.cells.map { it.chosen })
        // The framed picture takes the top of the other picture of its row: its frame would pull its own outline off.
        assertEquals(pick1.cells[0].top, pick1.cells[1].top, 1e-9)
        assertEquals(pick2.cells[3].top, pick2.cells[2].top, 1e-9)
        // Each skin is the same picture framed and not; the four are four skins.
        pick1.cells.zip(pick2.cells).forEach { (a, b) -> assertTrue(a.same(b)) }
        for (i in 0..3) for (j in 0..3) if (i != j) assertFalse("$i $j", pick1.cells[i].same(pick2.cells[j]))
        listOf(pick1, pick2).forEach { assertFalse(it.panel) }
    }

    @Test fun theSkinTabIsToldByItsGoldLine() {
        listOf(default, effects, open, plain, cards).forEach { assertEquals(SkinScreens.Tab.SKINS, it.tab) }
    }

    @Test fun theSmallSquaresAreFoundWhereverTheBoxIsScrolled() {
        // The box at its top: Marja's default skin and Lam Hải yêu cơ, then two golden skins; the third row is cut.
        rows(default, .372, .560)
        // Scrolled: both rows lower in the box, none cut at its top.
        rows(effects, .418, .606)
        rows(plain, .418, .606)
        assertTrue((default.cells + effects.cells + plain.cells).all { it.loaded })
    }

    @Test fun theChosenSkinHasTheCreamFrame() {
        assertEquals(listOf(true, false, false, false), default.cells.map { it.chosen })
        assertEquals(listOf(false, false, true, false), effects.cells.map { it.chosen })
        assertEquals(listOf(false, false, true, false), plain.cells.map { it.chosen })
    }

    @Test fun aSkinIsKnownAgainAfterTheBoxScrolls() {
        // Yêu nữ săn mồi: second row in Phù Quang's shot, first row in its own; chosen in one, not in the other.
        assertTrue(effects.cells[0].same(plain.cells[2]))
        assertTrue(effects.cells[1].same(plain.cells[3]))
        // The golden skins: second row at the top of the box, first row once scrolled.
        assertTrue(default.cells[2].same(plain.cells[0]))
        assertTrue(default.cells[3].same(plain.cells[1]))
        // Every skin on one screen differs from every other.
        val all = default.cells + effects.cells
        for (i in all.indices) {
            for (j in i + 1 until all.size) {
                val known = setOf(i, j) == setOf(2, 4) || setOf(i, j) == setOf(3, 5)
                if (!known) assertFalse("$i ~ $j", all[i].same(all[j]))
            }
        }
    }

    @Test fun noGridInTheCardViewOrUnderTheEffectList() {
        assertTrue(cards.cells.isEmpty())
        assertTrue(open.cells.isEmpty())
    }

    @Test fun theStripOfEffectsIsToldFromTheHeartAndTheVideo() {
        assertTrue(effects.strip)
        assertTrue(open.strip)
        assertFalse(plain.strip)
        assertFalse(default.strip)
        assertFalse(cards.strip)
    }

    @Test fun aSkinAnimationPlayingFullScreenLeavesOnlyTheBackArrow() {
        assertTrue(video.video)
        assertEquals(null, video.tab)
        assertTrue(video.cells.isEmpty())
        assertFalse(video.strip)
        assertFalse(video.panel)
        assertTrue(SkinScreens.video(video, emptyList()))
        listOf(default, effects, open, plain, cards, strip3).forEach {
            assertFalse(it.video)
            assertFalse(SkinScreens.video(it, emptyList()))
        }
        // The page's own words read on it: not an animation, whatever the pixels say.
        assertFalse(SkinScreens.video(video, listOf(word("Chi tiết", .13, .035, .19, .075))))
    }

    @Test fun theStripIsFoundWhereverItsIconsSit() {
        // Four icons and an arrow from the box's left; three in its middle.
        assertEquals(222.0 / 2400, effects.stripX, 8.0 / 2400)
        assertTrue(strip3.strip)
        assertEquals(275.0 / 2400, strip3.stripX, 8.0 / 2400)
        assertEquals(SkinScreens.Tab.SKINS, strip3.tab)
        assertFalse(strip3.panel)
        assertEquals(listOf(0, 1, 0), strip3.cells.map { it.column })
        assertEquals(listOf(false, false, true), strip3.cells.map { it.chosen })
    }

    @Test fun theEffectListIsSeenOnlyWhenOpen() {
        assertTrue(open.panel)
        assertFalse(effects.panel)
        assertFalse(plain.panel)
        assertFalse(default.panel)
        assertFalse(cards.panel)
    }

    private fun word(text: String, left: Double, top: Double, right: Double, bottom: Double) =
        GameScreens.Word(text, left, top, right, bottom)

    @Test fun namesAndTheHeartAreReadFromTheirPlaces() {
        // Lines as ML Kit gives them on the screenshot of Phù Quang Mạc Ảnh (boxes measured on it).
        val words = listOf(
            word("Chi tiết", .12, .025, .19, .085),
            word("Chi tiết", .098, .232, .14, .262),
            word("Tr.phục", .187, .232, .23, .262),
            word("Phù Quang Mạc Ảnh", .743, .249, .862, .278),
            word("Marja", .743, .302, .805, .356),
            word("Thêm vào", .198, .952, .246, .972),
            word("d.sách", .207, .97, .238, .99),
            word("499", .452, .918, .473, .945),
            word("Mua tr.phục", .49, .914, .562, .95)
        )
        assertEquals("Phù Quang Mạc Ảnh", SkinScreens.skinName(words))
        assertEquals("Marja", SkinScreens.heroName(words))
        assertFalse(SkinScreens.heartAtEdge(words))
        assertEquals("Tr.phục", SkinScreens.skinsTab(words)?.text)
        assertFalse(SkinScreens.cardView(words))
        // Yêu nữ săn mồi: no strip, the heart's caption near the edge.
        val plainWords = listOf(word("Yêu nữ săn mồi", .743, .247, .834, .278), word("Thêm vào", .081, .952, .129, .972))
        assertTrue(SkinScreens.heartAtEdge(plainWords))
        // The large cards: "Share" under the chosen card.
        assertTrue(SkinScreens.cardView(listOf(word("Share", .11, .705, .155, .74))))
        assertNull(SkinScreens.heroName(emptyList()))
    }

    /** The Indonesian game's words, where the owner's phone showed them (19/12/2026, 2400x1080). */
    @Test
    fun readsTheIndonesianGamesWords() {
        val words = listOf(
            word("Detil", .13, .045, .17, .07),
            word("Skin", .19, .235, .225, .262),
            word("Masukkan ke", .08, .952, .13, .972),
            word("Wishlist", .085, .97, .125, .99)
        )
        assertTrue(SkinScreens.heroPage(words))
        assertEquals("Skin", SkinScreens.skinsTab(words)?.text)
        assertTrue(SkinScreens.heartAtEdge(words))
        assertEquals("Tampilan", SkinScreens.skinsTab(listOf(word("Tampilan", .18, .235, .235, .262)))?.text)
        assertFalse(SkinScreens.heroPage(listOf(word("Skin", .19, .235, .225, .262))))
    }

    /**
     * A plain navy picture (a skin's art not yet downloaded) is not the list: its two margins differ in blue, where the
     * list's are one colour (Valhein's Dimension Breaker in the Indonesian game, 20/12/2026).
     */
    @Test fun aPlainNavyPictureIsNotTheEffectList() {
        // The left margin stands near x 200 of 2400, the right one near x 665.
        fun panel(left: Int, right: Int) = SkinScreens.panel(2400, 1080) { _, row ->
            for (x in row.indices) row[x] = (0xFF shl 24) or (40 shl 16) or (52 shl 8) or (if (x < 400) left else right)
        }
        assertTrue(panel(97, 98))
        assertFalse(panel(99, 138))
    }

    @Test fun theIconsMarkIsLeftOutOfAnEffectLine() {
        fun line(text: String) = SkinScreens.effects(listOf(word(text, .095, .385, .2, .41)))
        assertEquals(listOf("Efek Kupu-Kupu"), line("&Efek Kupu-Kupu"))
        assertEquals(listOf("Efek Suara Eksklusif"), line("JEfek Suara Eksklusif"))
        assertEquals(listOf("Aksi Lobi Eksklusif"), line("2Aksi Lobi Eksklusif"))
        assertEquals(listOf("Zirah Blood Warrior"), line("M Zirah Blood Warrior"))
        for (kept in listOf("+ Hiệu ứng mới", "MVP Eksklusif", "Hiệu ứng quang ảnh", "4K Ultra")) assertEquals(listOf(kept), line(kept))
    }

    /** Flowborn's guide in the Indonesian game, boxes from the user's screenshots of 20/12/2026 (2400x1080). */
    @Test fun flowbornsGuideIsToldAndClosedByLanjut() {
        fun px(text: String, l: Int, t: Int, r: Int, b: Int) = word(text, l / 2400.0, t / 1080.0, r / 2400.0, b / 1080.0)
        val title = px("- Pembuatan Karakter 2D -", 954, 76, 1447, 118)
        val page = listOf(px("Flowborn", 1786, 331, 2014, 376), px("Wardrobe", 173, 1023, 287, 1045))
        val second = page + title + px("You can view and use it within the game after saving", 839, 762, 1560, 796)
        assertTrue(SkinScreens.guide(second))
        assertNull(SkinScreens.guideButton(second))
        val third = page + title + px("Lanjut", 1149, 964, 1251, 1001)
        assertTrue(SkinScreens.guide(third))
        assertEquals(1200.0 / 2400, SkinScreens.guideButton(third)!!.x, 1e-9)
        assertFalse(SkinScreens.guide(page))
    }

    /** A list of eight lines and more covers the tabs: its first line is near y .25, the captions' height (20/12/2026). */
    @Test fun aLongListsFirstLineIsKeptAndTheCaptionsAreNot() {
        val words = listOf(
            word("Chi tiết", .098, .232, .14, .262),
            word("Skin", .187, .232, .23, .262),
            word("Pose Kemenangan Eksklusif", .109, .245, .27, .272),
            word("Efek Suara Eksklusif", .109, .30, .25, .327)
        )
        assertEquals(listOf("Pose Kemenangan Eksklusif", "Efek Suara Eksklusif"), SkinScreens.effects(words))
        assertFalse(SkinScreens.listed(words.take(2)))
    }

    @Test fun theEffectLinesAreTakenFromInsideTheList() {
        val words = listOf(
            word("Vũ điệu thướt tha, uyển chuyển", .109, .385, .264, .41),
            word("kiều mị", .109, .41, .15, .432),
            word("Hiệu ứng quang ảnh tinh mỹ", .109, .468, .27, .495),
            word("Phù Quang Mạc Ảnh", .743, .249, .862, .278),
            word("Tr.phục", .187, .232, .23, .262),
            word("Thêm vào", .198, .952, .246, .972)
        )
        // The wrapped "kiều mị" joins its effect; the tab caption above the list is left out.
        assertEquals(listOf("Vũ điệu thướt tha, uyển chuyển kiều mị", "Hiệu ứng quang ảnh tinh mỹ"), SkinScreens.effects(words))
    }

    /** Two whole rows of two pictures, their middles at [first] and [second] of the height, give or take 8 pixels (the chosen one's frame pulls it up). */
    private fun rows(page: SkinScreens.Page, first: Double, second: Double) {
        assertEquals(listOf(0, 1, 0, 1), page.cells.map { it.column })
        listOf(first, first, second, second).zip(page.cells).forEach { (y, cell) -> assertEquals(y, cell.y, .008) }
        page.cells.forEach { assertEquals(if (it.column == 0) .125 else .195, it.x, .004) }
    }
}
