package vn.ndang.aovcollector

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The hero page's skin tab ("Tr.phục") on the 2400x1080 landscape layout, read from screenshot pixels. Measured on the
 * user's screenshots of Marja (13/12/2026): the small-square view, the default skin and two skins scrolled down the
 * grid, one with the strip of effect icons at the bottom left and one without it, the effect list opened from the
 * strip, and the large-card view.
 *
 * - The tabs "Chi tiết" and "Tr.phục" sit under the back arrow; the open one is underlined in gold.
 * - The small-square view lists the skins in two columns of square pictures in a box that scrolls up and down. The
 *   pictures have no frame of their own; the chosen one has a cream frame on its edge.
 * - A skin with effects has a dark strip of effect icons at the bottom left, with the "Thêm vào d.sách" heart after it.
 *   A skin without effects has only the heart, which then stands where the strip starts: a tap meant for the strip
 *   would put the skin on the wish list. The default skin has the hero's video there.
 * - A tap on the strip opens a navy list of the effects over the left side, its bottom edge above the strip.
 */
object SkinScreens {
    enum class Tab { DETAILS, SKINS }

    /** The tabs, and the button right of them that switches between the small-square and the large-card view. */
    const val DETAILS_TAB_X = .118
    const val SKINS_TAB_X = .208
    const val TAB_Y = .246
    const val VIEW_SWITCH_X = .267
    const val VIEW_SWITCH_Y = .250

    /** The open tab's gold line: across its tab only, between these heights. */
    private const val LINE_TOP = .262
    private const val LINE_BOTTOM = .284
    private const val DETAILS_LEFT = .071
    private const val DETAILS_RIGHT = .160
    private const val SKINS_LEFT = .167
    private const val SKINS_RIGHT = .250

    /** For [lit]: the rows compared with the line's, above and below it (pixels of 1080), and how much a line lifts. */
    private const val LINE_GAP = 10
    private const val LINE_LIFT = 15
    private const val WARM = 30
    private const val COOL = 20

    /** The two columns of square pictures: left edges, size, and the distance between one row and the next. */
    private val COLUMN_LEFT = doubleArrayOf(233.0 / 2400, 402.0 / 2400)
    private const val CELL_WIDTH = 134.0 / 2400
    private const val CELL_HEIGHT = 136.0 / 1080
    const val ROW_PITCH = 203.0 / 1080

    /** The scrolling box: a picture is whole only between these heights. */
    private const val BOX_TOP = 318.0 / 1080
    private const val BOX_BOTTOM = 782.0 / 1080

    /** Where to drag the box: down the left column, inside the box. */
    const val DRAG_X = .125
    const val DRAG_FROM = .650

    /** Colour change across a picture's edge (sum of the three channels) that counts as an edge. */
    private const val EDGE = 40

    /** The clearest outline of either column must reach [ANCHOR] to tell the grid; then a picture counts from [CELL]. */
    private const val ANCHOR = .78
    private const val CELL = .60

    /** Some outline at the right place of the lowest row: a dark picture there, not an empty place (which reads 0). */
    private const val FAINT = .25

    /**
     * The strip of effect icons: a dark see-through box (x 181–450, y 930–1018 of 2400x1080) that darkens what is
     * behind it, the icons in a row through its middle, 53 px apart and centred in the box, so their places follow
     * their number: 222, 275… with four and an arrow (Phù Quang Mạc Ảnh), 275, 325, 377 with three (Huyết Mẫu Tà Linh).
     * The heart of a skin without effects stands where the box would be, with no box.
     */
    private const val BOX_LEFT_X = 181.0 / 2400
    private const val BOX_RIGHT_X = 450.0 / 2400
    private const val BOX_TOP_Y = 930.0 / 1080
    private const val BOX_BOTTOM_Y = 1018.0 / 1080
    private const val ICONS_TOP = .875
    private const val ICONS_BOTTOM = .930

    /** Inside the box against just outside it, at each edge: this much darker, on at least three edges. */
    private const val BOX_SHADE = .82
    private const val BOX_STEP = 5

    /** Where to touch the strip when no icon was placed: the first icon of a full strip. */
    const val STRIP_TAP_X = 222.0 / 2400
    const val STRIP_TAP_Y = .903

    /** Empty ground right of the strip and the heart, left of the price: a second way to close the effect list. */
    const val OUTSIDE_X = .330
    const val OUTSIDE_Y = .930

