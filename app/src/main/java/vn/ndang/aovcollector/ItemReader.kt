package vn.ndang.aovcollector

import kotlin.math.abs

/**
 * Photographs every item of the shop ("Trang bị", [ItemScreens]), tab by tab. The user's way (14/12/2026): on any
 * hero's Chuẩn bị, the ">" of the Trang bị row opens the shop; there each item of each tab is chosen. The right panel
 * then shows what it gives, and a long text scrolls inside the panel. "Chi tiết đồ" opens the item's build tree, with,
 * for an item of the first two columns, a row of the items it goes into, which scrolls sideways when long. In Phụ trợ the
 * third column depends on the middle item chosen: each middle item has its own set.
 *
 * For each item: the screen with its text (and, for a long text, the panel dragged up for the rest: one photo more each
 * time it moves), then the "Chi tiết đồ" window (and its row dragged sideways the same way), which is closed again.
 * Photos are named by tab and the item's number in it, cong-01, cong-01-mo-ta-2, cong-01-chi-tiet, cong-01-chi-tiet-2…
 *
 * The columns are walked one after the other, each from the top of the list down. The reader knows the items it has
 * done by their icons ([ItemScreens.Cell.same]), not by where they stand, so the list can be dragged freely; a column
 * is done when an empty place shows below its last item, or a drag moves nothing. After each middle item, a right
 * column showing items not yet done is walked at once, then the middle column goes on: so the right column is walked
 * with every middle item that brings its own set (Phụ trợ), and once only where it does not depend on it. A right
 * column not reached that way is walked at the end.
 *
 * The tabs already complete in this run ([done]) are passed by; a tab cut part way starts again from its top, and the
 * same names are written again. All screen access goes through [Screen], so unit tests run this exact logic on scripted
 * screens.
 */
