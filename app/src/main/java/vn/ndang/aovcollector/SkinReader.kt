package vn.ndang.aovcollector

import kotlin.math.abs

/**
 * Photographs every skin of the hero page in front, on its "Tr.phục" tab in the small-square view ([SkinScreens]).
 * The user's way (13/12/2026): open the skin tab, pick each skin in the grid, and when the skin has a strip of effect
 * icons at the bottom left, tap it so the list of its effects shows, then keep the screen. A skin without effects
 * has only the "Thêm vào d.sách" heart there, which must not be tapped (it would put the skin on the wish list). The
 * first picture is the hero's default look, with the hero's video at the bottom left: it is skipped. A skin whose
 * animation was downloaded plays it full screen when chosen, the page hidden until the screen is touched (user's
 * screenshot of 13/12/2026): the reader touches the top middle and looks again ([SkinScreens.video]).
 *
 * Each skin gives one photo, trang-phuc-01, trang-phuc-02…, numbered in the grid's order after the default: with
 * the effect list open when the skin has one, so the skin's name, price and art and its effects are on one screen.
 *
 * The reader knows the skins it has done by their pictures ([SkinScreens.Cell.same]), not by where they stand, so
 * the box is dragged up one row at a time and every whole picture not yet done is taken. A drag that moves nothing
 * ends the grid. A try of the step after a pause starts again from the top of the grid, and the same numbers are
 * written again. All screen access goes through [Screen], so unit tests run this exact logic on scripted screens.
 *
 * The game moves the box on its own at times (user's run of 13/12/2026: a drag that went a little too far, then
 * after a touch the box slid back down, and the next touches at the old places chose a skin already done). So every
 * picture is found on a fresh screenshot just before it is touched, and after the touch the framed picture must be
 * the one meant: another one framed means the box moved, and the picture is looked for again.
 *
 * Flowborn keeps its skins in a wardrobe of its own (user, 13/12/2026): its page is left alone, every form.
 */
class SkinReader(private val prefix: String, private val screen: Screen, private val finish: (Outcome) -> Unit) {
    /** One skin done: its number in the grid after the default, its name and effect lines as read, its photo. */
    class Skin(val number: Int, val name: String, val effects: List<String>, val strip: Boolean, val photo: String?)

    sealed class Outcome {
        /** [skipped]: why the hero's skins were left alone, when they were. */
        class Done(val skins: List<Skin>, val hero: String?, val skipped: String? = null) : Outcome() {
            val summary: String
                get() = skipped ?: "${skins.size} trang phục, ${skins.count { it.strip }} có dải hiệu ứng"
        }

        class Failed(val reason: String) : Outcome()
    }

    /** One screenshot; call [done] exactly once, with a name to keep it in the run or null to drop it. */
    interface Look {
        val page: SkinScreens.Page

        /** The lines read on the screen; empty unless asked for. */
        val words: List<GameScreens.Word>

        /** The effect list's lines, read closer; empty unless asked for. */
        val effects: List<GameScreens.Word> get() = emptyList()

        fun done(keep: String?)
    }

    enum class Text { NONE, PAGE, LIST }

    interface Screen {
        val alive: Boolean

        /** null when no screenshot could be taken. */
        fun look(text: Text, then: (Look?) -> Unit)

        fun tap(x: Double, y: Double, then: (Boolean) -> Unit)

        /** Up or down the grid's box; [fling] lets go at speed, else the finger rests before lifting so the box stops. */
        fun drag(x: Double, from: Double, to: Double, fling: Boolean, then: (Boolean) -> Unit)

        fun later(ms: Long, then: () -> Unit)

        fun note(text: String) {}

        /** The hero's name read on the page, before the first photo. */
        fun hero(name: String) {}

        /** Each skin as it is done, for the run's record. */
        fun skin(skin: Skin) {}
    }

