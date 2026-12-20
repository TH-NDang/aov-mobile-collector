package vn.ndang.aovcollector

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The item shop ("Trang bị") opened from Chuẩn bị with the ">" of its Trang bị row, on the 2400x1080 landscape layout,
 * read from screenshot pixels. Measured on the user's screenshots of 14/12/2026: Marja's Chuẩn bị, the Công tab with
 * nothing chosen and with Thương Longinus chosen, the Phụ trợ tab with each of its two middle items chosen, and the
 * "Chi tiết đồ" window of Thương Longinus, Vương miện Hecate and Dao găm.
 *
 * - The six tabs (Công, Phép, Thủ, Tốc chạy, Đi rừng, Phụ trợ) are a list on the left; the open one has a light bar on
 *   its right edge.
 * - The items stand in three columns of square icons, each with a thin frame, the cheapest on the left. The three
 *   columns scroll up and down together. The chosen item has a cream frame.
 * - The right panel shows the chosen item's name and what it gives; a long text scrolls inside the panel. Under it,
 *   the "Chi tiết đồ" button. With nothing chosen the panel says "Hãy chọn 1 trang bị" and has no button.
 * - "Chi tiết đồ" opens a window with the item's build tree, its text again, and for an item of the first two columns a
 *   row "Cấu tạo trang bị" of the items it goes into, which scrolls sideways when it holds more than seven. The window
 *   closes with the gold cross at its top right.
 * - In Phụ trợ the third column depends on the middle item chosen: each middle item has its own set.
 *
 * Choosing an item does not change the hero's build: that takes a tap on a slot's swap button at the top, or the ✓.
 * Neither is ever touched, nor "Hệ thống đề xuất".
 */
object ItemScreens {
    class Tab(val slug: String, val label: String)

    /** The shop's tabs, top to bottom. [Tab.slug] names the tab's folder and photos. */
    val TABS = listOf(
        Tab("cong", "Công"),
        Tab("phep", "Phép"),
        Tab("thu", "Thủ"),
        Tab("toc-chay", "Tốc chạy"),
        Tab("di-rung", "Đi rừng"),
        Tab("phu-tro", "Phụ trợ")
    )

    /** The tab list: where to touch each tab. */
    const val TAB_X = .092
    private const val TAB_TOP = 374.0 / 1080
    private const val TAB_PITCH = 108.0 / 1080

    fun tabY(i: Int) = TAB_TOP + i * TAB_PITCH

    /** The open tab's light bar, at the right edge of the list, this far up and down from the tab's middle. */
    private const val BAR_LEFT = 495.0 / 2400
    private const val BAR_RIGHT = 501.0 / 2400
    private const val BAR_HALF = 30.0 / 1080

    /** The three columns: outer left edges of the icons' frames, the icons' size, and one row to the next. */
    private val COLUMN_LEFT = doubleArrayOf(682.0 / 2400, 1047.0 / 2400, 1413.0 / 2400)
    private const val CELL_WIDTH = 118.0 / 2400
    private const val CELL_HEIGHT = 118.0 / 1080
    const val ROW_PITCH = 155.25 / 1080

    /** The list starts under the band of the hero's build: an icon is whole from here down to the screen's bottom. */
    private const val LIST_TOP = 322.0 / 1080

    /** Where the list is dragged: between the middle column's names and the right column's icons. */
    const val DRAG_X = 1390.0 / 2400

    /** A drag of the list starts here, low in the list, and goes up at most this many rows (five show). */
    const val DRAG_FROM = .90
    const val DRAG_ROWS = 3

    /** An icon counts when its frame shows on this share of its sides; an empty place reads about 0. */
    private const val CELL = .55

    /** The frame against the background just outside it: this much lighter. */
    private const val FRAME_STEP = 8

    /** Two icons are one item when their [Cell.signature]s differ less than this; two items read 27 and more apart. */
    private const val SAME = 12

    /** An icon still loading is flat: its blocks' brightness spreads less than this. */
    private const val TEXTURE = 6.0

    private const val GRID = 8

    /** The icon's blocks are read this far in from its frame's outer edge, past the chosen one's cream frame. */
    private const val INSET = 14

    /** Heights the blocks are also read at, pixels of 1080: a row's top is found to a few pixels only. */
    private val SHIFTS = intArrayOf(-6, -3, 3, 6)