    /**
     * A skin whose animation ("hoạt cảnh") was downloaded plays it full screen when chosen: the page's tabs, grid
     * and strip are gone and only the game's back arrow is left, until the screen is touched (the round "AOV" in the
     * user's screenshot is this app's own floating button, hidden from its screenshots). A touch at the top middle,
     * away from the arrow, brings the page back.
     */
    const val VIDEO_TAP_X = .50
    const val VIDEO_TAP_Y = .10

    /** The effect list's own margins, left and right of its lines, just above its bottom edge. */
    private const val PANEL_TOP = .770
    private const val PANEL_BOTTOM = .825
    private val PANEL_MARGINS = arrayOf(doubleArrayOf(.079, .086), doubleArrayOf(.274, .280))

    /** The list's two margins are one colour: they differ by less than this on each channel. */
    private const val MARGINS_ALIKE = 15

    /**
     * The list's bottom, the same however many lines it holds (y 905 of 1080): an even navy band under its last line,
     * then its rim, a row lighter in red. A long line can reach the right margin (Tel'Annas Thứ nguyên vệ thần, "Khung
     * viền tôn quý siêu ngầu"), so the band and the rim stand in for that margin.
     */
    private const val BAND_TOP = .818
    private const val BAND_BOTTOM = .832
    private const val BAND_LEFT = .090
    private const val BAND_RIGHT = .270
    private const val RIM_TOP = .834
    private const val RIM_BOTTOM = .842
    private const val RIM_RED = 5

    /** The effect list's lines start right of their icons, here; a line read there tells the list when its edges do not. */
    private const val LINE_START_LEFT = .095
    private const val LINE_START_RIGHT = .130

    /** The effect list's lines lie inside this box. */
    private const val LIST_LEFT = .080
    private const val LIST_RIGHT = .292
    private const val LIST_BOTTOM = .845

    /**
     * The list's lines start under the tab captions (y .246) when it is short; a list of eight lines and more covers
     * the tabs and starts near y .25 (Valhein's and Zanis's skins in the Indonesian game, 20/12/2026). So the lines are
     * read from just over the captions, and the captions themselves are left out by their words ([TAB_CAPTIONS]).
     */
    private const val LIST_TOP = .235

    /** A line closer than this share of its height under the one before is that effect's wrapped end. */
    private const val WRAP = .5

    /**
     * Two pictures are one skin when their [Cell.signature]s differ by less than this on average, the best of a few
     * heights ([SHIFTS]). On the user's run of 13/12/2026 one skin read 0–4 apart, framed or not, wherever the box
     * stood; two skins 13 at the least (Mina's two red-haired skins, one under the other), else 16 and more. The old
     * bound of 14 took those two Mina skins for one: the second was never taken, and the box was dragged on and on.
     */
    private const val SAME = 8

    /** A picture still loading is flat: its blocks' brightness spreads less than this. */
    private const val TEXTURE = 6.0

    private const val GRID = 8

    /** The picture's blocks are read this far in from its edges, away from the chosen one's frame (pixels of 2400). */
    private const val INSET = 16

    /** Heights the blocks are also read at, pixels of 1080 up and down: a picture's top is found to a few pixels only. */
    private val SHIFTS = intArrayOf(-6, -3, 3, 6)

    /**
     * One square picture of the grid, as screen fractions. [signature] is the picture's middle in [GRID]x[GRID] blocks
     * of average colour, away from the cream frame of the chosen one: the same skin gives the same blocks wherever the
     * box is scrolled, so the reader knows the skins it has done without reading their names. [shifted]: the same
     * blocks read a few pixels higher and lower ([SHIFTS]).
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

        /** How far apart the two pictures read, at the height where they agree best. */
        fun distanceTo(other: Cell) = (shifted + listOf(signature)).minOf { distance(it, other.signature) }

        fun same(other: Cell) = distanceTo(other) < SAME