    companion object {
        /** Looks for the hero page (or the grid) while it opens, this far apart. */
        const val PAGE_LOOKS = 8
        const val PAGE_WAIT_MS = 700L

        /** After a tap on a tab or the view button. */
        const val SWITCH_WAIT_MS = 1100L

        /** Taps on the "Tr.phục" tab and on the view button before the step gives up. */
        const val MAX_SWITCHES = 3

        /** Taps through a guide of the game over the hero page ([SkinScreens.guide]) before the step gives up. */
        const val MAX_GUIDE_TAPS = 6

        /** After a picture is tapped, the skin's name and art take this long; then looked at again if not yet shown. */
        const val SKIN_WAIT_MS = 1000L
        const val SKIN_LOOKS = 3
        const val SKIN_RETRY_MS = 600L

        /** After a tap on the strip, until the effect list shows. */
        const val LIST_WAIT_MS = 800L
        const val LIST_LOOKS = 3
        const val LIST_RETRY_MS = 500L

        /** After the tap that closes the effect list. */
        const val CLOSE_WAIT_MS = 600L

        /** After a touch on a skin animation playing full screen, until the page is back; touches for one skin. */
        const val VIDEO_WAIT_MS = 900L
        const val MAX_VIDEO_TAPS = 4

        /** After a drag of the grid, then looks until two agree. */
        const val DRAG_WAIT_MS = 500L
        const val GRID_LOOKS = 4
        const val GRID_RETRY_MS = 450L

        /** Bounds that keep a grid that never seems to end from running on; the box sliding back costs drags too. */
        const val MAX_SKINS = 90
        const val MAX_DRAGS = 120

        /** Times one skin's picture is looked for again after the box moved under a touch, before it is passed by. */
        const val MAX_REFINDS = 3

        /** Drags in a row that find no new picture before the hero is ended: a box that slid back is followed down. */
        const val MAX_IDLE_DRAGS = 30

        /** Where a picture counts as not moved after a drag. */
        private const val STILL = .015

        /** Skins a hero has besides the default, about, for the photo count before a run. */
        const val TYPICAL = 9

        fun photo(number: Int) = "trang-phuc-%02d".format(number)

        /**
         * Rough seconds for a hero of [skins] skins, [effects] of them with a strip, counted as the macro estimate
         * counts steps (a tap .28, a look with words 1.0, without .5).
         */
        fun seconds(skins: Int = 9, effects: Int = 6): Double {
            val skin = .28 + SKIN_WAIT_MS / 1000.0 + 1.0
            val list = .28 + LIST_WAIT_MS / 1000.0 + 1.0 + .28 + CLOSE_WAIT_MS / 1000.0 + .5
            val drag = .9 + DRAG_WAIT_MS / 1000.0 + 2 * .5
            return 4.0 + skins * skin + effects * list + (skins / 2 + 1) * drag
        }
    }

    private val seen = ArrayList<SkinScreens.Cell>()
    private val skins = ArrayList<Skin>()
    private var hero: String? = null
    private var drags = 0

    /** Drags since the last new picture was found. */
    private var idleDrags = 0
    private var lastName = ""
    private var over = false

    /** The grid as last seen standing still, to tell at one look whether it moved since. */
    private var lastCells: List<SkinScreens.Cell>? = null

    /** Looks for the skin being done again, after the box moved under a touch. */
    private var refinds = 0

    /** A drag went past a whole row and the box was dragged back once; set again after a drag that kept a row. */
    private var backed = false

    /** Touches on a full-screen animation since the last skin was done (or the page opened). */
    private var videoTaps = 0
    private var guideTaps = 0

    /**
     * The skin's picture or strip touched a second time: an animation that started just then takes the touch, and
     * the page comes back without the skin chosen or its list open.
     */
    private var cellAgain = false
    private var stripAgain = false

    /** Where the strip was touched to open the effect list: the same touch closes it. */
    private var stripX = SkinScreens.STRIP_TAP_X

    fun start() = open(0, 0, 0)