    /** The "Chi tiết đồ" button under the right panel, and where to touch it. */
    const val DETAILS_X = 2072.0 / 2400
    const val DETAILS_Y = 1020.0 / 1080
    private const val BUTTON_LEFT = 1950.0 / 2400
    private const val BUTTON_RIGHT = 2195.0 / 2400
    private const val BUTTON_TOP = 995.0 / 1080
    private const val BUTTON_BOTTOM = 1045.0 / 1080

    /** The item's text in the right panel, under its name; the text scrolls there when it is long. */
    private const val TEXT_LEFT = 1900.0 / 2400
    private const val TEXT_RIGHT = 2245.0 / 2400
    private const val TEXT_TOP = 425.0 / 1080
    private const val TEXT_BOTTOM = 955.0 / 1080

    /**
     * The text's lowest lines: text here may go on below, and the panel is dragged to see. Near three lines, so a gap
     * between two paragraphs at the bottom does not hide text that goes on.
     */
    private const val TEXT_END_TOP = 840.0 / 1080

    /**
     * A letter stands this much brighter than the ground of its row, whatever its colour: pale lilac, grey or coloured
     * text all count (pale letters rise 70 to 90, a dim grey one 20 to 40; the bare ground varies by 10 at most).
     */
    private const val LETTER_RISE = 16

    /** Letters to find in those lines: a short word of grey text gives more than a hundred. */
    private const val END_LETTERS = 30

    /** Where the panel's text is dragged up. */
    const val TEXT_DRAG_X = 2070.0 / 2400
    const val TEXT_DRAG_FROM = .82
    const val TEXT_DRAG_TO = .47

    /** The "Chi tiết đồ" window's gold cross: where to touch it, and the box it is drawn in. */
    const val CLOSE_X = 2000.0 / 2400
    const val CLOSE_Y = 116.0 / 1080
    private const val CROSS_LEFT = 1975.0 / 2400
    private const val CROSS_RIGHT = 2025.0 / 2400
    private const val CROSS_TOP = 92.0 / 1080
    private const val CROSS_BOTTOM = 140.0 / 1080

    /** The cross is drawn on about a sixth of its box (.164 on all three windows). */
    private const val CROSS_SHARE = .08

    /** "Cấu tạo trang bị": up to seven icons in a row at the window's top, this far apart. */
    private const val BUILDS_LEFT = 521.0 / 2400
    private const val BUILDS_PITCH = 163.0 / 2400
    private const val BUILDS_WIDTH = 129.0 / 2400
    private const val BUILDS_TOP = 177.0 / 1080
    private const val BUILDS_HEIGHT = 127.0 / 1080
    const val BUILDS_PLACES = 7

    /** The row's icons against its plain ground: an icon spreads in brightness (33 and more), the ground not at all. */
    private const val BUILDS_TEXTURE = 12.0

    /** Where the row is dragged sideways to see the items past the seventh. */
    const val BUILDS_Y = 240.0 / 1080
    const val BUILDS_DRAG_FROM = .62
    const val BUILDS_DRAG_TO = .26

    /** Chuẩn bị: the ">" at the right end of its Trang bị row. */
    const val PREPARATION_X = .925
    const val PREPARATION_Y = .2444

    /**
     * One icon of the list, as screen fractions. [signature] is its middle in [GRID]x[GRID] blocks of average colour,
     * inside its frame: the same item gives the same blocks wherever the list is scrolled, so the reader knows the
     * items it has done without reading their names. [shifted]: the same blocks read a few pixels higher and lower.
     */
    class Cell(
        val column: Int,
        val left: Double,
        val top: Double,
        val right: Double,
        val bottom: Double,
        val signature: IntArray,
        val loaded: Boolean,
        val chosen: Boolean,
        val shifted: List<IntArray> = emptyList()
    ) {
        val x get() = (left + right) / 2
        val y get() = (top + bottom) / 2

        fun distanceTo(other: Cell) = (shifted + listOf(signature)).minOf { distance(it, other.signature) }

        fun same(other: Cell) = distanceTo(other) < SAME

        override fun toString() = "cột ${column + 1} ở ${(y * 100).roundToInt()}%"
    }

    /** One whole row of the list: its top and which columns have an icon there; an empty place ends its column. */
    class Row(val top: Double, val filled: BooleanArray)