class ItemReader(
    private val tabs: List<Int>,
    private val options: Options,
    private val screen: Screen,
    private val finish: (Outcome) -> Unit
) {
    /** [text]: drag a long text up for the rest of it; [details]: open "Chi tiết đồ" of every item. */
    class Options(val text: Boolean = true, val details: Boolean = true)

    /**
     * One item done: its tab ([ItemScreens.TABS] index), number in the tab, column (0 left), the middle item chosen when
     * it was taken (right column only), its name and lines as read, and its photos.
     */
    class Item(
        val tab: Int,
        val number: Int,
        val column: Int,
        val middle: Int?,
        val name: String,
        val lines: List<String>,
        val photos: List<String>
    )

    sealed class Outcome {
        class Done(val items: Int, val tabs: Int) : Outcome() {
            val summary get() = "$items món ở $tabs tab"
        }

        class Failed(val reason: String) : Outcome()
    }

    /** One screenshot; call [done] exactly once, with a name to keep it in the run or null to drop it. */
    interface Look {
        val page: ItemScreens.Page

        /** The lines read on the screen; empty unless asked for. */
        val words: List<GameScreens.Word>

        fun done(keep: String?)
    }

    enum class Text { NONE, PAGE }

    interface Screen {
        val alive: Boolean

        /** null when no screenshot could be taken. */
        fun look(text: Text, then: (Look?) -> Unit)

        fun tap(x: Double, y: Double, then: (Boolean) -> Unit)

        /** From one point to another; [fling] lets go at speed, else the finger rests before lifting so nothing slides on. */
        fun drag(x: Double, y: Double, toX: Double, toY: Double, fling: Boolean, then: (Boolean) -> Unit)

        fun later(ms: Long, then: () -> Unit)

        fun note(text: String) {}

        /** Each item as it is done, for the run's record. */
        fun item(item: Item) {}

        /** A tab done to its end. */
        fun tabDone(tab: Int) {}
    }

    companion object {
        /** Looks for the shop while it opens, this far apart; moves (lobby → Chuẩn bị → shop) before giving up. */
        const val PAGE_LOOKS = 8
        const val PAGE_WAIT_MS = 800L
        const val MAX_MOVES = 5
        const val LOBBY_WAIT_MS = 2500L
        const val PREPARATION_WAIT_MS = 1500L

        /** After a tap on a tab; taps on one tab before giving up. */
        const val TAB_WAIT_MS = 900L
        const val MAX_TAB_TAPS = 3

        /** After an item is tapped, its text takes this long; then looked at again if not yet shown. */
        const val ITEM_WAIT_MS = 700L
        const val ITEM_LOOKS = 3
        const val ITEM_RETRY_MS = 500L

        /** After a drag of the panel's text or of the window's row. */
        const val SCROLL_WAIT_MS = 600L

        /** Photos of one window's row before the reader goes on. */
        const val MAX_PAGES = 5

        /**
         * Photos of one item's text: the longest Vietnamese texts take four or five, the Indonesian ones up to nine and
         * more (Mother Earth: Spout, 20/12/2026); more and the reader notes it and goes on.
         */
        const val MAX_TEXT_PAGES = 14

        /** Drags in a row that leave the panel's text still before it is taken as ended: the game lets one pass at times. */
        const val TEXT_STILL_DRAGS = 2

        /** Flicks down that bring a long text back to its top, each one looked at. */
        const val BACK_FLICKS = 3

        /** After a tap on "Chi tiết đồ", until the window shows; after a tap on its cross. */
        const val WINDOW_WAIT_MS = 800L
        const val WINDOW_LOOKS = 3
        const val CLOSE_WAIT_MS = 600L

        /** After a drag of the list, then looks until two agree. */
        const val DRAG_WAIT_MS = 500L
        const val GRID_LOOKS = 4
        const val GRID_RETRY_MS = 450L

        /** Bounds for one tab. */
        const val MAX_ITEMS = 90
        const val MAX_DRAGS = 80

        /** Times one item is looked for again after the list moved under a touch, before it is passed by. */
        const val MAX_REFINDS = 3

        /** Where an icon counts as not moved after a drag. */
        private const val STILL = .015

        /** Items of the shop, about, for the photo count before a run: two photos each. */
        const val TYPICAL = 120

        /** Rough photos for [tabs] tabs: one per item, one more for its "Chi tiết đồ", a few more for long texts and rows. */
        fun photos(tabs: Int, options: Options = Options()): Int {
            val items = TYPICAL * tabs / ItemScreens.TABS.size
            return items + (if (options.details) items else 0) + (if (options.text) items / 4 else 0)
        }

        fun photo(tab: Int, number: Int) = "${ItemScreens.TABS[tab].slug}-%02d".format(number)

        /** Rough seconds an item takes, counted as the macro estimate counts steps (a tap .28, a look with words 1.0, without .5). */
        fun seconds(options: Options = Options()): Double {
            val item = .28 + ITEM_WAIT_MS / 1000.0 + 1.0
            // About a third of the items have a long text: a drag and a look per photo, one that finds it still, a flick back.
            val text = if (options.text) .3 * 4 * (.9 + SCROLL_WAIT_MS / 1000.0 + .5) else 0.0
            val window = if (options.details) .28 + WINDOW_WAIT_MS / 1000.0 + .5 + .28 + CLOSE_WAIT_MS / 1000.0 + .5 else 0.0
            return item + text + window + .3
        }
    }

    private var tabIndex = 0
    private var tab = 0
    private var over = false
    private var total = 0
    private var tabsDone = 0

    /** Per tab: the icons done in each column, the items counted, the drags made, the middle item last done. */
    private var seen = Array(3) { ArrayList<ItemScreens.Cell>() }
    private var number = 0
    private var drags = 0
    private var middle: Int? = null
    private var refinds = 0

    /** The name read for the item last done: the panel keeps it until another item is chosen. */
    private var lastName = ""

    /** The list as last seen standing still. */
    private var lastCells: List<ItemScreens.Cell>? = null

    fun start() = open(0, 0)

    private fun fail(reason: String) {
        if (over) return
        over = true
        finish(Outcome.Failed(reason))
    }

    private fun end() {
        if (over) return
        over = true
        finish(Outcome.Done(total, tabsDone))
    }

    private fun wait(ms: Long, then: () -> Unit) = screen.later(ms) { if (screen.alive && !over) then() }

    private fun tap(x: Double, y: Double, what: String, then: () -> Unit) = screen.tap(x, y) { ok ->
        if (!screen.alive || over) return@tap
        if (ok) then() else fail("Không chạm được $what")
    }

    private fun drag(x: Double, y: Double, toX: Double, toY: Double, fling: Boolean, what: String, then: () -> Unit) =
        screen.drag(x, y, toX, toY, fling) { ok ->
            if (!screen.alive || over) return@drag
            if (ok) then() else fail("Android không nhận cú kéo $what")
        }

    /** A look that hands on only while the run goes on; a look that cannot be taken is tried [tries] times. */
    private fun look(text: Text, tries: Int, retry: () -> Unit, then: (Look) -> Unit) = screen.look(text) { look ->
        if (!screen.alive || over) {
            look?.done(null)
            return@look
        }
        if (look == null) return@look if (tries > 0) wait(GRID_RETRY_MS) { retry() } else fail("Không chụp được màn hình")
        then(look)
    }

    /** A look after a drag: one that cannot be taken is taken again without dragging once more. */
    private fun lookAgain(tries: Int, then: (Look) -> Unit): Unit = look(Text.NONE, tries, { lookAgain(tries - 1, then) }, then)

    /**
     * From where the run stands to the shop: the lobby's Trang bị button opens Chuẩn bị, whose Trang bị row's ">"
     * opens the shop. An open "Chi tiết đồ" window is closed first.
     */
    private fun open(looks: Int, moves: Int) {
        if (moves > MAX_MOVES) return fail("Không vào được trang Trang bị; mở Chuẩn bị của một tướng rồi Tiếp tục")
        look(Text.PAGE, PAGE_LOOKS - looks, { open(looks + 1, moves) }) { look ->
            val page = look.page
            val words = look.words
            look.done(null)
            val button = ItemScreens.lobbyButton(words)
            when {
                page.window -> closeWindow(0) { open(0, moves + 1) }
                page.shop || ItemScreens.shopTitle(words) -> {
                    screen.note("Đang ở trang Trang bị")
                    nextTab()
                }
                ItemScreens.preparation(words) -> {
                    screen.note("Chuẩn bị: bấm > ở hàng Trang bị")
                    tap(ItemScreens.PREPARATION_X, ItemScreens.PREPARATION_Y, "nút > ở hàng Trang bị") {
                        wait(PREPARATION_WAIT_MS) { open(0, moves + 1) }
                    }
                }
                button != null -> {
                    screen.note("Sảnh: bấm Trang bị")
                    tap(button.x, button.y, "nút Trang bị ở sảnh") { wait(LOBBY_WAIT_MS) { open(0, moves + 1) } }
                }
                looks < PAGE_LOOKS -> wait(PAGE_WAIT_MS) { open(looks + 1, moves) }
                else -> {
                    screen.note("Chữ ở đáy màn hình: " + ItemScreens.bottomWords(words).ifBlank { "không đọc được chữ nào" })
                    fail("Không thấy trang Trang bị, Chuẩn bị hay sảnh; mở Chuẩn bị của một tướng rồi Tiếp tục")
                }
            }
        }
    }

    private fun nextTab() {
        if (tabIndex >= tabs.size) return end()
        tab = tabs[tabIndex++]
        seen = Array(3) { ArrayList() }
        number = 0
        drags = 0
        middle = null
        refinds = 0
        lastCells = null
        openTab(0)
    }

    private fun openTab(taps: Int) {
        val label = ItemScreens.TABS[tab].label
        if (taps >= MAX_TAB_TAPS) return fail("Không mở được tab $label sau $taps lần bấm")
        tap(ItemScreens.TAB_X, ItemScreens.tabY(tab), "tab $label") {
            wait(TAB_WAIT_MS) {
                look(Text.NONE, 1, { openTab(taps + 1) }) { look ->
                    val page = look.page
                    look.done(null)
                    when {
                        page.window -> closeWindow(0) { openTab(taps) }
                        page.tab == tab -> {
                            screen.note("Tab $label")
                            walk(0) { walk(1) { walk(2) { tabEnd() } } }
                        }
                        else -> openTab(taps + 1)
                    }
                }
            }
        }
    }

    private fun tabEnd() {
        tabsDone++
        screen.tabDone(tab)
        screen.note("Xong tab ${ItemScreens.TABS[tab].label}: $number món")
        nextTab()
    }

    /** Column [column] from the top of the list down, each item not done yet; then [then]. */
    private fun walk(column: Int, then: () -> Unit) {
        drag(ItemScreens.DRAG_X, .40, ItemScreens.DRAG_X, .95, true, "danh sách trang bị") {
            wait(250) {
                drag(ItemScreens.DRAG_X, .40, ItemScreens.DRAG_X, .95, true, "danh sách trang bị") {
                    wait(TAB_WAIT_MS) { scan(column, null, 0, null, then) }
                }
            }
        }
    }

    /**
     * The whole icons on screen once two looks agree, then the first one of [column] not done yet. None: the column is
     * done when it ended on screen (an empty place under its last item, or none of it in sight) or the drag just made
     * moved nothing; else the list is dragged up for more. [before]: the list before that drag.
     */
    private fun scan(column: Int, before: List<ItemScreens.Cell>?, looks: Int, last: List<ItemScreens.Cell>?, then: () -> Unit) {
        look(Text.NONE, GRID_LOOKS - looks, { scan(column, before, looks + 1, last, then) }) { look ->
            val page = look.page
            look.done(null)
            if (page.window) return@look closeWindow(0) { scan(column, before, looks, null, then) }
            if (page.tab != tab) return@look fail("Không còn ở tab ${ItemScreens.TABS[tab].label} của trang Trang bị")
            val cells = page.cells
            if (cells.isEmpty()) {
                return@look if (looks < GRID_LOOKS) {
                    wait(GRID_RETRY_MS) { scan(column, before, looks + 1, null, then) }
                } else {
                    fail("Không thấy danh sách trang bị ở tab ${ItemScreens.TABS[tab].label}")
                }
            }
            val settled = last != null && same(last, cells) && cells.all { it.loaded }
            if (!settled && looks < GRID_LOOKS) return@look wait(GRID_RETRY_MS) { scan(column, before, looks + 1, cells, then) }
            lastCells = cells
            val mine = cells.filter { it.column == column }
            val fresh = mine.filter { c -> seen[column].none { it.same(c) } }
            val moved = before == null || moved(before, cells)
            val filled = page.rows.indexOfLast { it.filled[column] }
            val ended = mine.isEmpty() || filled in 0 until page.rows.lastIndex
            when {
                fresh.isNotEmpty() -> visit(column, fresh.first(), then)
                ended || !moved -> then()
                else -> more(column, cells, then)
            }
        }
    }

    private fun same(a: List<ItemScreens.Cell>, b: List<ItemScreens.Cell>) =
        a.size == b.size && a.zip(b).all { (p, q) -> p.column == q.column && abs(p.top - q.top) < .01 && p.same(q) }

    /** Fewer than two in three of the icons now are the same icon at the same place as before. */
    private fun moved(before: List<ItemScreens.Cell>, now: List<ItemScreens.Cell>): Boolean {
        val still = now.count { c -> before.any { it.column == c.column && abs(it.top - c.top) <= STILL && it.same(c) } }
        return still * 3 < now.size * 2
    }

    /** The list up by [ItemScreens.DRAG_ROWS] rows, slowly, for the next items. */
    private fun more(column: Int, cells: List<ItemScreens.Cell>, then: () -> Unit) {
        if (++drags > MAX_DRAGS) {
            screen.note("Đã kéo danh sách $MAX_DRAGS lần ở tab ${ItemScreens.TABS[tab].label}; dừng tab này")
            return tabEnd()
        }
        val to = ItemScreens.DRAG_FROM - ItemScreens.DRAG_ROWS * ItemScreens.ROW_PITCH
        drag(ItemScreens.DRAG_X, ItemScreens.DRAG_FROM, ItemScreens.DRAG_X, to, false, "danh sách trang bị") {
            wait(DRAG_WAIT_MS) { scan(column, cells, 0, null, then) }
        }
    }

    private fun visit(column: Int, cell: ItemScreens.Cell, then: () -> Unit) {
        seen[column] += cell
        if (number >= MAX_ITEMS) {
            screen.note("Đã qua $MAX_ITEMS món ở tab ${ItemScreens.TABS[tab].label}; dừng tab này")
            return tabEnd()
        }
        touch(column, cell, number + 1, then)
    }

    private fun touch(column: Int, cell: ItemScreens.Cell, n: Int, then: () -> Unit) =
        tap(cell.x, cell.y, "món ${ItemScreens.TABS[tab].label} $n") {
            wait(ITEM_WAIT_MS) { chosen(column, cell, n, 0, then) }
        }

    /**
     * The touch on item [n] chose another one, or none: the list moved. The item is looked for again, a few times;
     * then it stays counted as done and the walk goes past it.
     */
    private fun refind(column: Int, n: Int, why: String, then: () -> Unit) {
        val label = ItemScreens.TABS[tab].label
        if (++refinds > MAX_REFINDS) {
            screen.note("Món $label $n: $why; đã tìm lại $MAX_REFINDS lần, bỏ qua món này")
            refinds = 0
            return scan(column, null, 0, null, then)
        }
        screen.note("Món $label $n: $why; tìm lại trên danh sách")
        // The item being done is always the last one counted in its column.
        if (seen[column].isNotEmpty()) seen[column].removeAt(seen[column].lastIndex)
        scan(column, null, 0, null, then)
    }

    /** Item [n] chosen: its own icon framed and the "Chi tiết đồ" button there. Then its text is kept. */
    private fun chosen(column: Int, cell: ItemScreens.Cell, n: Int, looks: Int, then: () -> Unit) {
        look(Text.PAGE, ITEM_LOOKS - looks, { chosen(column, cell, n, looks + 1, then) }) { look ->
            val page = look.page
            if (page.window) {
                look.done(null)
                return@look closeWindow(0) { chosen(column, cell, n, looks, then) }
            }
            if (page.tab != tab) {
                look.done(photo(tab, n) + "-roi-trang")
                return@look fail("Chọn món $n xong thì game rời tab ${ItemScreens.TABS[tab].label} (đã lưu ảnh màn hình)")
            }
            val framed = page.cells.filter { it.chosen }
            val ok = framed.any { it.same(cell) }
            if ((!ok || !page.details) && looks < ITEM_LOOKS - 1) {
                look.done(null)
                return@look wait(ITEM_RETRY_MS) { chosen(column, cell, n, looks + 1, then) }
            }
            if (framed.isNotEmpty() && !ok) {
                look.done(null)
                return@look refind(column, n, "chạm trúng món khác (danh sách vừa trôi)", then)
            }
            val name = ItemScreens.itemName(look.words)
            // The panel stays from the item before: without the frame, only a new name tells the touch took.
            if (!page.details || !ok && (name.isBlank() || name == lastName)) {
                look.done(null)
                return@look refind(column, n, "chưa chọn được món", then)
            }
            if (!ok) screen.note("Món ${ItemScreens.TABS[tab].label} $n: chưa thấy khung chọn nhưng tên đã đổi; vẫn chụp")
            refinds = 0
            number = n
            lastName = name
            lastCells = page.cells
            val base = photo(tab, n)
            val lines = ItemScreens.itemLines(look.words)
            look.done(base)
            val photos = arrayListOf(base)
            val record = { keep(Item(tab, n, column, if (column == 2) middle else null, name, lines, photos), column, then) }
            if (options.text &&
                page.textEnds
            ) {
                text(base, photos, 2, page.text, page.text) { details(base, photos, record) }
            } else {
                details(base, photos, record)
            }
        }
    }

    /**
     * The panel's text dragged up: a photo more each time it moves, until [TEXT_STILL_DRAGS] drags in a row no longer move
     * it (whatever the colour of its lowest line), at most [MAX_TEXT_PAGES]; then back to its top, the picture [top] it
     * had at first. The game lets a drag pass now and then: "Thương khung kiếm" lost its last 6 lines to one (19/12/2026).
     */
    private fun text(
        base: String,
        photos: MutableList<String>,
        page: Int,
        top: IntArray,
        before: IntArray,
        idle: Int = 0,
        then: () -> Unit
    ) {
        drag(
            ItemScreens.TEXT_DRAG_X,
            ItemScreens.TEXT_DRAG_FROM,
            ItemScreens.TEXT_DRAG_X,
            ItemScreens.TEXT_DRAG_TO,
            false,
            "mô tả trang bị"
        ) {
            wait(SCROLL_WAIT_MS) {
                lookAgain(1) { look ->
                    val now = look.page
                    if (!now.shop || ItemScreens.still(before, now.text)) {
                        look.done(null)
                        if (now.shop && idle + 1 < TEXT_STILL_DRAGS) return@lookAgain text(base, photos, page, top, before, idle + 1, then)
                        return@lookAgain if (page > 2) back(top, 1, then) else then()
                    }
                    if (idle > 0) screen.note("$base: game bỏ qua một lần kéo mô tả; kéo lại thì chữ chạy tiếp")
                    val name = "$base-mo-ta-$page"
                    look.done(name)
                    photos += name
                    if (page < MAX_TEXT_PAGES) return@lookAgain text(base, photos, page + 1, top, now.text, 0, then)
                    screen.note("$base: mô tả dài hơn $MAX_TEXT_PAGES ảnh; dừng kéo ở đây")
                    back(top, 1, then)
                }
            }
        }
    }

    /** The panel's text flicked back to its top, so the next item's first photo shows its start; flicked again if not. */
    private fun back(top: IntArray, flick: Int, then: () -> Unit) {
        drag(
            ItemScreens.TEXT_DRAG_X,
            ItemScreens.TEXT_DRAG_TO,
            ItemScreens.TEXT_DRAG_X,
            .95,
            true,
            "mô tả trang bị"
        ) {
            wait(SCROLL_WAIT_MS) {
                lookAgain(1) { look ->
                    val now = look.page
                    look.done(null)
                    when {
                        !now.shop || ItemScreens.still(top, now.text) -> then()
                        flick < BACK_FLICKS -> back(top, flick + 1, then)
                        else -> {
                            screen.note("Mô tả trang bị chưa về đầu sau $BACK_FLICKS lần vuốt; vẫn đi tiếp")
                            then()
                        }
                    }
                }
            }
        }
    }

    /** "Chi tiết đồ": the window kept, its row of later items dragged sideways when full, then closed. */
    private fun details(base: String, photos: MutableList<String>, then: () -> Unit) {
        if (!options.details) return then()
        tap(ItemScreens.DETAILS_X, ItemScreens.DETAILS_Y, "nút Chi tiết đồ") { wait(WINDOW_WAIT_MS) { window(base, photos, 0, then) } }
    }

    private fun window(base: String, photos: MutableList<String>, looks: Int, then: () -> Unit) {
        look(Text.NONE, WINDOW_LOOKS - looks, { window(base, photos, looks + 1, then) }) { look ->
            val page = look.page
            if (!page.window) {
                look.done(null)
                return@look when {
                    looks < WINDOW_LOOKS - 1 -> wait(ITEM_RETRY_MS) { window(base, photos, looks + 1, then) }
                    looks == WINDOW_LOOKS - 1 && page.details -> {
                        screen.note("$base: chưa thấy cửa sổ Chi tiết đồ; bấm lần nữa")
                        tap(ItemScreens.DETAILS_X, ItemScreens.DETAILS_Y, "nút Chi tiết đồ") {
                            wait(WINDOW_WAIT_MS) { window(base, photos, looks + 1, then) }
                        }
                    }
                    else -> {
                        screen.note("$base: bấm Chi tiết đồ mà không thấy cửa sổ; bỏ qua ảnh chi tiết")
                        then()
                    }
                }
            }
            val name = "$base-chi-tiet"
            look.done(name)
            photos += name
            if (page.builds >= ItemScreens.BUILDS_PLACES) builds(base, photos, 2, page.buildsRow, then) else closeWindow(0, then)
        }
    }

    private fun builds(base: String, photos: MutableList<String>, page: Int, before: IntArray, then: () -> Unit) {
        drag(
            ItemScreens.BUILDS_DRAG_FROM,
            ItemScreens.BUILDS_Y,
            ItemScreens.BUILDS_DRAG_TO,
            ItemScreens.BUILDS_Y,
            false,
            "hàng Cấu tạo trang bị"
        ) {
            wait(SCROLL_WAIT_MS) {
                look(Text.NONE, 1, { builds(base, photos, page, before, then) }) { look ->
                    val now = look.page
                    if (!now.window || ItemScreens.still(before, now.buildsRow)) {
                        look.done(null)
                        return@look closeWindow(0, then)
                    }
                    val name = "$base-chi-tiet-$page"
                    look.done(name)
                    photos += name
                    if (page < MAX_PAGES) builds(base, photos, page + 1, now.buildsRow, then) else closeWindow(0, then)
                }
            }
        }
    }

    /** The window's gold cross, until the shop shows again. */
    private fun closeWindow(tries: Int, then: () -> Unit) {
        if (tries >= 3) return fail("Không đóng được cửa sổ Chi tiết đồ")
        tap(ItemScreens.CLOSE_X, ItemScreens.CLOSE_Y, "nút đóng Chi tiết đồ") {
            wait(CLOSE_WAIT_MS) {
                look(Text.NONE, 1, { closeWindow(tries + 1, then) }) { look ->
                    val page = look.page
                    look.done(null)
                    if (page.window) closeWindow(tries + 1, then) else then()
                }
            }
        }
    }

    /**
     * Item done. After a middle item, a right column showing items not done yet is walked at once (its set follows the
     * middle item in Phụ trợ), then the middle column goes on from the top.
     */
    private fun keep(item: Item, column: Int, then: () -> Unit) {
        total++
        screen.item(item)
        screen.note(
            "Món ${ItemScreens.TABS[tab].label} ${item.number} (cột ${column + 1}): " +
                item.name.ifBlank { "(chưa đọc được tên)" } + " · ${item.photos.size} ảnh"
        )
        if (column != 1) return scan(column, null, 0, lastCells, then)
        middle = item.number
        look(Text.NONE, 1, { scan(1, null, 0, null, then) }) { look ->
            val page = look.page
            look.done(null)
            val right = page.cells.filter { it.column == 2 }
            if (page.shop && right.any { c -> seen[2].none { it.same(c) } }) {
                screen.note("Cột 3 có món chưa chụp sau món giữa ${item.number}; chụp cột 3")
                walk(2) { walk(1, then) }
            } else {
                scan(1, null, 0, null, then)
            }
        }
    }
}