    private fun fail(reason: String) {
        if (over) return
        over = true
        finish(Outcome.Failed(reason))
    }

    private fun end(skipped: String? = null) {
        if (over) return
        over = true
        finish(Outcome.Done(skins.toList(), hero, skipped))
    }

    private fun wait(ms: Long, then: () -> Unit) = screen.later(ms) { if (screen.alive && !over) then() }

    private fun tap(x: Double, y: Double, what: String, then: () -> Unit) = screen.tap(x, y) { ok ->
        if (!screen.alive || over) return@tap
        if (ok) then() else fail("Không chạm được $what")
    }

    /** A skin animation playing full screen: one touch at the top middle brings the page back, then [then] looks again. */
    private fun dismiss(what: String, then: () -> Unit) {
        if (++videoTaps > MAX_VIDEO_TAPS) {
            return fail("Hoạt cảnh trang phục vẫn che màn hình sau $MAX_VIDEO_TAPS lần chạm ($what)")
        }
        screen.note("$what: hoạt cảnh đang chiếu toàn màn; chạm để hiện lại giao diện")
        tap(SkinScreens.VIDEO_TAP_X, SkinScreens.VIDEO_TAP_Y, "màn hoạt cảnh") { wait(VIDEO_WAIT_MS) { then() } }
    }

    /**
     * The hero page as it opens: on the "Tr.phục" tab in the small-square view, its effect list closed. Taps the tab
     * when "Chi tiết" is open and the view button when the large cards show, each at most [MAX_SWITCHES] times.
     */
    private fun open(looks: Int, tabs: Int, views: Int) {
        screen.look(Text.PAGE) { look ->
            if (!screen.alive || over) {
                look?.done(null)
                return@look
            }
            if (look == null) {
                return@look if (looks <
                    PAGE_LOOKS
                ) {
                    wait(PAGE_WAIT_MS) { open(looks + 1, tabs, views) }
                } else {
                    fail("Không chụp được màn hình")
                }
            }
            val page = look.page
            val words = look.words
            look.done(null)
            if (SkinScreens.guide(words)) {
                if (++guideTaps > MAX_GUIDE_TAPS) {
                    return@look fail("Bảng hướng dẫn của game vẫn che trang tướng sau $MAX_GUIDE_TAPS lần bấm; đóng bảng rồi Tiếp tục")
                }
                val button = SkinScreens.guideButton(words)
                val step = if (button == null) "sang trang sau" else "bấm Lanjut để đóng"
                screen.note("Bảng hướng dẫn của game: $step")
                return@look tap(button?.x ?: SkinScreens.GUIDE_NEXT_X, button?.y ?: SkinScreens.GUIDE_NEXT_Y, "bảng hướng dẫn") {
                    wait(SWITCH_WAIT_MS) { open(looks, tabs, views) }
                }
            }
            SkinScreens.ownWardrobe(words)?.let { name ->
                hero = name
                screen.hero(name)
                screen.note("$name có tủ đồ riêng; bỏ qua trang phục của tướng này")
                return@look end("$name có tủ đồ riêng, bỏ qua")
            }
            val tabWord = SkinScreens.skinsTab(words)
            when {
                SkinScreens.video(page, words) -> dismiss("Trang tướng") { open(looks, tabs, views) }
                page.tab == SkinScreens.Tab.SKINS && page.panel -> close(0) { open(looks, tabs, views) }
                page.tab == SkinScreens.Tab.SKINS && page.cells.isNotEmpty() -> {
                    videoTaps = 0
                    SkinScreens.heroName(words)?.let {
                        hero = it
                        screen.hero(it)
                    }
                    top()
                }
                page.tab == SkinScreens.Tab.SKINS && SkinScreens.cardView(words) -> if (views < MAX_SWITCHES) {
                    screen.note("Tr.phục đang ở chế độ thẻ lớn; bấm nút đổi sang ô vuông nhỏ")
                    tap(SkinScreens.VIEW_SWITCH_X, SkinScreens.VIEW_SWITCH_Y, "nút đổi chế độ xem") {
                        wait(SWITCH_WAIT_MS) { open(0, tabs, views + 1) }
                    }
                } else {
                    fail("Tr.phục vẫn ở chế độ thẻ lớn sau $views lần bấm nút đổi chế độ xem; đổi sang ô vuông nhỏ rồi tiếp tục")
                }
                page.tab == SkinScreens.Tab.SKINS -> if (looks < PAGE_LOOKS) {
                    wait(PAGE_WAIT_MS) { open(looks + 1, tabs, views) }
                } else {
                    fail("Tr.phục: không thấy lưới ô vuông trang phục")
                }
                // The hero page on "Chi tiết", told by its gold line, the tab's caption or the page's title.
                page.tab == SkinScreens.Tab.DETAILS || tabWord != null || SkinScreens.heroPage(words) -> if (tabs < MAX_SWITCHES) {
                    tap(tabWord?.x ?: SkinScreens.SKINS_TAB_X, tabWord?.y ?: SkinScreens.TAB_Y, "tab Tr.phục") {
                        wait(SWITCH_WAIT_MS) { open(0, tabs + 1, views) }
                    }
                } else {
                    fail("Không mở được tab Tr.phục sau $tabs lần bấm")
                }
                looks < PAGE_LOOKS -> wait(PAGE_WAIT_MS) { open(looks + 1, tabs, views) }
                else -> fail("Không thấy trang tướng có tab Tr.phục")
            }
        }
    }