    /**
     * What one screenshot shows. [tab]: the shop's open tab (an index of [TABS]), null when the shop is not in front or
     * a window covers it. [details]: the "Chi tiết đồ" button, an item chosen. [window]: the "Chi tiết đồ" window open;
     * [builds] icons in its "Cấu tạo trang bị" row. [text] and [buildsRow]: coarse pictures of the panel's text and of
     * that row, to tell whether a drag moved them. [textEnds]: the panel's text reaches its lowest line.
     */
    class Page(
        val tab: Int?,
        val cells: List<Cell>,
        val rows: List<Row>,
        val details: Boolean,
        val window: Boolean,
        val builds: Int,
        val text: IntArray,
        val textEnds: Boolean,
        val buildsRow: IntArray
    ) {
        val shop get() = tab != null && !window
    }

    fun distance(a: IntArray, b: IntArray): Int {
        if (a.size != b.size || a.isEmpty()) return Int.MAX_VALUE
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return (sum / a.size).toInt()
    }

    /** Coarse pictures this close are the same: the panel's text or the builds row did not move. */
    fun still(a: IntArray, b: IntArray) = distance(a, b) <= 3

    fun read(width: Int, height: Int, rows: (Int, IntArray) -> Unit): Page {
        val image = Rows(width, height, rows)
        val window = window(image)
        val tab = if (window) null else tab(image)
        val list = if (tab == null) null else cells(image)
        val builds = if (window) builds(image) else 0
        return Page(
            tab,
            list?.first ?: emptyList(),
            list?.second ?: emptyList(),
            !window && button(image),
            window,
            builds,
            if (window) IntArray(0) else picture(image, TEXT_LEFT, TEXT_TOP, TEXT_RIGHT, TEXT_BOTTOM, 6, 16),
            !window && textEnds(image),
            if (window) {
                picture(
                    image,
                    BUILDS_LEFT,
                    BUILDS_TOP,
                    BUILDS_LEFT + 6 * BUILDS_PITCH + BUILDS_WIDTH,
                    BUILDS_TOP + BUILDS_HEIGHT,
                    28,
                    4
                )
            } else {
                IntArray(0)
            }
        )
    }

    /** Rows of the screenshot, each read once. */
    private class Rows(val width: Int, val height: Int, private val source: (Int, IntArray) -> Unit) {
        private val cache = HashMap<Int, IntArray>()

        fun row(y: Int): IntArray = cache.getOrPut(y.coerceIn(0, height - 1)) {
            IntArray(width).also { source(y.coerceIn(0, height - 1), it) }
        }

        fun px(x: Int, y: Int) = row(y)[x.coerceIn(0, width - 1)]

        fun x(f: Double) = (f * width).roundToInt()

        fun y(f: Double) = (f * height).roundToInt()

        val sx get() = width / 2400.0
        val sy get() = height / 1080.0
    }

    private fun r(p: Int) = p shr 16 and 255

    private fun g(p: Int) = p shr 8 and 255

    private fun b(p: Int) = p and 255

    private fun luma(p: Int) = (299 * r(p) + 587 * g(p) + 114 * b(p)) / 1000

    private fun cream(p: Int) = r(p) > 200 && g(p) > 190 && b(p) > 150

    /** The list's navy ground: blue well above red and green. */
    private fun ground(p: Int) = b(p) - r(p) >= 35 && b(p) - g(p) >= 30 && b(p) in 80..200

    private fun gold(p: Int) = r(p) > 200 && g(p) > 140 && b(p) < 180 && r(p) - b(p) > 60

    /** The open tab: the one whose bar is lit while the places beside the bar and the other tabs' bars are not. */
    private fun tab(image: Rows): Int? {
        val lit = TABS.indices.filter { i ->
            val mid = image.y(tabY(i))
            val half = image.y(BAR_HALF)
            var on = 0
            var beside = 0
            var all = 0
            for (y in mid - half..mid + half step 2) {
                all++
                val row = image.row(y)
                if ((image.x(BAR_LEFT)..image.x(BAR_RIGHT)).any { cream(row[it]) }) on++
                if (cream(row[image.x(BAR_LEFT) - (10 * image.sx).roundToInt()]) ||
                    cream(row[image.x(BAR_RIGHT) + (10 * image.sx).roundToInt()])
                ) {
                    beside++
                }
            }
            all > 0 && on >= all * .7 && beside < all * .3
        }
        return lit.singleOrNull()
    }

