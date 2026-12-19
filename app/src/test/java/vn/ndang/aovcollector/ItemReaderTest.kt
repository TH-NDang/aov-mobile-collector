package vn.ndang.aovcollector

import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemReaderTest {
    /**
     * One tab of the fake shop: its three columns of item names, top to bottom. With [depends], the right column is the
     * set of the middle item chosen (Phụ trợ): [sets] by middle item, [columns] [2] before any is chosen.
     */
    private class Tab(val columns: List<List<String>>, val sets: Map<String, List<String>> = emptyMap()) {
        val depends get() = sets.isNotEmpty()
    }

    /**
     * The shop as the game answers taps and drags: five whole rows show, a slow drag up moves the list by the rows
     * dragged, a flick down goes to the top. Items in [long] have a text two drags long; items of the first two columns
     * go into [builds] items (more than seven: the row drags once). Callbacks run from a queue, as on the phone.
     */
    private class Game(val tabs: List<Tab>) : ItemReader.Screen {
        var tab = 0
        var offset = 0
        var chosen: String? = null
        var middle: String? = null
        var window = false
        var textPage = 0
        var buildsPage = 0
        var long = emptySet<String>()

        /** Drags that move the text of these items, for texts other than two drags long. */
        var textPages = emptyMap<String, Int>()

        /** Item and text page at which the game lets one drag up pass without moving the text. */
        val passOnce = HashSet<Pair<String?, Int>>()

        /** Pages of a text whose lowest line is grey, which the screen reader once missed: no textEnds there. */
        var grey = emptySet<Pair<String, Int>>()

        /** How far up one flick down brings the text back; all the way when null. */
        var flickBack: Int? = null
        var flicks = 0
        var builds = emptyMap<String, Int>()

        /** The list slides one row down after these items are chosen, as the skin grid did. */
        var slideAfter = emptySet<String>()

        /** Where the run starts: 0 the shop, 1 Chuẩn bị, 2 the lobby. */
        var place = 0
        var itemTaps = 0
        val taps = HashMap<String, Int>()
        val kept = ArrayList<String>()
        val notes = ArrayList<String>()
        val items = ArrayList<ItemReader.Item>()
        val tabsDone = ArrayList<Int>()
        var outcome: ItemReader.Outcome? = null
        private val queue = ArrayDeque<() -> Unit>()

        override val alive get() = outcome == null

        fun run(reader: ItemReader) {
            reader.start()
            var steps = 0
            while (queue.isNotEmpty()) {
                queue.removeFirst()()
                check(++steps < 200_000) { "runs on" }
            }
        }

        private fun post(then: () -> Unit) {
            queue.addLast(then)
        }

        fun column(c: Int): List<String> {
            val t = tabs[tab]
            if (c == 2 && t.depends) return middle?.let { t.sets[it] } ?: t.columns[2]
            return t.columns[c]
        }

        private val rows get() = (0 until 3).maxOf { column(it).size }
        private val lastOffset get() = maxOf(0, rows - 5)

        private fun signature(name: String): IntArray = java.util.Random(name.hashCode().toLong()).let { r ->
            IntArray(192) { 20 + r.nextInt(216) }
        }

        private fun top(k: Int) = 337.0 / 1080 + k * ItemScreens.ROW_PITCH

        private val left = doubleArrayOf(682.0 / 2400, 1047.0 / 2400, 1413.0 / 2400)

        private fun at(c: Int, k: Int) = column(c).getOrNull(offset + k)

        private fun page(): ItemScreens.Page {
            if (place != 0) return ItemScreens.Page(null, emptyList(), emptyList(), false, false, 0, IntArray(96), false, IntArray(0))
            if (window) {
                val count = builds[chosen] ?: 0
                val row = IntArray(336) { (it + buildsPage * 37 + (chosen?.hashCode() ?: 0)) % 200 }
                return ItemScreens.Page(null, emptyList(), emptyList(), false, true, minOf(7, count), IntArray(0), false, row)
            }
            val cells = ArrayList<ItemScreens.Cell>()
            val rows = ArrayList<ItemScreens.Row>()
            for (k in 0 until 5) {
                val filled = BooleanArray(3) { at(it, k) != null }
                rows += ItemScreens.Row(top(k), filled)
                for (c in 0 until 3) {
                    val name = at(c, k) ?: continue
                    cells += ItemScreens.Cell(
                        c,
                        left[c],
                        top(k),
                        left[c] + 118.0 / 2400,
                        top(k) + 118.0 / 1080,
                        signature(name),
                        true,
                        name == chosen
                    )
                }
            }
            val text = IntArray(96) { (it + textPage * 41 + (chosen?.hashCode() ?: 0)) % 200 }
            val pages = textPages[chosen] ?: if (chosen in long) 2 else 0
            val ends = textPage < pages && (chosen to textPage) !in grey
            return ItemScreens.Page(tab, cells, rows, chosen != null, false, 0, text, ends, IntArray(0))
        }

        private fun word(text: String, x: Double, y: Double, w: Double = .06, h: Double = .03) =
            GameScreens.Word(text, x - w / 2, y - h / 2, x + w / 2, y + h / 2)

        private fun words(): List<GameScreens.Word> = when (place) {
            1 -> listOf(word("Chuẩn bị", .17, .056), word("Trang bị", .62, .186))
            2 -> listOf(word("Trang bị", .45, .90))
            else -> listOfNotNull(word("Trang bị", .16, .056), chosen?.let { word(it, .863, .346, .1) })
        }

        override fun look(text: ItemReader.Text, then: (ItemReader.Look?) -> Unit) {
            val page = page()
            val words = if (text == ItemReader.Text.PAGE) words() else emptyList()
            post {
                then(object : ItemReader.Look {
                    override val page = page
                    override val words = words

                    override fun done(keep: String?) {
                        if (keep != null) kept += keep
                    }
                })
            }
        }

        override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
            when {
                place == 2 -> if (abs(y - .90) < .03) place = 1
                place == 1 -> if (abs(x - ItemScreens.PREPARATION_X) < .02 && abs(y - ItemScreens.PREPARATION_Y) < .03) place = 0
                window -> if (abs(x - ItemScreens.CLOSE_X) < .02 && abs(y - ItemScreens.CLOSE_Y) < .03) {
                    window = false
                    buildsPage = 0
                } else {
                    error("tap $x,$y over the window")
                }
                abs(x - ItemScreens.TAB_X) < .05 -> {
                    val t = ((y - ItemScreens.tabY(0)) / (ItemScreens.tabY(1) - ItemScreens.tabY(0))).roundToInt()
                    if (t != tab) {
                        tab = t
                        offset = 0
                        chosen = null
                        middle = null
                    }
                }
                abs(x - ItemScreens.DETAILS_X) < .03 && abs(y - ItemScreens.DETAILS_Y) < .03 -> if (chosen != null) {
                    window = true
                    buildsPage = 0
                }
                else -> {
                    val c = left.indexOfFirst { x in it..it + 118.0 / 2400 }
                    val k = (0 until 5).firstOrNull { y in top(it)..top(it) + 118.0 / 1080 }
                    check(c >= 0 && k != null) { "tap $x,$y off the list" }
                    val name = at(c, k!!)!!
                    itemTaps++
                    taps[name] = (taps[name] ?: 0) + 1
                    chosen = name
                    textPage = 0
                    if (c == 1) middle = name
                    if (name in slideAfter && offset < lastOffset) offset++
                }
            }
            post { then(true) }
        }

        override fun drag(x: Double, y: Double, toX: Double, toY: Double, fling: Boolean, then: (Boolean) -> Unit) {
            when {
                window -> if (toX < x && buildsPage == 0 && (builds[chosen] ?: 0) > 7) buildsPage = 1
                abs(x - ItemScreens.TEXT_DRAG_X) < .01 -> if (toY < y) {
                    if (!passOnce.remove(chosen to textPage) && textPage < (textPages[chosen] ?: if (chosen in long) 2 else 0)) textPage++
                } else {
                    flicks++
                    textPage = maxOf(0, textPage - (flickBack ?: textPage))
                }
                fling && toY > y -> offset = 0
                toY < y -> offset = minOf(lastOffset, offset + ((y - toY) / ItemScreens.ROW_PITCH).roundToInt())
            }
            post { then(true) }
        }

        override fun later(ms: Long, then: () -> Unit) = post(then)

        override fun note(text: String) {
            notes += text
        }

        override fun item(item: ItemReader.Item) {
            items += item
        }

        override fun tabDone(tab: Int) {
            tabsDone += tab
        }
    }

    private fun reader(game: Game, tabs: List<Int> = listOf(0), options: ItemReader.Options = ItemReader.Options()) =
        ItemReader(tabs, options, game) { game.outcome = it }

    private fun names(prefix: String, n: Int) = (1..n).map { "$prefix $it" }

    @Test
    fun takesEveryItemOfALongTabColumnByColumn() {
        val cong = Tab(listOf(names("A", 7), names("B", 9), names("C", 16)))
        val game = Game(listOf(cong))
        game.run(reader(game))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        val got = game.items.map { it.name }
        assertEquals((names("A", 7) + names("B", 9) + names("C", 16)).toSet(), got.toSet())
        assertEquals(got.size, got.toSet().size)
        // Each touched once: no item taken twice.
        assertTrue(game.taps.values.all { it == 1 })
        // The left column first, the right one once, after the first middle item.
        assertEquals(names("A", 7), got.take(7))
        assertEquals("B 1", got[7])
        assertEquals(names("C", 16), got.subList(8, 24))
        assertEquals(names("B", 9).drop(1), got.drop(24))
        assertEquals((1..32).toList(), game.items.map { it.number })
        assertEquals(listOf(0), game.tabsDone)
        // One photo each, with the window: cong-01 and cong-01-chi-tiet.
        assertTrue("cong-01" in game.kept && "cong-01-chi-tiet" in game.kept && "cong-32-chi-tiet" in game.kept)
        assertEquals(64, game.kept.size)
    }

    @Test
    fun walksTheRightColumnOfEachMiddleItemInPhuTro() {
        val phuTro = Tab(
            listOf(listOf("Nguyên tố"), listOf("Thổ hệ", "Hỏa hệ"), emptyList()),
            mapOf("Thổ hệ" to names("Đại địa", 5), "Hỏa hệ" to names("Liệt hỏa", 5))
        )
        val game = Game(List(6) { Tab(listOf(emptyList(), emptyList(), emptyList())) }.toMutableList().also { it[5] = phuTro })
        game.run(reader(game, listOf(5)))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(
            listOf("Nguyên tố", "Thổ hệ") + names("Đại địa", 5) + "Hỏa hệ" + names("Liệt hỏa", 5),
            game.items.map { it.name }
        )
        // Each right item knows the middle item it belongs to.
        assertEquals(setOf(2), game.items.filter { it.name.startsWith("Đại địa") }.map { it.middle }.toSet())
        assertEquals(setOf(8), game.items.filter { it.name.startsWith("Liệt hỏa") }.map { it.middle }.toSet())
        assertTrue("phu-tro-13" in game.kept)
    }

    @Test
    fun dragsALongTextAndAFullRowOfLaterItems() {
        val cong = Tab(listOf(names("A", 2), names("B", 1), names("C", 2)))
        val game = Game(listOf(cong)).apply {
            long = setOf("C 1")
            builds = mapOf("A 1" to 9, "A 2" to 7, "B 1" to 3)
        }
        game.run(reader(game))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        val c1 = game.items.single { it.name == "C 1" }
        // Two drags move the text, the third does not: two photos more, then the window.
        assertEquals(listOf("cong-04", "cong-04-mo-ta-2", "cong-04-mo-ta-3", "cong-04-chi-tiet"), c1.photos)
        // A row of nine drags once; seven full that does not move, no photo more.
        assertEquals(listOf("cong-01", "cong-01-chi-tiet", "cong-01-chi-tiet-2"), game.items.single { it.name == "A 1" }.photos)
        assertEquals(listOf("cong-02", "cong-02-chi-tiet"), game.items.single { it.name == "A 2" }.photos)
    }

    @Test
    fun dragsALongTextToItsEndThroughGreyLines() {
        val cong = Tab(listOf(names("A", 2), emptyList(), emptyList()))
        val game = Game(listOf(cong)).apply {
            textPages = mapOf("A 1" to 4)
            // After the first drag the lowest line is grey: the text goes on all the same.
            grey = setOf("A 1" to 1, "A 1" to 2)
            flickBack = 2
        }
        game.run(reader(game, options = ItemReader.Options(text = true, details = false)))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        // Four drags move the text, the fifth does not: four photos more.
        assertEquals(
            listOf("cong-01", "cong-01-mo-ta-2", "cong-01-mo-ta-3", "cong-01-mo-ta-4", "cong-01-mo-ta-5"),
            game.items.single { it.name == "A 1" }.photos
        )
        // One flick brings it two pages up only: flicked again until it shows its start.
        assertEquals(2, game.flicks)
        assertEquals(listOf("cong-02"), game.items.single { it.name == "A 2" }.photos)
    }

    /** "Thương khung kiếm" (19/12/2026): the game let one drag pass, and the reader took the text as ended 6 lines early. */
    @Test
    fun aDragTheGameLetPassIsMadeAgain() {
        val cong = Tab(listOf(names("A", 2), emptyList(), emptyList()))
        val game = Game(listOf(cong)).apply {
            textPages = mapOf("A 1" to 3)
            passOnce += "A 1" to 1
        }
        game.run(reader(game, options = ItemReader.Options(text = true, details = false)))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(
            listOf("cong-01", "cong-01-mo-ta-2", "cong-01-mo-ta-3", "cong-01-mo-ta-4"),
            game.items.single { it.name == "A 1" }.photos
        )
        assertTrue(game.notes.toString(), game.notes.any { it.contains("game bỏ qua một lần kéo") })
        assertEquals(listOf("cong-02"), game.items.single { it.name == "A 2" }.photos)
    }

    @Test
    fun stopsAVeryLongTextAtItsLimit() {
        val cong = Tab(listOf(names("A", 1), emptyList(), emptyList()))
        val game = Game(listOf(cong)).apply { textPages = mapOf("A 1" to 20) }
        game.run(reader(game, options = ItemReader.Options(text = true, details = false)))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(ItemReader.MAX_TEXT_PAGES, game.items.single().photos.size)
        assertTrue(game.notes.toString(), game.notes.any { it.contains("mô tả dài hơn") })
    }

    @Test
    fun opensTheShopFromTheLobbyAndChuanBi() {
        val game = Game(listOf(Tab(listOf(names("A", 1), emptyList(), emptyList())))).apply { place = 2 }
        game.run(reader(game))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(listOf("A 1"), game.items.map { it.name })
        assertTrue(game.notes.any { it.contains("Sảnh") } && game.notes.any { it.contains("Chuẩn bị") })
    }

    @Test
    fun findsAnItemAgainWhenTheListSlides() {
        val cong = Tab(listOf(names("A", 8), emptyList(), emptyList()))
        val game = Game(listOf(cong)).apply { slideAfter = setOf("A 2", "A 5") }
        game.run(reader(game))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(names("A", 8), game.items.map { it.name })
        assertTrue(game.taps.values.all { it == 1 })
    }

    @Test
    fun passesTabsAndSkipsTheWindowWhenAsked() {
        val tabs = List(6) { t -> Tab(listOf(names("T$t", 2), emptyList(), emptyList())) }
        val game = Game(tabs)
        game.run(reader(game, listOf(1, 3), ItemReader.Options(text = true, details = false)))
        assertTrue(game.outcome.toString(), game.outcome is ItemReader.Outcome.Done)
        assertEquals(listOf("T1 1", "T1 2", "T3 1", "T3 2"), game.items.map { it.name })
        assertEquals(listOf("phep-01", "phep-02", "toc-chay-01", "toc-chay-02"), game.kept)
        assertEquals(listOf(1, 3), game.tabsDone)
        assertEquals("4 món ở 2 tab", (game.outcome as ItemReader.Outcome.Done).summary)
    }
}