    /** The grid back to its top, for a try after a pause that left it scrolled: two quick flicks down. */
    private fun top() {
        screen.drag(SkinScreens.DRAG_X, .36, .72, true) { first ->
            if (!screen.alive || over) return@drag
            wait(250) {
                screen.drag(SkinScreens.DRAG_X, .36, .72, true) { second ->
                    if (!screen.alive || over) return@drag
                    if (!first && !second) screen.note("Android không nhận cú vuốt về đầu lưới trang phục; đi tiếp từ chỗ đang thấy")
                    wait(SWITCH_WAIT_MS) { scan(null, 0, null) }
                }
            }
        }
    }

    /**
     * The whole pictures on screen once two looks agree (a drag just made, pictures loading; one look when they stand
     * where [last] had them), then the first one not done yet, in grid order. None new after a drag that moved
     * nothing: the grid is done. [before]: the grid before the drag just made, null after a skin.
     */
    private fun scan(before: List<SkinScreens.Cell>?, looks: Int, last: List<SkinScreens.Cell>?) {
        screen.look(Text.NONE) { look ->
            if (!screen.alive || over) {
                look?.done(null)
                return@look
            }
            val page = look?.page
            look?.done(null)
            if (page == null) {
                return@look if (looks <
                    GRID_LOOKS
                ) {
                    wait(GRID_RETRY_MS) { scan(before, looks + 1, last) }
                } else {
                    fail("Không chụp được màn hình")
                }
            }
            if (SkinScreens.video(page, emptyList())) return@look dismiss("Lưới trang phục") { scan(before, looks, null) }
            if (page.panel) return@look close(0) { scan(before, looks, null) }
            if (page.tab != SkinScreens.Tab.SKINS) return@look fail("Không còn ở tab Tr.phục của tướng")
            val cells = page.cells
            if (cells.isEmpty()) {
                return@look if (looks < GRID_LOOKS) {
                    wait(GRID_RETRY_MS) { scan(before, looks + 1, null) }
                } else {
                    fail("Không thấy lưới trang phục (${seen.size} ô đã xem)")
                }
            }
            val settled = last != null && same(last, cells) && cells.all { it.loaded }
            if (!settled && looks < GRID_LOOKS) return@look wait(GRID_RETRY_MS) { scan(before, looks + 1, cells) }
            if (!settled) screen.note("Lưới trang phục chưa đứng yên sau $GRID_LOOKS lần nhìn; vẫn đi tiếp")
            lastCells = cells
            val moved = before == null || moved(before, cells)
            val fresh = cells.filter { c -> seen.none { it.same(c) } }
            // A drag that left no picture of the screen before it went past a whole row, which then was never whole.
            val jumped = before != null && before.isNotEmpty() && moved && cells.none { c -> before.any { it.same(c) } }
            if (jumped && !backed && seen.isNotEmpty()) {
                backed = true
                screen.note("Lưới trang phục trôi quá một hàng; kéo lại xuống một hàng")
                return@look drag(cells, back = true)
            }
            if (before != null && !jumped) backed = false
            when {
                fresh.isNotEmpty() -> visit(fresh.first())
                !moved -> end()
                else -> drag(cells)
            }
        }
    }