    /**
     * How surely an icon of [column] with the outer edge of its frame at [top] (pixels) is there: the share of its four
     * sides where the ground just outside is the list's navy and the frame on the edge is lighter than it.
     */
    private fun frame(image: Rows, column: Int, top: Int): Double {
        val l = image.x(COLUMN_LEFT[column])
        val r = l + image.x(CELL_WIDTH)
        val bottom = top + image.y(CELL_HEIGHT)
        val outX = maxOf(3, (4 * image.sx).roundToInt())
        val outY = maxOf(3, (4 * image.sy).roundToInt())
        val inX = maxOf(1, (1 * image.sx).roundToInt())
        val inY = maxOf(1, (1 * image.sy).roundToInt())
        val margin = maxOf(6, (8 * image.sy).roundToInt())
        val step = maxOf(2, (3 * image.sy).roundToInt())

        fun hit(outside: Int, edge: Int) = ground(outside) && luma(edge) >= luma(outside) + FRAME_STEP
        var left = 0
        var right = 0
        var sides = 0
        for (y in top + margin until bottom - margin step step) {
            val row = image.row(y)
            sides++
            if (hit(row[(l - outX).coerceAtLeast(0)], row[l + inX])) left++
            if (hit(row[(r + outX - 1).coerceAtMost(image.width - 1)], row[r - 2 * inX])) right++
        }
        var upper = 0
        var lower = 0
        var across = 0
        val above = image.row(top - outY)
        val edgeTop = image.row(top + inY)
        val under = image.row(bottom + outY - 1)
        val edgeBottom = image.row(bottom - 2 * inY)
        for (x in l + margin until r - margin step step) {
            across++
            if (hit(above[x], edgeTop[x])) upper++
            if (hit(under[x], edgeBottom[x])) lower++
        }
        if (sides == 0 || across == 0) return 0.0
        return (left.toDouble() / sides + right.toDouble() / sides + upper.toDouble() / across + lower.toDouble() / across) / 4
    }

    /**
     * The whole icons of the list, row by row from the top, left column first, and the whole rows. The surest frame of
     * any column fixes where the rows are ([ROW_PITCH] apart); each row's top is then taken from an icon of it that is
     * not chosen (the cream frame of the chosen one draws its own edge a few pixels off). A column can end above the
     * others: its places below are empty.
     */
    private fun cells(image: Rows): Pair<List<Cell>, List<Row>> {
        val first = image.y(LIST_TOP)
        val cell = image.y(CELL_HEIGHT)
        val outY = maxOf(3, (4 * image.sy).roundToInt())
        val last = image.height - outY - cell
        if (last <= first) return emptyList<Cell>() to emptyList()
        val nudge = maxOf(4, (5 * image.sy).roundToInt())
        val from = first - nudge
        val to = last + nudge
        val scores = Array(3) { column -> DoubleArray(to - from + 1) { frame(image, column, from + it) } }

        fun score(column: Int, top: Int) = if (top in from..to) scores[column][top - from] else 0.0

        fun any(top: Int) = (0 until 3).maxOf { score(it, top) }
        val best = (first..last).maxByOrNull { any(it) } ?: return emptyList<Cell>() to emptyList()
        if (any(best) < CELL) return emptyList<Cell>() to emptyList()
        val pitch = ROW_PITCH * image.height
        val cells = ArrayList<Cell>()
        val rows = ArrayList<Row>()
        for (k in -8..8) {
            val guess = (best + k * pitch).roundToInt()
            val near = (guess - nudge..guess + nudge).toList()
            val tops = IntArray(3) { c -> near.maxByOrNull { score(c, it) }!! }
            val present = BooleanArray(3) { c -> score(c, tops[c]) >= CELL }
            val placed = (0 until 3).filter { present[it] }.map { c -> cell(image, c, tops[c]) }
            // The row's top: from its surest icon not chosen, else from its surest icon, else the guess.
            val top = placed.filter { !it.chosen }.maxByOrNull { score(it.column, tops[it.column]) }?.let { tops[it.column] }
                ?: placed.maxByOrNull { score(it.column, tops[it.column]) }?.let { tops[it.column] }
                ?: guess
            if (top < first || top > last) continue
            rows += Row(top.toDouble() / image.height, present)
            for (c in placed) cells += if (tops[c.column] == top) c else cell(image, c.column, top)
        }
        return cells to rows
    }

