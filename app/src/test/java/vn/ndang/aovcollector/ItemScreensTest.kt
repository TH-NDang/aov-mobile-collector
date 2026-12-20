package vn.ndang.aovcollector

import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemScreensTest {
    private class Shot(val width: Int, val height: Int, val pixels: IntArray) {
        val rows: (Int, IntArray) -> Unit = { y, row -> System.arraycopy(pixels, y * width, row, 0, width) }

        fun page() = ItemScreens.read(width, height, rows)
    }

    /**
     * The user's screenshots of 14/12/2026 at the phone's 2400x1080, the UID at the bottom blurred: [preparation]
     * Marja's Chuẩn bị; [cong] the shop's Công tab with nothing chosen, [chosen] the same with Thương Longinus chosen
     * (right column, top row); [support1] and [support2] the Phụ trợ tab with Thổ hệ bảo thạch and then Hỏa hệ bảo
     * thạch chosen, each with its own five items in the right column; [longinus] and [hecate] the "Chi tiết đồ" window
     * of two right-column items (no "Cấu tạo trang bị" row), [dagger] that of Dao găm, whose row holds seven items and
     * the start of an eighth. JPEG decoded by the JDK's ImageIO, reached by reflection as in [GameEntryTest].
     */
    private fun shot(name: String): Shot {
        System.setProperty("java.awt.headless", "true")
        val image = javaClass.getResourceAsStream("/screens/item-$name.jpg")!!.use {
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

    private val preparation by lazy { shot("preparation").page() }
    private val cong by lazy { shot("cong").page() }
    private val chosen by lazy { shot("cong-chosen").page() }
    private val support1 by lazy { shot("support-1").page() }
    private val support2 by lazy { shot("support-2").page() }
    private val longinus by lazy { shot("details-longinus").page() }
    private val hecate by lazy { shot("details-hecate").page() }
    private val dagger by lazy { shot("details-dagger").page() }

    private fun column(page: ItemScreens.Page, c: Int) = page.cells.filter { it.column == c }

    @Test
    fun tellsTheOpenTab() {
        assertEquals(0, cong.tab)
        assertEquals(0, chosen.tab)
        assertEquals(5, support1.tab)
        assertEquals(5, support2.tab)
        assertNull(preparation.tab)
        assertFalse(preparation.shop)
    }

    @Test
    fun readsTheThreeColumnsOfTheCongTab() {
        // Five whole rows show, every column full.
        assertEquals(5, cong.rows.size)
        assertEquals(listOf(5, 5, 5), (0 until 3).map { column(cong, it).size })
        assertTrue(cong.cells.all { it.loaded })
        assertTrue(cong.cells.none { it.chosen })
        // The rows' tops, measured on the screenshot.
        val tops = cong.rows.map { (it.top * 1080).toInt() }
        for ((top, measured) in tops.zip(listOf(337, 492, 647, 803, 958))) assertTrue("$tops", kotlin.math.abs(top - measured) <= 2)
    }

    @Test
    fun tellsTheChosenItemAndItsButton() {
        assertFalse(cong.details)
        assertTrue(chosen.details)
        val framed = chosen.cells.filter { it.chosen }
        assertEquals(1, framed.size)
        assertEquals(2, framed.single().column)
        assertTrue(framed.single().y < .40)
        // The same items wherever chosen or not: every cell of one screenshot matches the same place in the other.
        for ((a, b) in cong.cells.zip(chosen.cells)) assertTrue("$a", a.same(b))
    }

    @Test
    fun tellsItemsApart() {
        val all = cong.cells
        for (i in all.indices) for (j in i + 1 until all.size) assertFalse("${all[i]} ${all[j]}", all[i].same(all[j]))
    }

    @Test
    fun readsThePhuTroColumnsThatEndEarly() {
        assertEquals(1, column(support1, 0).size)
        assertEquals(2, column(support1, 1).size)
        assertEquals(5, column(support1, 2).size)
        // The left column ends after its first row: its places below are empty.
        assertEquals(listOf(true, false, false, false, false), support1.rows.map { it.filled[0] })
        assertEquals(listOf(true, true, false, false, false), support1.rows.map { it.filled[1] })
        val framed = support1.cells.single { it.chosen }
        assertEquals(1, framed.column)
        assertTrue(framed.y < .40)
        assertEquals(1, support2.cells.single { it.chosen }.column)
        assertTrue(support2.cells.single { it.chosen }.y in .45..0.55)
    }

    @Test
    fun theRightColumnOfPhuTroFollowsTheMiddleItem() {
        // The left and middle items are the same on both screenshots, the right column's five are all others.
        assertTrue(column(support1, 0).single().same(column(support2, 0).single()))
        for ((a, b) in column(support1, 1).zip(column(support2, 1))) assertTrue(a.same(b))
        for (a in column(support1, 2)) for (b in column(support2, 2)) assertFalse("$a $b", a.same(b))
    }

    @Test
    fun readsTheDetailsWindow() {
        for (page in listOf(longinus, hecate, dagger)) {
            assertTrue(page.window)
            assertNull(page.tab)
            assertFalse(page.shop)
            assertTrue(page.cells.isEmpty())
        }
        for (page in listOf(cong, chosen, support1, preparation)) assertFalse(page.window)
        // Right-column items go into nothing; Dao găm into seven in sight.
        assertEquals(0, longinus.builds)
        assertEquals(0, hecate.builds)
        assertEquals(ItemScreens.BUILDS_PLACES, dagger.builds)
    }

    @Test
    fun tellsALongText() {
        // Thương Longinus and Thổ hệ bảo thạch fill the panel to its lowest line; nothing chosen has no text there.
        assertTrue(chosen.textEnds)
        assertTrue(support1.textEnds)
        assertFalse(cong.textEnds)
        assertFalse(ItemScreens.still(chosen.text, cong.text))
        assertTrue(ItemScreens.still(chosen.text, chosen.text))
    }

    /**
     * Thương Longinus with its lowest lines (y 840 to 960) turned [k] of the way from the empty panel of [cong] to the
     * letters, the panel's ground kept: grey text where it was pale. Only the panel is changed.
     */
    private fun faded(k: Double, top: Int = 840): Shot {
        val letters = shot("cong-chosen")
        val ground = shot("cong")
        val pixels = letters.pixels.copyOf()
        for (y in top until 960) {
            for (x in 1880 until 2260) {
                val i = y * letters.width + x
                val a = letters.pixels[i]
                val b = ground.pixels[i]
                var p = 0xFF shl 24
                for (shift in intArrayOf(16, 8, 0)) {
                    val from = b shr shift and 255
                    p = p or ((from + k * ((a shr shift and 255) - from)).toInt() shl shift)
                }
                pixels[i] = p
            }
        }
        return Shot(letters.width, letters.height, pixels)
    }

    @Test
    fun tellsALongTextWhoseLowestLinesAreGrey() {
        // Letters about 120 bright on a ground of 88: the old pale-letter test (135 and more) found none of them.
        assertTrue(faded(.45).page().textEnds)
        assertTrue(faded(.35).page().textEnds)
    }

    @Test
    fun tellsALongTextWithAGapAtTheBottom() {
        // The lowest line empty between two paragraphs: the line above still says the text may go on.
        assertTrue(faded(0.0, 895).page().textEnds)
        // All three lowest lines empty: the text ends above them.
        assertFalse(faded(0.0).page().textEnds)
    }

    @Test
    fun readsTheWords() {
        fun w(text: String, x: Double, y: Double) = GameScreens.Word(text, x - .03, y - .015, x + .03, y + .015)
        assertTrue(ItemScreens.preparation(listOf(w("Chuẩn bị", .17, .056), w("Trang bị", .62, .186))))
        assertFalse(ItemScreens.preparation(listOf(w("Trang bị", .16, .056))))
        assertTrue(ItemScreens.shopTitle(listOf(w("Trang bị", .16, .056))))
        assertEquals("Thương Longinus", ItemScreens.itemName(listOf(w("Thương Longinus", .863, .346), w("+80 Công vật lý", .84, .42))))
        assertEquals(
            listOf("+80 Công vật lý", "+15% Giảm hồi chiêu"),
            ItemScreens.itemLines(listOf(w("+15% Giảm hồi chiêu", .85, .46), w("+80 Công vật lý", .84, .42)))
        )
        assertEquals(.9, ItemScreens.lobbyButton(listOf(w("Trang bị", .5, .9)))!!.y, 1e-9)
    }

    /**
     * The Indonesian game writes "Item" on the lobby button, Chuẩn bị's title, its first row and the shop's title
     * (screenshots of 19/12/2026): Chuẩn bị is the title with its row, the shop the title without one.
     */
    @Test
    fun readsTheIndonesianGamesWords() {
        fun w(text: String, x: Double, y: Double) = GameScreens.Word(text, x - .03, y - .015, x + .03, y + .015)
        val preparation = listOf(w("Item", .15, .056), w("Item", .61, .188), w("Rune", .615, .368))
        assertTrue(ItemScreens.preparation(preparation))
        assertFalse(ItemScreens.shopTitle(preparation))
        val shop = listOf(w("Item", .146, .056), w("Attack", .095, .347), w("Magic", .094, .447))
        assertTrue(ItemScreens.shopTitle(shop))
        assertFalse(ItemScreens.preparation(shop))
        assertEquals(.418, ItemScreens.lobbyButton(listOf(w("Item", .418, .927)))!!.x, 1e-9)
    }

    /** The lobby button's icon read as a mark before "Item", or its letters misread, is still the button; other words are not. */
    @Test
    fun theLobbyButtonIsFoundThroughItsIconAndMisreadLetters() {
        fun w(text: String) = GameScreens.Word(text, .39, .91, .45, .94)
        for (text in listOf("Item", "XItem", "/ Item", "ltem", "Itern", "1tem", "Trang bị", "% Trang bị")) {
            assertEquals(text, .42, ItemScreens.lobbyButton(listOf(w(text)))!!.x, 1e-9)
        }
        for (text in listOf("Hero", "Items shop", "Equipment item", "Trang phục")) {
            assertNull(text, ItemScreens.lobbyButton(listOf(w(text))))
        }
        assertNull(ItemScreens.lobbyButton(listOf(GameScreens.Word("Item", .39, .30, .45, .33))))
        assertEquals("Hero, Item", ItemScreens.bottomWords(listOf(w("Hero"), GameScreens.Word("Bag", .1, .1, .2, .2), w("Item"))))
    }
}