    private fun same(a: List<SkinScreens.Cell>, b: List<SkinScreens.Cell>) =
        a.size == b.size && a.zip(b).all { (p, q) -> p.column == q.column && abs(p.top - q.top) < .01 && p.same(q) }

    /**
     * Whether the grid moved between [before] and [now]: fewer than two in three of the pictures now are the same
     * picture at the same place as before. Each picture is matched where it stands, so two skins that look alike, one
     * under the other, cannot make a box that stood still seem moved by a row.
     */
    private fun moved(before: List<SkinScreens.Cell>, now: List<SkinScreens.Cell>): Boolean {
        val still = now.count { c -> before.any { it.column == c.column && abs(it.top - c.top) <= STILL && it.same(c) } }
        return still * 3 < now.size * 2
    }

    /** The box one row up for the next pictures, or with [back] one row down again. */
    private fun drag(cells: List<SkinScreens.Cell>, back: Boolean = false) {
        if (++drags > MAX_DRAGS) {
            screen.note("Đã kéo lưới trang phục $MAX_DRAGS lần; dừng tướng này ở ${skins.size} trang phục")
            return end()
        }
        if (++idleDrags > MAX_IDLE_DRAGS) {
            screen.note("Kéo lưới $MAX_IDLE_DRAGS lần liền không thấy ô mới; dừng tướng này ở ${skins.size} trang phục")
            return end()
        }
        val from = SkinScreens.DRAG_FROM
        val (start, stop) = if (back) (from - SkinScreens.ROW_PITCH) to from else from to (from - SkinScreens.ROW_PITCH)
        screen.drag(SkinScreens.DRAG_X, start, stop, false) { ok ->
            if (!screen.alive || over) return@drag
            if (!ok) return@drag fail("Android không nhận cú kéo lưới trang phục")
            wait(DRAG_WAIT_MS) { scan(if (back) null else cells, 0, null) }
        }
    }

    /** The next pictures: from a fresh look of the grid, which may have moved since the last one. */
    private fun next() = scan(null, 0, lastCells)

    /** The picture [cell], found on the screenshot just taken, is touched; the first one of the grid is the default. */
    private fun visit(cell: SkinScreens.Cell) {
        val number = seen.size
        seen += cell
        idleDrags = 0
        if (number == 0) {
            screen.note("Trang phục: bỏ qua ô đầu (dáng mặc định của tướng)")
            return next()
        }
        if (number > MAX_SKINS) {
            screen.note("Đã qua $MAX_SKINS ô trang phục; dừng tướng này")
            return end()
        }
        videoTaps = 0
        cellAgain = false
        stripAgain = false
        touch(cell, number)
    }

    private fun touch(cell: SkinScreens.Cell, number: Int) = tap(cell.x, cell.y, "ô trang phục $number") {
        wait(SKIN_WAIT_MS) { skin(cell, number, 0) }
    }