    private fun cell(image: Rows, column: Int, top: Int): Cell {
        val l = image.x(COLUMN_LEFT[column])
        val right = l + image.x(CELL_WIDTH)
        val bottom = top + image.y(CELL_HEIGHT)
        val inset = maxOf(6, (INSET * image.sx).roundToInt())
        val x0 = l + inset
        val y0 = top + inset
        val w = (right - inset - x0).coerceAtLeast(GRID)
        val h = (bottom - inset - y0).coerceAtLeast(GRID)
        val signature = blocks(image, x0, y0, w, h)
        val shifted = SHIFTS.map { blocks(image, x0, y0 + (it * image.sy).roundToInt(), w, h) }
        val brightness = DoubleArray(GRID * GRID) { i ->
            (299.0 * signature[i * 3] + 587.0 * signature[i * 3 + 1] + 114.0 * signature[i * 3 + 2]) / 1000
        }
        val mean = brightness.average()
        val spread = sqrt(brightness.sumOf { (it - mean) * (it - mean) } / brightness.size)
        return Cell(
            column,
            l.toDouble() / image.width,
            top.toDouble() / image.height,
            right.toDouble() / image.width,
            bottom.toDouble() / image.height,
            signature,
            spread >= TEXTURE,
            framed(image, l, right, top, bottom),
            shifted
        )
    }

    /** The average colour of [GRID]x[GRID] blocks of the box from ([x0], [y0]), [w] by [h] pixels. */
    private fun blocks(image: Rows, x0: Int, y0: Int, w: Int, h: Int, grid: Int = GRID, gridY: Int = grid): IntArray {
        val signature = IntArray(grid * gridY * 3)
        for (by in 0 until gridY) {
            for (bx in 0 until grid) {
                var sr = 0L
                var sg = 0L
                var sb = 0L
                var n = 0
                for (y in y0 + by * h / gridY until y0 + (by + 1) * h / gridY step 2) {
                    val row = image.row(y)
                    for (x in x0 + bx * w / grid until x0 + (bx + 1) * w / grid step 2) {
                        val p = row[x.coerceIn(0, image.width - 1)]
                        sr += r(p)
                        sg += g(p)
                        sb += b(p)
                        n++
                    }
                }
                val i = by * grid + bx
                if (n > 0) {
                    signature[i * 3] = (sr / n).toInt()
                    signature[i * 3 + 1] = (sg / n).toInt()
                    signature[i * 3 + 2] = (sb / n).toInt()
                }
            }
        }
        return signature
    }

    /** A coarse picture of a box given as screen fractions, [grid] blocks across and [gridY] down. */
    private fun picture(image: Rows, left: Double, top: Double, right: Double, bottom: Double, grid: Int, gridY: Int): IntArray {
        val x0 = image.x(left)
        val y0 = image.y(top)
        return blocks(image, x0, y0, image.x(right) - x0, image.y(bottom) - y0, grid, gridY)
    }

    /** The chosen icon: cream down both its sides. */
    private fun framed(image: Rows, l: Int, r: Int, top: Int, bottom: Int): Boolean {
        val reach = maxOf(3, (4 * image.sx).roundToInt())

        fun side(from: Int, to: Int): Boolean = (from..to).any { x ->
            var lit = 0
            var all = 0
            for (y in top + (12 * image.sy).roundToInt() until bottom - (12 * image.sy).roundToInt() step 2) {
                all++
                if (cream(image.px(x, y))) lit++
            }
            all > 0 && lit >= all * .6
        }
        return side(l - reach, l + reach) && side(r - reach, r + reach)
    }

    /** The "Chi tiết đồ" button: its blue over most of its box. */
    private fun button(image: Rows): Boolean {
        var lit = 0
        var all = 0
        for (y in image.y(BUTTON_TOP)..image.y(BUTTON_BOTTOM) step 3) {
            val row = image.row(y)
            for (x in image.x(BUTTON_LEFT)..image.x(BUTTON_RIGHT) step 3) {
                all++
                val p = row[x]
                if (b(p) >= 170 && b(p) - r(p) >= 70) lit++
            }
        }
        return all > 0 && lit >= all * .5
    }

    /**
     * The panel's text reaches its lowest lines: letters there, told from the ground by how much brighter they are than
     * the middle of their row, so grey and coloured text count as well as the pale one.
     */
    private fun textEnds(image: Rows): Boolean {
        val left = image.x(TEXT_LEFT)
        val right = image.x(TEXT_RIGHT)
        val values = IntArray((right - left) / 2 + 1)
        var letters = 0
        for (y in image.y(TEXT_END_TOP)..image.y(TEXT_BOTTOM) step 2) {
            val row = image.row(y)
            for (i in values.indices) values[i] = luma(row[left + 2 * i])
            val ground = values.sorted()[values.size / 2]
            for (v in values) if (v - ground >= LETTER_RISE) letters++
        }
        return letters >= END_LETTERS
    }

