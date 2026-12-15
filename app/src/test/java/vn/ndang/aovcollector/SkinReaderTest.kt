package vn.ndang.aovcollector

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinReaderTest {
    /** One skin of the fake hero: its name, whether it has the strip of effect icons, and the lines of its effect list. */
    private class Skin(
        val name: String,
        val strip: Boolean,
        val effects: List<String> = if (strip) listOf("Hiệu ứng chiêu 1 - $name") else emptyList()
    )

    /**
     * A hero page that answers taps and drags like the game: the grid shows two whole rows of two pictures, a drag up by
     * one row pitch moves it one row, a flick down goes to the top. Callbacks run from a queue, as on the phone.
     */
    private class Game(
        val skins: List<Skin>,
        var tab: SkinScreens.Tab = SkinScreens.Tab.SKINS,
        var cards: Boolean = false,
        var offset: Int = 0
    ) : SkinReader.Screen {
        var chosen = 0
        var panel = false
        var heartTaps = 0
        var stripTaps = 0
        var defaultTaps = 0
        var opensList = true
        var leaveOn = -1
        var falseStripOn = -1

        /**
         * The box moving on its own, as on the user's run of 13/12/2026: back to the top once the list of a skin in
         * [topAfterList] closes, one row down after a skin in [slideAfterTap] is chosen; drags in [overshoot] (counted
         * from 1) move it two rows.
         */
        var topAfterList = emptySet<Int>()
        var slideAfterTap = emptySet<Int>()
        var overshoot = emptySet<Int>()
        private var made = 0

        /** Skins whose effect list is long enough to cover the tabs, its edges not read: only its lines tell it. */
        var tall = emptySet<Int>()

        /** The hero's name under the skin's name. */
        var heroName = "Violet"

        /** Skins whose picture looks like another's (skin to its look-alike), [alikeBy] apart on average. */
        var alike = emptyMap<Int, Int>()
        var alikeBy = 0
        var drags = 0

        /** Skins whose animation plays full screen once chosen; [late] ones start it just as the strip is touched. */
        var animated = emptySet<Int>()
        var late = emptySet<Int>()
        var video = false
        var videoTaps = 0
        private var pending = false
        val kept = ArrayList<String>()
        val notes = ArrayList<String>()
        val done = ArrayList<SkinReader.Skin>()
        var hero: String? = null
        var outcome: SkinReader.Outcome? = null
        private val queue = ArrayDeque<() -> Unit>()

        val rows get() = (skins.size + 1) / 2
        val lastOffset get() = maxOf(0, rows - 2)

        override val alive get() = outcome == null

        fun run(reader: SkinReader) {
            reader.start()
            var steps = 0
            while (queue.isNotEmpty()) {
                queue.removeFirst()()
                check(++steps < 100_000) { "runs on" }
            }
        }

        private fun post(then: () -> Unit) {
            queue.addLast(then)
        }

        private fun top(k: Int) = 334.0 / 1080 + k * SkinScreens.ROW_PITCH

        private fun left(column: Int) = if (column == 0) 233.0 / 2400 else 402.0 / 2400

        private fun signature(i: Int): IntArray = alike[i]?.let { other ->
            signature(other).mapIndexed { n, v ->
                if (n % 2 ==
                    0
                ) {
                    (v + alikeBy).coerceAtMost(255)
                } else {
                    (v - alikeBy).coerceAtLeast(0)
                }
            }.toIntArray()
        } ?: java.util.Random(i.toLong()).let { r -> IntArray(192) { 20 + r.nextInt(216) } }

        private fun visible(): List<Pair<Int, SkinScreens.Cell>> {
            if (video || tab != SkinScreens.Tab.SKINS || cards || panel) return emptyList()
            val out = ArrayList<Pair<Int, SkinScreens.Cell>>()
            for (k in 0..1) {
                for (column in 0..1) {
                    val i = (offset + k) * 2 + column
                    if (i >= skins.size) continue
                    val t = top(k)
                    out +=
                        i to
                        SkinScreens.Cell(
                            column,
                            left(column),
                            t,
                            left(column) + 134.0 / 2400,
                            t + 136.0 / 1080,
                            signature(i),
                            true,
                            i == chosen
                        )
                }
            }
            return out
        }

        private fun word(text: String, x: Double, y: Double, w: Double = .06, h: Double = .03) = GameScreens.Word(
            text,
            x - w / 2,
            y - h / 2,
            x + w / 2,
            y + h / 2
        )

        private fun strip() = !video &&
            tab == SkinScreens.Tab.SKINS &&
            !cards &&
            !panel &&
            chosen > 0 &&
            (skins[chosen].strip || chosen == falseStripOn)

        override fun look(text: SkinReader.Text, then: (SkinReader.Look?) -> Unit) {
            if (video) {
                val look = object : SkinReader.Look {
                    override val page = SkinScreens.Page(null, emptyList(), false, false, true)
                    override val words = emptyList<GameScreens.Word>()

                    override fun done(keep: String?) {
                        if (keep != null) kept += "$keep (hoạt cảnh)"
                    }
                }
                return post { then(look) }
            }
            val covered = panel && chosen in tall
            val page = SkinScreens.Page(
                if (covered) null else tab,
                visible().map { it.second },
                strip() || covered,
                panel && !covered
            )
            val words = ArrayList<GameScreens.Word>()
            if (text != SkinReader.Text.NONE) {
                words += word("Tr.phục", .208, .246)
                if (tab == SkinScreens.Tab.SKINS) {
                    words += word(skins[chosen].name, .85, .25, .2)
                    words += word(heroName, .85, .33, .1, .05)
                    val withStrip = chosen > 0 && skins[chosen].strip
                    words += word("Thêm vào d.sách", if (withStrip) .222 else .105, .93, .08)
                    if (cards) words += word("Share", .10, .72)
                    if (panel) skins[chosen].effects.forEachIndexed { n, line -> words += word(line, .18, .30 + n * .05, .18) }
                }
            }
            val lines = if (text == SkinReader.Text.LIST && panel) {
                skins[chosen].effects.mapIndexed { n, line -> GameScreens.Word(line, .11, .30 + n * .05, .27, .33 + n * .05) }
            } else {
                emptyList()
            }
            val look = object : SkinReader.Look {
                override val page = page
                override val words = words
                override val effects = lines

                override fun done(keep: String?) {
                    if (keep != null) kept += keep
                }
            }
            post { then(look) }
        }

        override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
            fun near(px: Double, py: Double, r: Double = .02) = abs(x - px) < r && abs(y - py) < r
            when {
                // Any touch on the animation only brings the page back.
                video -> {
                    video = false
                    videoTaps++
                }
                // The animation starts just as the strip is touched, and takes the touch.
                pending && y > .86 && x < .30 -> {
                    pending = false
                    video = true
                }
                tab == SkinScreens.Tab.DETAILS && near(SkinScreens.SKINS_TAB_X, SkinScreens.TAB_Y) -> tab = SkinScreens.Tab.SKINS
                tab == SkinScreens.Tab.SKINS && near(SkinScreens.VIEW_SWITCH_X, SkinScreens.VIEW_SWITCH_Y) -> cards = !cards
                tab == SkinScreens.Tab.SKINS && y > .86 && x < .30 -> when {
                    panel -> {
                        panel = false
                        if (chosen in topAfterList) offset = 0
                    }
                    strip() -> {
                        stripTaps++
                        if (chosen == leaveOn) {
                            tab = SkinScreens.Tab.DETAILS
                        } else if (opensList && skins[chosen].strip) {
                            panel = true
                        }
                    }
                    chosen == 0 -> defaultTaps++
                    else -> heartTaps++
                }
                panel && near(SkinScreens.OUTSIDE_X, SkinScreens.OUTSIDE_Y, .05) -> {
                    panel = false
                    if (chosen in topAfterList) offset = 0
                }
                else -> visible().firstOrNull { (_, c) -> x in c.left..c.right && y in c.top..c.bottom }?.let { (i, _) ->
                    if (i == 0) defaultTaps++
                    if (i != chosen) {
                        video = i in animated
                        pending = i in late
                    }
                    chosen = i
                    if (i in slideAfterTap) offset = maxOf(0, offset - 1)
                }
            }
            post { then(true) }
        }

        override fun drag(x: Double, from: Double, to: Double, fling: Boolean, then: (Boolean) -> Unit) {
            if (!fling) drags++
            if (!video && !panel && tab == SkinScreens.Tab.SKINS && !cards) {
                if (to > from) {
                    offset = if (fling) 0 else maxOf(0, offset - 1)
                } else if (abs(from - to - SkinScreens.ROW_PITCH) < .01) {
                    offset = minOf(lastOffset, offset + if (++made in overshoot) 2 else 1)
                }
            }
            post { then(true) }
        }

        override fun later(ms: Long, then: () -> Unit) = post(then)

        override fun note(text: String) {
            notes += text
        }

        override fun hero(name: String) {
            hero = name
        }

        override fun skin(skin: SkinReader.Skin) {
            done += skin
        }

        fun reader() = SkinReader("hero-001", this) { outcome = it }
    }

    private fun skins(n: Int, strips: (Int) -> Boolean = { it % 3 != 0 }) = List(n) { i ->
        if (i ==
            0
        ) {
            Skin("Violet", false)
        } else {
            Skin("Trang phục $i", strips(i))
        }
    }

    @Test fun takesEverySkinButTheDefaultOnce() {
        val game = Game(skins(9))
        game.run(game.reader())
        val done = game.outcome as SkinReader.Outcome.Done
        assertEquals((1..8).map { SkinReader.photo(it) }, game.kept)
        assertEquals((1..8).map { "Trang phục $it" }, done.skins.map { it.name })
        assertEquals((1..8).toList(), done.skins.map { it.number })
        assertEquals("Violet", done.hero)
        assertEquals(0, game.defaultTaps)
        assertEquals(0, game.heartTaps)
        assertFalse(game.panel)
    }

    @Test fun opensTheEffectListOnlyWhereTheStripIs() {
        val game = Game(skins(9))
        game.run(game.reader())
        val done = (game.outcome as SkinReader.Outcome.Done).skins
        assertEquals((1..8).map { it % 3 != 0 }, done.map { it.strip })
        assertEquals(done.count { it.strip }, game.stripTaps)
        for (skin in done) {
            assertEquals(skin.name, if (skin.strip) listOf("Hiệu ứng chiêu 1 - ${skin.name}") else emptyList<String>(), skin.effects)
        }
    }

    @Test fun oddCountAndLongGrids() {
        for (n in listOf(1, 2, 3, 4, 5, 7, 12, 31)) {
            val game = Game(skins(n))
            game.run(game.reader())
            val done = game.outcome as? SkinReader.Outcome.Done
            assertNotNull("$n: ${game.outcome}", done)
            assertEquals("$n", (1 until n).map { SkinReader.photo(it) }, game.kept)
            assertEquals("$n", 0, game.heartTaps + game.defaultTaps)
        }
    }

    @Test fun goesBackToTheTopWhenTheGridWasScrolled() {
        val game = Game(skins(12), offset = 3)
        game.run(game.reader())
        assertEquals((1..11).map { SkinReader.photo(it) }, game.kept)
        assertEquals(0, game.defaultTaps)
    }

    @Test fun opensTheSkinTabAndTheSmallSquares() {
        val game = Game(skins(5), tab = SkinScreens.Tab.DETAILS, cards = true)
        game.run(game.reader())
        assertTrue(game.notes.any { it.contains("thẻ lớn") })
        assertEquals((1..4).map { SkinReader.photo(it) }, game.kept)
    }

    @Test fun neverTapsTheHeartEvenWhenTheStripSeemsThere() {
        val game = Game(skins(6) { false })
        game.falseStripOn = 3
        game.run(game.reader())
        assertEquals(0, game.heartTaps)
        assertEquals(0, game.stripTaps)
        assertTrue(game.notes.any { it.contains("mép trái") })
        assertEquals((1..5).map { SkinReader.photo(it) }, game.kept)
    }

    @Test fun keepsTheScreenWhenTheListDoesNotOpen() {
        val game = Game(skins(4) { true })
        game.opensList = false
        game.run(game.reader())
        val done = (game.outcome as SkinReader.Outcome.Done).skins
        assertEquals(3, done.size)
        assertTrue(done.all { it.strip && it.effects.isEmpty() })
        assertTrue(game.notes.any { it.contains("không thấy danh sách") })
    }

    @Test fun stopsWhenTheGameLeavesTheTab() {
        val game = Game(skins(6) { true })
        game.leaveOn = 2
        game.run(game.reader())
        val failed = game.outcome as SkinReader.Outcome.Failed
        assertTrue(failed.reason, failed.reason.contains("rời tab"))
        assertEquals(listOf(SkinReader.photo(1), SkinReader.photo(2) + "-roi-trang"), game.kept)
    }

    @Test fun touchesAwayASkinAnimationPlayingFullScreen() {
        val game = Game(skins(9))
        // 2 and 5 have effects, 3 has none; 7 starts its animation as its strip is touched.
        game.animated = setOf(2, 3, 5)
        game.late = setOf(7)
        game.run(game.reader())
        val done = (game.outcome as SkinReader.Outcome.Done).skins
        assertEquals((1..8).map { SkinReader.photo(it) }, game.kept)
        assertEquals((1..8).map { "Trang phục $it" }, done.map { it.name })
        assertEquals(4, game.videoTaps)
        // Every skin with a strip still has its list read, 7 too.
        assertTrue(done.filter { it.strip }.all { it.effects.size == 1 })
        assertEquals(0, game.heartTaps + game.defaultTaps)
        assertTrue(game.notes.any { it.contains("hoạt cảnh") })
    }

    @Test fun anAnimationAlreadyPlayingWhenThePageOpens() {
        val game = Game(skins(4))
        game.video = true
        game.run(game.reader())
        assertEquals((1..3).map { SkinReader.photo(it) }, game.kept)
        assertEquals(1, game.videoTaps)
    }

    @Test fun findsEachPictureAgainWhenTheBoxSlidesBack() {
        val game = Game(skins(17))
        // As Natalya's run: the box back at the top once 5's list closed, one row down after 9 and 12 were chosen.
        game.topAfterList = setOf(5)
        game.slideAfterTap = setOf(9, 12)
        game.run(game.reader())
        val done = (game.outcome as SkinReader.Outcome.Done).skins
        assertEquals((1..16).map { SkinReader.photo(it) }, game.kept)
        assertEquals((1..16).map { "Trang phục $it" }, done.map { it.name })
        assertEquals(0, game.heartTaps + game.defaultTaps)
    }

    @Test fun aTouchThatChoseAnotherPictureIsMadeAgain() {
        val game = Game(skins(9))
        // 3 slides the box down as it is chosen: had the box slid before the touch, the touch would choose 1.
        game.slideAfterTap = setOf(2, 3)
        game.topAfterList = setOf(4)
        game.run(game.reader())
        assertEquals((1..8).map { "Trang phục $it" }, (game.outcome as SkinReader.Outcome.Done).skins.map { it.name })
        assertEquals(game.kept.distinct(), game.kept)
    }

    @Test fun aDragPastAWholeRowIsTakenBack() {
        val game = Game(skins(15))
        game.overshoot = setOf(1, 3)
        game.run(game.reader())
        assertEquals((1..14).map { "Trang phục $it" }, (game.outcome as SkinReader.Outcome.Done).skins.map { it.name })
        assertTrue(game.notes.any { it.contains("trôi quá một hàng") })
    }

    @Test fun aListThatCoversTheTabsIsToldByItsLines() {
        // Nine lines, as Tel'Annas Thứ nguyên vệ thần: the list reaches over the tabs.
        val long = List(9) { "Vệ thần hiện thứ nguyên ${it + 1}" }
        val game = Game(skins(6) { true }.mapIndexed { i, skin -> if (i == 2 || i == 4) Skin(skin.name, true, long) else skin })
        game.tall = setOf(2, 4)
        game.run(game.reader())
        val done = (game.outcome as SkinReader.Outcome.Done).skins
        assertEquals((1..5).map { SkinReader.photo(it) }, game.kept)
        assertEquals(listOf(1, 9, 1, 9, 1), done.map { it.effects.size })
        assertFalse(game.panel)
    }

    @Test fun leavesFlowbornAlone() {
        val game = Game(skins(6))
        game.heroName = "Flowborn"
        game.run(game.reader())
        val done = game.outcome as SkinReader.Outcome.Done
        assertTrue(done.skins.isEmpty())
        assertEquals("Flowborn", done.hero)
        assertTrue(done.summary, done.summary.contains("tủ đồ riêng"))
        assertTrue(game.kept.isEmpty())
        assertEquals(0, game.defaultTaps + game.heartTaps + game.stripTaps)
    }

    @Test fun twoSkinsThatLookAlikeOneUnderTheOtherAreBothTaken() {
        // As Mina's two red-haired skins: 10 apart, under the old bound of 14, over the new one of 8.
        val game = Game(skins(6))
        game.alike = mapOf(5 to 3)
        game.alikeBy = 10
        game.run(game.reader())
        assertEquals((1..5).map { "Trang phục $it" }, (game.outcome as SkinReader.Outcome.Done).skins.map { it.name })
        assertTrue("${game.drags}", game.drags <= 3)
    }

    @Test fun aBoxThatStandsStillEndsTheGridEvenWithLookAlikes() {
        // Two skins that read as one: the second is not taken, but the end of the grid is still seen at once.
        val game = Game(skins(6))
        game.alike = mapOf(5 to 3)
        game.alikeBy = 3
        game.run(game.reader())
        assertEquals((1..4).map { "Trang phục $it" }, (game.outcome as SkinReader.Outcome.Done).skins.map { it.name })
        assertTrue("${game.drags}", game.drags <= 3)
    }

    @Test fun roughSeconds() {
        assertTrue(SkinReader.seconds() in 20.0..60.0)
    }
}