    /**
     * The touch on skin [number] chose another picture, or none could be seen framed: the box moved. The skin is
     * looked for again from a fresh look of the grid, a few times, then passed by with a note.
     */
    private fun refind(number: Int, why: String) {
        if (++refinds > MAX_REFINDS) {
            screen.note("Trang phục $number: $why; đã tìm lại $MAX_REFINDS lần, bỏ qua ô này")
            refinds = 0
            return next()
        }
        screen.note("Trang phục $number: $why; tìm lại ô trên lưới")
        // The skin being done is always the last one counted.
        if (seen.isNotEmpty()) seen.removeAt(seen.lastIndex)
        scan(null, 0, null)
    }

    /**
     * The skin chosen: its own picture framed and a name read that is not the last skin's. Then either the strip is
     * tapped for the effect list, or the screen is kept as it is.
     */
    private fun skin(cell: SkinScreens.Cell, number: Int, looks: Int) {
        screen.look(Text.PAGE) { look ->
            if (!screen.alive || over) {
                look?.done(null)
                return@look
            }
            if (look == null) {
                return@look if (looks < SKIN_LOOKS - 1) {
                    wait(SKIN_RETRY_MS) { skin(cell, number, looks + 1) }
                } else {
                    fail("Không chụp được màn hình")
                }
            }
            val page = look.page
            if (SkinScreens.video(page, look.words)) {
                look.done(null)
                return@look dismiss("Trang phục $number") { skin(cell, number, looks) }
            }
            if (page.tab != SkinScreens.Tab.SKINS) {
                look.done(photo(number) + "-roi-trang")
                return@look fail("Chọn trang phục $number xong thì game rời tab Tr.phục (đã lưu ảnh màn hình)")
            }
            val name = SkinScreens.skinName(look.words)
            val framed = page.cells.firstOrNull { it.chosen }
            val chosen = framed != null && framed.same(cell)
            if ((!chosen || name.isBlank() || name == lastName) && looks < SKIN_LOOKS - 1) {
                look.done(null)
                return@look wait(SKIN_RETRY_MS) { skin(cell, number, looks + 1) }
            }
            if (framed != null && !chosen) {
                look.done(null)
                return@look refind(number, "chạm trúng ô khác (lưới vừa trôi)")
            }
            // No picture framed in sight but a new name: the skin is chosen and the box slid it out of sight.
            val named = name.isNotBlank() && name != lastName
            if (!chosen && !named && !cellAgain) {
                cellAgain = true
                look.done(null)
                val here = page.cells.firstOrNull { it.same(cell) }
                    ?: return@look refind(number, "ô vừa chạm không còn ở chỗ cũ")
                screen.note("Trang phục $number: ô vừa chạm chưa có khung chọn; chạm lại")
                return@look touch(here, number)
            }
            if (!chosen && !named) {
                look.done(null)
                return@look refind(number, "vẫn chưa chọn được ô")
            }
            if (!chosen) screen.note("Trang phục $number: chưa thấy khung chọn nhưng tên đã đổi; vẫn chụp")
            refinds = 0
            backed = false
            lastCells = page.cells
            val edge = SkinScreens.heartAtEdge(look.words)
            if (page.strip && edge) screen.note("Trang phục $number: thấy dải nhưng trái tim ở mép trái; không bấm")
            if (page.strip && !edge) {
                look.done(null)
                tap(page.stripX.also { stripX = it }, SkinScreens.STRIP_TAP_Y, "dải hiệu ứng của trang phục $number") {
                    wait(LIST_WAIT_MS) { effects(cell, number, name, 0) }
                }
            } else {
                look.done(photo(number))
                keep(Skin(number, name, emptyList(), false, photo(number)))
                next()
            }
        }
    }