    /** The "Chi tiết đồ" window: its gold cross at the top right. */
    private fun window(image: Rows): Boolean {
        var lit = 0
        var all = 0
        for (y in image.y(CROSS_TOP)..image.y(CROSS_BOTTOM)) {
            val row = image.row(y)
            for (x in image.x(CROSS_LEFT)..image.x(CROSS_RIGHT)) {
                all++
                if (gold(row[x])) lit++
            }
        }
        return all > 0 && lit >= all * CROSS_SHARE
    }

    /** Icons in the window's "Cấu tạo trang bị" row, from the left; none for an item of the right column. */
    private fun builds(image: Rows): Int {
        val inset = maxOf(6, (12 * image.sx).roundToInt())
        var count = 0
        for (k in 0 until BUILDS_PLACES) {
            val x0 = image.x(BUILDS_LEFT + k * BUILDS_PITCH) + inset
            val x1 = image.x(BUILDS_LEFT + k * BUILDS_PITCH + BUILDS_WIDTH) - inset
            val y0 = image.y(BUILDS_TOP) + inset
            val y1 = image.y(BUILDS_TOP + BUILDS_HEIGHT) - inset
            val values = ArrayList<Int>()
            for (y in y0 until y1 step 3) {
                val row = image.row(y)
                for (x in x0 until x1 step 3) values += luma(row[x])
            }
            val mean = values.average()
            val spread = sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size.coerceAtLeast(1))
            if (spread < BUILDS_TEXTURE) break
            count++
        }
        return count
    }

    /**
     * "Trang bị" in Vietnamese. The Indonesian game writes "Item" for the lobby button, the shop's title, Chuẩn bị's
     * title and its first row alike (screenshots of 19/12/2026), so a title alone does not tell Chuẩn bị from the shop.
     */
    private val ITEMS = setOf("trangbi", "item")

    /** Chuẩn bị ("Item" in Indonesian): its title at the top left and its "Trang bị" row. */
    fun preparation(words: List<GameScreens.Word>) =
        words.any { (it.plain == "chuanbi" || it.plain in ITEMS) && it.x < .4 && it.y < .12 } &&
            words.any { it.plain in ITEMS && it.x in .50..0.80 && it.y in .12..0.26 }

    /**
     * The lobby's "Trang bị" button at the bottom, which opens Chuẩn bị. Its icon stands just left of the word and can be
     * read as a letter or two before it; "Item" can come out as "ltem" or "Itern" (the Indonesian lobby, 20/12/2026).
     */
    fun lobbyButton(words: List<GameScreens.Word>) = words.firstOrNull {
        it.y > .70 && it.right - it.left < .2 && lobbyWord(it.plain)
    }

    private fun lobbyWord(plain: String): Boolean {
        val read = plain.replace("rn", "m").replace('l', 'i').replace('1', 'i')
        return ITEMS.any { word -> plain == word || read.endsWith(word) && read.length - word.length <= 2 }
    }

    /** The words read at the bottom of the screen, for the run's notes when no way to the shop is found. */
    fun bottomWords(words: List<GameScreens.Word>) = words.filter { it.y > .70 }.joinToString(", ") { it.text.trim() }

    /** The shop's own title "Trang bị" at the top left; in Indonesian it is Chuẩn bị's title too, without its row. */
    fun shopTitle(words: List<GameScreens.Word>) = words.any { it.plain in ITEMS && it.x < .25 && it.y < .10 } && !preparation(words)

    /** The chosen item's name at the top of the right panel. */
    fun itemName(words: List<GameScreens.Word>): String = words.filter { it.x > .78 && it.y in .31..0.385 && it.right - it.left < .25 }
        .sortedBy { it.left }.joinToString(" ") { it.text.trim() }.trim()

    /** The panel's lines under the name, top to bottom. */
    fun itemLines(words: List<GameScreens.Word>): List<String> = words.filter {
        it.left >= .78 && it.right <= .95 && it.y in .385..0.89 && it.text.isNotBlank()
    }.sortedBy { it.top }.map { it.text.trim() }
}