        override fun toString() = "ô ${column + 1} ở ${(x * 100).roundToInt()}%,${(y * 100).roundToInt()}%"
    }

    /**
     * What one screenshot of the skin tab shows. [stripX]: where to touch the strip, its first icon. [video]: the
     * page gone and only the back arrow left, an animation playing over it.
     */
    class Page(
        val tab: Tab?,
        val cells: List<Cell>,
        val strip: Boolean,
        val panel: Boolean,
        val video: Boolean = false,
        val stripX: Double = STRIP_TAP_X
    )

    fun distance(a: IntArray, b: IntArray): Int {
        if (a.size != b.size || a.isEmpty()) return Int.MAX_VALUE
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return (sum / a.size).toInt()
    }

    /** [arrow] tells whether the game's back arrow is at the top left ([HeroGrid.hasBackArrow]); asked only when the page is gone. */
    fun read(width: Int, height: Int, rows: (Int, IntArray) -> Unit, arrow: () -> Boolean = { false }): Page {
        val image = Rows(width, height, rows)
        val tab = tab(image)
        val panel = panel(image)
        // The list lies over the grid: its lines would be read as pictures.
        val cells = if (panel) emptyList() else cells(image)
        val icon = strip(image)
        val gone = tab == null && cells.isEmpty() && icon == null && !panel
        return Page(tab, cells, icon != null, panel, gone && arrow(), icon ?: STRIP_TAP_X)
    }

    fun tab(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = tab(Rows(width, height, rows))

    fun cells(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = cells(Rows(width, height, rows))

    fun strip(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = strip(Rows(width, height, rows)) != null

    fun panel(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = panel(Rows(width, height, rows))

    /** How clearly a picture of [column] with its top at [top] pixels shows ([outline]); for diagnostics. */
    internal fun outline(width: Int, height: Int, rows: (Int, IntArray) -> Unit, column: Int, top: Int) =
        outline(Rows(width, height, rows), column, top)

    /** Rows of the screenshot, each read once. */
    private class Rows(val width: Int, val height: Int, private val source: (Int, IntArray) -> Unit) {
        private val cache = HashMap<Int, IntArray>()

        fun row(y: Int): IntArray = cache.getOrPut(y.coerceIn(0, height - 1)) {
            IntArray(width).also { source(y.coerceIn(0, height - 1), it) }
        }

        fun px(x: Int, y: Int) = row(y)[x.coerceIn(0, width - 1)]

        fun x(f: Double) = (f * width).roundToInt()

        fun y(f: Double) = (f * height).roundToInt()

        /** Pixels per pixel of the 2400x1080 screenshots the layout was measured on. */
        val sx get() = width / 2400.0
        val sy get() = height / 1080.0
    }

    private fun r(p: Int) = p shr 16 and 255

    private fun g(p: Int) = p shr 8 and 255

    private fun b(p: Int) = p and 255

    private fun luma(p: Int) = (299 * r(p) + 587 * g(p) + 114 * b(p)) / 1000

    private fun change(p: Int, q: Int) = abs(r(p) - r(q)) + abs(g(p) - g(q)) + abs(b(p) - b(q))

    /**
     * The gold line under the open tab. It is see-through: over pale art (Huyết Mẫu Tà Linh) it comes out as a light
     * cream, (238, 213, 156), still warmer than the grey line under the other tab.
     */
    private fun gold(p: Int) = r(p) > 170 && g(p) > 130 && r(p) >= g(p) && r(p) - b(p) > 50

    private fun cream(p: Int) = r(p) > 200 && g(p) > 190 && b(p) > 150

    /**
     * The open tab: the one whose stretch of the line under the tabs is gold while the other's is not. Over warm art
     * the colours alone do not tell it ([lit]); then it is the line that brightens its picture in gold over the one
     * that brightens it in grey.
     */
    private fun tab(image: Rows): Tab? {
        var details = 0.0
        var skins = 0.0
        for (y in image.y(LINE_TOP)..image.y(LINE_BOTTOM)) {
            details = maxOf(details, share(image, y, DETAILS_LEFT, DETAILS_RIGHT))
            skins = maxOf(skins, share(image, y, SKINS_LEFT, SKINS_RIGHT))
        }
        return when {
            skins >= .5 && details < .2 -> Tab.SKINS
            details >= .5 && skins < .2 -> Tab.DETAILS
            else -> lit(image)
        }
    }

    /**
     * The open tab told by how each tab's line changes the picture under it. Zip's skin "Cá siêu quậy" (the user's
     * run of 17/12) is orange: under "Chi tiết" its art came out gold enough for the grey line there to read 0.42
     * gold, and the run stopped as if the game had left "Tr.phục". Its row under the lines, against the rows
     * [LINE_GAP] above and below: the gold line lifts red and green 65 and 82 and blue 25 (warmth 49), the grey line
     * 22, 31 and 35 (warmth -9). On the 112 photos with tabs of the runs of 13/12 and 17/12 and of the tests, the
     * open tab's line lifts the picture by 23 or more with warmth 49 or more, the other's by 21 or more with warmth 12
     * or less; on the 23 without (the hero list, the skin animation, the tall effect list) no line passes for gold.
     */
    private fun lit(image: Rows): Tab? {
        val details = lift(image, DETAILS_LEFT, DETAILS_RIGHT) ?: return null
        val skins = lift(image, SKINS_LEFT, SKINS_RIGHT) ?: return null

        fun gold(l: IntArray) = l[0] >= LINE_LIFT && l[1] >= WARM

        fun grey(l: IntArray) = l[0] >= LINE_LIFT && l[1] < COOL
        return when {
            gold(skins) && grey(details) -> Tab.SKINS
            gold(details) && grey(skins) -> Tab.DETAILS
            else -> null
        }
    }

    /**
     * The row of the line under a tab between [left] and [right], where the picture is brightest against the rows
     * [LINE_GAP] above and below it, as [brightening, warmth]: warmth is how much more red and green than blue rise.
     */
    private fun lift(image: Rows, left: Double, right: Double): IntArray? {
        val gap = maxOf(4, (LINE_GAP * image.sy).roundToInt())
        val xs = image.x(left) until image.x(right) step 2
        val n = xs.count()
        if (n == 0) return null
        var best: IntArray? = null
        for (y in image.y(LINE_TOP)..image.y(LINE_BOTTOM)) {
            val row = image.row(y)
            val above = image.row(y - gap)
            val below = image.row(y + gap)
            var dr = 0
            var dg = 0
            var db = 0
            for (x in xs) {
                dr += 2 * r(row[x]) - r(above[x]) - r(below[x])
                dg += 2 * g(row[x]) - g(above[x]) - g(below[x])
                db += 2 * b(row[x]) - b(above[x]) - b(below[x])
            }
            val lr = dr / (2.0 * n)
            val lg = dg / (2.0 * n)
            val lb = db / (2.0 * n)
            val bright = ((299 * lr + 587 * lg + 114 * lb) / 1000).roundToInt()
            if (best == null || bright > best[0]) best = intArrayOf(bright, ((lr + lg) / 2 - lb).roundToInt())
        }
        return best
    }

    private fun share(image: Rows, y: Int, left: Double, right: Double): Double {
        val row = image.row(y)
        var lit = 0
        var all = 0
        for (x in image.x(left) until image.x(right) step 2) {
            all++
            if (gold(row[x])) lit++
        }
        return if (all == 0) 0.0 else lit.toDouble() / all
    }

    /**
     * How much the outline of a picture of column [column] with its top at [top] (pixels) shows: the share of its four
     * sides where the colour changes across the side, from 0 to 1.
     */
    private fun outline(image: Rows, column: Int, top: Int): Double {
        val l = image.x(COLUMN_LEFT[column])
        val r = l + image.x(CELL_WIDTH)
        val bottom = top + image.y(CELL_HEIGHT)
        val out = maxOf(3, (4 * image.sx).roundToInt())
        val inside = maxOf(2, (3 * image.sx).roundToInt())
        val outY = maxOf(3, (4 * image.sy).roundToInt())
        val insideY = maxOf(2, (3 * image.sy).roundToInt())
        val margin = maxOf(4, (6 * image.sy).roundToInt())
        var left = 0
        var right = 0
        var sides = 0
        for (y in top + margin until bottom - margin step 2) {
            val row = image.row(y)
            sides++
            if (change(row[(l - out).coerceAtLeast(0)], row[l + inside]) > EDGE) left++
            if (change(row[(r + out).coerceAtMost(image.width - 1)], row[r - inside]) > EDGE) right++
        }
        var upper = 0
        var lower = 0
        var across = 0
        val above = image.row(top - outY)
        val belowTop = image.row(top + insideY)
        val under = image.row(bottom + outY)
        val aboveBottom = image.row(bottom - insideY)
        for (x in l + margin until r - margin step 2) {
            across++
            if (change(above[x], belowTop[x]) > EDGE) upper++
            if (change(under[x], aboveBottom[x]) > EDGE) lower++
        }
        if (sides == 0 || across == 0) return 0.0
        return (left.toDouble() / sides + right.toDouble() / sides + upper.toDouble() / across + lower.toDouble() / across) / 4
    }

    /**
     * The whole pictures of the grid, row by row from the top, left column first. The clearest outline of either
     * column fixes where the rows are ([ROW_PITCH] apart); then a whole row is there when one of its pictures shows.
     * None when no outline is clear: not the small-square view, or the effect list covers the grid.
     *
     * A dark picture on dark art can show almost no outline (a dark helmet read 0.33 on the user's run of 14/12/2026,
     * and the whole row was lost with it). The grid fills from the left and runs on without gaps, so a row that shows
     * has its left picture, and every whole row above the lowest one that shows is full. The right place of the lowest
     * row only counts with some outline ([FAINT]): an empty place reads 0.
     */
    private fun cells(image: Rows): List<Cell> {
        val first = image.y(BOX_TOP)
        val last = image.y(BOX_BOTTOM) - image.y(CELL_HEIGHT)
        if (last <= first) return emptyList()
        // The chosen picture's frame moves its clearest outline a few pixels: each picture is fitted on its own.
        val nudge = maxOf(4, (8 * image.sy).roundToInt())
        // A row the box cuts by a few pixels still tells where the rows are.
        val from = first - nudge
        val scores = Array(2) { column -> DoubleArray(last - from + 1) { outline(image, column, from + it) } }

        fun score(column: Int, top: Int) = scores[column][top - from]

        fun both(top: Int) = maxOf(score(0, top), score(1, top))
        val best = (from..last).maxByOrNull { both(it) } ?: return emptyList()
        if (both(best) < ANCHOR) return emptyList()
        val pitch = ROW_PITCH * image.height
        val rows = (-3..3).mapNotNull { k ->
            val guess = (best + k * pitch).roundToInt()
            // A whole row only: the box cuts the ones at its edges.
            val tops = (guess - nudge..guess + nudge).filter { it in first..last }
            if (tops.isEmpty()) return@mapNotNull null
            val left = tops.maxByOrNull { score(0, it) }!!
            val right = tops.maxByOrNull { score(1, it) }!!
            Row(guess, left, score(0, left), right, score(1, right))
        }
        val lowest = rows.indexOfLast { it.shows }
        if (lowest < 0) return emptyList()
        val out = ArrayList<Cell>()
        for ((i, row) in rows.withIndex()) {
            if (i > lowest) break
            // Above the lowest row that shows, only a row the box holds whole: one cut at the top shows its own outline.
            if (!row.shows && row.guess !in first..last) continue
            val leftCell = if (row.leftScore >= CELL) cell(image, 0, row.left) else null
            val rightCell = if (row.rightScore >= CELL) cell(image, 1, row.right) else null
            // Both pictures of a row share its top. The chosen one's frame pulls its own outline a few pixels off, and
            // a picture read off by a few pixels gives other blocks: the row's top is the one of the picture not
            // chosen. A picture with no clear outline has no top of its own: it takes its neighbour's.
            val top = when {
                leftCell != null && rightCell != null -> when {
                    leftCell.chosen == rightCell.chosen -> null
                    leftCell.chosen -> row.right
                    else -> row.left
                }
                leftCell != null -> row.left
                rightCell != null -> row.right
                else -> row.guess
            }
            out += if (leftCell != null && (top == null || top == row.left)) leftCell else cell(image, 0, top ?: row.left)
            val full = i < lowest || rightCell != null || row.rightScore >= FAINT
            if (!full) continue
            out += if (rightCell != null && (top == null || top == row.right)) rightCell else cell(image, 1, top ?: row.right)
        }
        return out
    }

    /** One whole row's place: where the outline of each of its two pictures fits best, and how clearly. */
    private class Row(val guess: Int, val left: Int, val leftScore: Double, val right: Int, val rightScore: Double) {
        val shows get() = maxOf(leftScore, rightScore) >= CELL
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
    private fun blocks(image: Rows, x0: Int, y0: Int, w: Int, h: Int): IntArray {
        val signature = IntArray(GRID * GRID * 3)
        for (by in 0 until GRID) {
            for (bx in 0 until GRID) {
                var sr = 0L
                var sg = 0L
                var sb = 0L
                var n = 0
                for (y in y0 + by * h / GRID until y0 + (by + 1) * h / GRID step 2) {
                    val row = image.row(y)
                    for (x in x0 + bx * w / GRID until x0 + (bx + 1) * w / GRID step 2) {
                        val p = row[x.coerceIn(0, image.width - 1)]
                        sr += r(p)
                        sg += g(p)
                        sb += b(p)
                        n++
                    }
                }
                val i = by * GRID + bx
                if (n > 0) {
                    signature[i * 3] = (sr / n).toInt()
                    signature[i * 3 + 1] = (sg / n).toInt()
                    signature[i * 3 + 2] = (sb / n).toInt()
                }
            }
        }
        return signature
    }

    /** The chosen picture: cream down both its sides. */
    private fun framed(image: Rows, l: Int, r: Int, top: Int, bottom: Int): Boolean {
        val reach = maxOf(2, (2 * image.sx).roundToInt())

        fun side(from: Int, to: Int): Boolean = (from..to).any { x ->
            var lit = 0
            var all = 0
            for (y in top + (10 * image.sy).roundToInt() until bottom - (10 * image.sy).roundToInt() step 2) {
                all++
                if (cream(image.px(x, y))) lit++
            }
            all > 0 && lit >= all * .6
        }
        return side(l - reach, l + reach) && side(r - reach, r + reach)
    }

    /** The strip of effect icons ([BOX_LEFT_X]): the middle of its first icon, or null when there is none. */
    private fun strip(image: Rows): Double? {
        val l = image.x(BOX_LEFT_X)
        val r = image.x(BOX_RIGHT_X)
        val t = image.y(BOX_TOP_Y)
        val b = image.y(BOX_BOTTOM_Y)
        val inset = maxOf(3, (5 * image.sx).roundToInt())
        val band = maxOf(4, (12 * image.sx).roundToInt())
        val bandY = maxOf(3, (6 * image.sy).roundToInt())

        fun mean(x0: Int, x1: Int, y0: Int, y1: Int): Double {
            var sum = 0L
            var n = 0
            for (y in y0 until y1 step 2) {
                for (x in x0 until x1 step 2) {
                    sum += luma(image.px(x, y))
                    n++
                }
            }
            return if (n == 0) 0.0 else sum.toDouble() / n
        }
        val midTop = t + (b - t) / 8
        val midBottom = b - (b - t) / 8
        val edges = listOf(
            mean(l + inset, l + inset + band, midTop, midBottom) to mean(l - inset - band, l - inset, midTop, midBottom),
            mean(r - inset - band, r - inset, midTop, midBottom) to mean(r + inset, r + inset + band, midTop, midBottom),
            mean(l + band, r - band, t + inset, t + inset + bandY) to mean(l + band, r - band, t - inset - bandY, t - inset),
            mean(l + band, r - band, b - inset - bandY, b - inset) to mean(l + band, r - band, b + inset, b + inset + bandY)
        )
        val darker = edges.count { (inside, outside) -> inside <= outside * BOX_SHADE && outside - inside >= BOX_STEP }
        if (darker < 3) return null
        // The icons: light columns through the middle of the box, no wider than an icon.
        val ys = (image.y(ICONS_TOP)..image.y(ICONS_BOTTOM) step 2).toList()
        val x0 = l + inset
        val x1 = r - inset
        val lit = BooleanArray(maxOf(0, x1 - x0)) { i ->
            val values = ys.map { luma(image.px(x0 + i, it)) }.sorted()
            values[(values.size * 9 / 10).coerceAtMost(values.size - 1)] > 150
        }
        val widest = maxOf(8, (44 * image.sx).roundToInt())
        var start = -1
        for (i in 0..lit.size) {
            val on = i < lit.size && lit[i]
            if (on && start < 0) start = i
            if (!on && start >= 0) {
                if (i - start in 2..widest) return (x0 + (start + i - 1) / 2.0) / image.width
                start = -1
            }
        }
        return null
    }

    /** Mean colour and how much each channel spreads, of [values]. */
    private class Shade(values: List<Int>) {
        val r: Double
        val g: Double
        val b: Double
        val spread: Double

        init {
            val n = values.size.toDouble().coerceAtLeast(1.0)
            r = values.sumOf { r(it) } / n
            g = values.sumOf { g(it) } / n
            b = values.sumOf { b(it) } / n

            fun spread(channel: (Int) -> Int, mean: Double) = sqrt(values.sumOf { (channel(it) - mean) * (channel(it) - mean) } / n)
            spread = if (values.isEmpty()) Double.MAX_VALUE else maxOf(spread(::r, r), spread(::g, g), spread(::b, b))
        }

        /** The list's see-through navy, one even colour. */
        val navy get() = b - r >= 25 && b - g >= 20 && b in 60.0..175.0 && spread <= 10

        /** The same colour as [other], within [MARGINS_ALIKE] on each channel. */
        fun like(other: Shade) = abs(r - other.r) <= MARGINS_ALIKE && abs(g - other.g) <= MARGINS_ALIKE && abs(b - other.b) <= MARGINS_ALIKE
    }

    private fun shade(image: Rows, left: Double, right: Double, top: Double, bottom: Double, stepX: Int = 2): Shade {
        val values = ArrayList<Int>()
        for (y in image.y(top)..image.y(bottom) step 2) {
            for (x in image.x(left)..image.x(right) step stepX) values += image.px(x, y)
        }
        return Shade(values)
    }

    /**
     * The effect list: its left margin one even navy above its bottom edge, and either its right margin the same or
     * its bottom band and rim ([BAND_TOP]) showing.
     */
    private fun panel(image: Rows): Boolean {
        val (left, right) = PANEL_MARGINS.map { (l, r) -> shade(image, l, r, PANEL_TOP, PANEL_BOTTOM) }
        if (!left.navy) return false
        // Two navy margins of different blues are a plain navy picture, not the list: a skin's art not yet downloaded
        // (Valhein's Dimension Breaker in the Indonesian game, 20/12/2026, read 99 and 138 where the list reads 97, 98).
        if (right.navy) return left.like(right)
        val band = shade(image, BAND_LEFT, BAND_RIGHT, BAND_TOP, BAND_BOTTOM, maxOf(2, image.x(4.0 / 2400)))
        if (!band.navy || abs(band.b - left.b) > 15) return false
        return (image.y(RIM_TOP)..image.y(RIM_BOTTOM)).any { y ->
            val rim = shade(
                image,
                BAND_LEFT,
                BAND_RIGHT,
                y.toDouble() / image.height,
                y.toDouble() / image.height,
                maxOf(
                    2,
                    image.x(
                        4.0 / 2400
                    )
                )
            )
            rim.spread <= 10 && rim.r >= band.r + RIM_RED && rim.b >= band.b - 5
        }
    }

    /**
     * The effect list told by its lines when its edges could not be read: two or more lines that start where the
     * list's lines start, right of their icons, each with a few letters.
     */
    fun listed(effects: List<GameScreens.Word>) = effects.count {
        it.left in LINE_START_LEFT..LINE_START_RIGHT && inList(it) && it.text.count { c -> c.isLetter() } >= 6
    } >= 2

    /** A line inside the list's height that is not one of the tab captions over it. */
    private fun inList(word: GameScreens.Word) = word.y in LIST_TOP..LIST_BOTTOM && GameScreens.plain(word.text) !in TAB_CAPTIONS

    /**
     * Flowborn's page shows a guide of three slides the first time it opens in the Indonesian game, "Pembuatan Karakter
     * 2D", over the dimmed page (the user's phone, 20/12/2026): its title at the top middle, a gold ">" at the right to
     * the next slide, and on the last slide a blue "Lanjut" button at the bottom middle that closes it. The game's back
     * arrow is dimmed under it, so the way back to the hero list waits for it to close.
     */
    fun guide(words: List<GameScreens.Word>) =
        words.any { GameScreens.plain(it.text).contains("pembuatankarakter") && it.y < .15 && it.x in .30..0.70 }

    /** The guide's last slide: its "Lanjut" button, which closes it. */
    fun guideButton(words: List<GameScreens.Word>) =
        words.firstOrNull { GameScreens.plain(it.text) == "lanjut" && it.y > .80 && it.x in .35..0.65 }

    /** The guide's gold ">" to its next slide (1941, 485 of 2400x1080). */
    const val GUIDE_NEXT_X = 1941.0 / 2400
    const val GUIDE_NEXT_Y = 485.0 / 1080

    /** A hero whose skins are in a wardrobe of its own, not on the "Tr.phục" grid: its name when on screen. */
    fun ownWardrobe(words: List<GameScreens.Word>): String? =
        words.firstOrNull { GameScreens.plain(it.text).contains("flowborn") }?.let { "Flowborn" }

    /** The skin's name, above the hero's name at the top right. */
    fun skinName(words: List<GameScreens.Word>): String = words.filter { it.x > .70 && it.y in 0.222..0.292 && it.right - it.left < .3 }
        .sortedBy { it.left }.joinToString(" ") { it.text.trim() }.trim()

    /** The hero's name at the top right, under the skin's name: the tallest line there. */
    fun heroName(words: List<GameScreens.Word>): String? = words.filter { it.x > .70 && it.y in 0.292..0.378 }
        .maxByOrNull { it.bottom - it.top }?.text?.trim { !it.isLetter() }
        ?.takeIf { it.count { c -> c.isLetter() } >= 2 && it.length <= 32 }

    /** The heart's caption: "Thêm vào d.sách"; "Masukkan ke Wishlist" in the Indonesian game, in two lines. */
    private val HEART = listOf("themvao", "dsach", "masukkan", "wishlist")

    /** Where the "Thêm vào d.sách" heart stands, from its caption: near the edge when the skin has no strip. */
    fun heartX(words: List<GameScreens.Word>): Double? = words.firstOrNull {
        it.y > .88 && it.x < .40 && GameScreens.plain(it.text).let { p -> HEART.any { p.contains(it) } }
    }?.x

    /** The heart stands where the strip would start: the skin has no strip, and the bottom left must not be tapped. */
    fun heartAtEdge(words: List<GameScreens.Word>) = heartX(words)?.let { it < .15 } == true

    /** The large-card view: its "Share" button under the chosen card. */
    fun cardView(words: List<GameScreens.Word>) = words.any { GameScreens.plain(it.text) == "share" && it.x < .22 && it.y in 0.66..0.80 }

    /** "Tr.phục"; "Skin" in the Indonesian game, "Tampilan" on Flowborn's page there. */
    private val SKINS_TAB = setOf("trphuc", "trangphuc", "skin", "tampilan")

    /** The "Tr.phục" tab's caption, to tap when the gold line under the tabs could not be read. */
    fun skinsTab(words: List<GameScreens.Word>): GameScreens.Word? = words.firstOrNull {
        GameScreens.plain(it.text) in SKINS_TAB && it.x < .30 && it.y in 0.20..0.30
    }

    /** A skin animation playing full screen: the page gone but the back arrow, and none of the page's words read. */
    fun video(page: Page, words: List<GameScreens.Word>) =
        page.video && !heroPage(words) && skinsTab(words) == null && skinName(words).isBlank()

    /** The hero page's own title, "Chi tiết" at the top left, on both of its tabs. */
    fun heroPage(words: List<GameScreens.Word>) = words.any { GameScreens.plain(it.text) in HERO_TITLE && it.x < .25 && it.y < .10 }

    /** "Chi tiết"; the Indonesian game titles the page "Detil" (its tab says "Detail"). */
    private val HERO_TITLE = setOf("chitiet", "detil", "detail")

    /** The two tab captions over the list's top, in both games. */
    private val TAB_CAPTIONS get() = HERO_TITLE + SKINS_TAB

    /**
     * A line without the mark its icon left before it: "&Efek Kupu-Kupu" is "Efek Kupu-Kupu", and the icon read as a
     * letter or digit goes too: "JEfek Suara", "2Aksi Lobi", "M Zirah Blood Warrior" (Indonesian game, 20/12/2026).
     */
    private fun effectLine(text: String): String {
        val line = text.trim().trimStart { !it.isLetterOrDigit() && it !in "+-(\"'" }.trim()
        return when {
            ICON_LETTER.containsMatchIn(line) -> line.substring(1)
            ICON_WORD.containsMatchIn(line) -> line.substring(1).trim()
            else -> line
        }
    }

    /** One letter or digit stuck before a capitalised word ("JEfek", "2Aksi"); "MVP" or "4K" are left alone. */
    private val ICON_LETTER = Regex("^[\\p{L}\\p{N}](?=\\p{Lu}\\p{Ll})")

    /** One letter or digit alone before a capitalised word ("M Zirah"). */
    private val ICON_WORD = Regex("^[\\p{L}\\p{N}] (?=\\p{Lu}\\p{Ll})")

    /**
     * The effect list's lines, top to bottom, below the tab captions. A long effect wraps onto a second line that sits
     * closer under the first than the next effect does: the two are joined.
     */
    fun effects(words: List<GameScreens.Word>): List<String> {
        val lines = words.filter { it.left >= LIST_LEFT && it.right <= LIST_RIGHT && inList(it) && it.text.isNotBlank() }
            .sortedBy { it.top }
        val out = ArrayList<String>()
        var last: GameScreens.Word? = null
        for (line in lines) {
            val previous = last
            if (previous != null && out.isNotEmpty() && line.top - previous.bottom < (previous.bottom - previous.top) * WRAP) {
                out[out.size - 1] = out.last() + " " + line.text.trim()
            } else {
                out += effectLine(line.text)
            }
            last = line
        }
        return out
    }
}