    /** The effect list open: kept with the skin, then closed. Not showing after [LIST_LOOKS] looks: the screen is kept. */
    private fun effects(cell: SkinScreens.Cell, number: Int, name: String, looks: Int) {
        screen.look(Text.LIST) { look ->
            if (!screen.alive || over) {
                look?.done(null)
                return@look
            }
            if (look == null) {
                return@look if (looks < LIST_LOOKS - 1) {
                    wait(LIST_RETRY_MS) { effects(cell, number, name, looks + 1) }
                } else {
                    fail("Không chụp được màn hình")
                }
            }
            val page = look.page
            // The animation started late, over the strip: once the page is back, the skin is looked at again.
            if (SkinScreens.video(page, look.words)) {
                look.done(null)
                return@look dismiss("Trang phục $number") { skin(cell, number, 0) }
            }
            // A long list covers the tabs too; its lines, read, tell it when its edges do not show.
            if (page.panel || SkinScreens.listed(look.effects)) {
                val lines = SkinScreens.effects(look.effects.ifEmpty { look.words })
                look.done(photo(number))
                keep(Skin(number, name, lines, true, photo(number)))
                return@look close(0) { next() }
            }
            if (looks < LIST_LOOKS - 1) {
                look.done(null)
                return@look wait(LIST_RETRY_MS) { effects(cell, number, name, looks + 1) }
            }
            if (page.tab != SkinScreens.Tab.SKINS && !page.strip) {
                look.done(photo(number) + "-roi-trang")
                return@look fail("Bấm dải hiệu ứng của trang phục $number xong thì game rời tab Tr.phục (đã lưu ảnh màn hình)")
            }
            if (page.strip && !stripAgain && !SkinScreens.heartAtEdge(look.words)) {
                stripAgain = true
                look.done(null)
                screen.note("Trang phục $number: chưa thấy danh sách hiệu ứng; bấm dải lần nữa")
                return@look tap(page.stripX.also { stripX = it }, SkinScreens.STRIP_TAP_Y, "dải hiệu ứng của trang phục $number") {
                    wait(LIST_WAIT_MS) { effects(cell, number, name, 0) }
                }
            }
            screen.note("Trang phục $number: bấm dải hiệu ứng mà không thấy danh sách; chụp màn như đang thấy")
            look.done(photo(number))
            keep(Skin(number, name, emptyList(), true, photo(number)))
            next()
        }
    }

    /** Closes the effect list: a tap on the strip again, then on empty ground beside it. */
    private fun close(tries: Int, then: () -> Unit) {
        val (x, y) = if (tries == 0) stripX to SkinScreens.STRIP_TAP_Y else SkinScreens.OUTSIDE_X to SkinScreens.OUTSIDE_Y
        tap(x, y, "chỗ đóng danh sách hiệu ứng") { wait(CLOSE_WAIT_MS) { closed(tries, then) } }
    }

    /** Whether the effect list is closed; an animation over the page is touched away first, without a tap that could open the list again. */
    private fun closed(tries: Int, then: () -> Unit) {
        screen.look(Text.NONE) { look ->
            if (!screen.alive || over) {
                look?.done(null)
                return@look
            }
            val page = look?.page
            look?.done(null)
            // A list long enough to cover the tabs leaves the strip under it in sight.
            val open = page != null && (page.panel || page.tab == null && page.strip)
            when {
                page == null -> if (tries < 1) close(tries + 1, then) else fail("Không chụp được màn hình")
                SkinScreens.video(page, emptyList()) -> dismiss("Đóng danh sách hiệu ứng") { closed(tries, then) }
                open && tries < 1 -> close(tries + 1, then)
                open -> fail("Không đóng được danh sách hiệu ứng của trang phục")
                page.tab != SkinScreens.Tab.SKINS -> fail("Đóng danh sách hiệu ứng xong thì game rời tab Tr.phục")
                else -> then()
            }
        }
    }

    private fun keep(skin: Skin) {
        lastName = skin.name
        skins += skin
        screen.skin(skin)
        val what = if (skin.strip) "${skin.effects.size} dòng hiệu ứng" else "không có dải hiệu ứng"
        screen.note("Trang phục ${skin.number}: ${skin.name.ifBlank { "(chưa đọc được tên)" }} · $what")
    }
}
