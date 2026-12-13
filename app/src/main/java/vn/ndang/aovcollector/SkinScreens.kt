package vn.ndang.aovcollector

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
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

    /** A row's best edge score must reach [ANCHOR] to tell the grid; then a picture counts from [CELL]. */
    private const val ANCHOR = .78
    private const val CELL = .60

    /** The strip of effect icons: the band through the icons, the first icon's middle and the step between icons. */
    private const val STRIP_TOP = .884
    private const val STRIP_BOTTOM = .921
    private const val STRIP_LEFT = .0625
    private const val STRIP_RIGHT = .2917
    private const val FIRST_ICON_X = 222.0 / 2400
    private const val ICON_STEP = 53.0 / 2400
    const val STRIP_TAP_X = FIRST_ICON_X
    const val STRIP_TAP_Y = .903

    /** Empty ground right of the strip and the heart, left of the price: a second way to close the effect list. */
    const val OUTSIDE_X = .330
    const val OUTSIDE_Y = .930

    /**
     * A skin whose animation ("hoạt cảnh") was downloaded plays it full screen when chosen: the page's tabs, grid
     * and strip are gone, only the back arrow and a round "AOV" button at the bottom left are on it, until the screen
     * is touched. The button is a flat dark disk with a thin light ring and white letters.
     */
    private const val VIDEO_BUTTON_X = 333.0 / 2400
    private const val VIDEO_BUTTON_Y = 793.0 / 1080
    private const val VIDEO_BUTTON_R = 76.0 / 1080
    private val VIDEO_TEXT = doubleArrayOf(302.0 / 2400, 780.0 / 1080, 365.0 / 2400, 803.0 / 1080)

    /** A touch that brings the page back over the animation: the top middle, away from the back arrow and the button. */
    const val VIDEO_TAP_X = .50
    const val VIDEO_TAP_Y = .10

    /** The effect list's own margins, left and right of its lines, just above its bottom edge. */
    private const val PANEL_TOP = .770
    private const val PANEL_BOTTOM = .825
    private val PANEL_MARGINS = arrayOf(doubleArrayOf(.079, .086), doubleArrayOf(.274, .280))

    /** The effect list's lines lie inside this box. */
    private const val LIST_LEFT = .080
    private const val LIST_RIGHT = .292
    private const val LIST_BOTTOM = .845

    /** The list's lines start under the tab captions (y .246), however many effects the panel holds. */
    private const val LIST_TOP = .29

    /** A line closer than this share of its height under the one before is that effect's wrapped end. */
    private const val WRAP = .5

    /** Two pictures are one skin when their [Cell.signature]s differ by less than this on average. */
    private const val SAME = 14

    /** A picture still loading is flat: its blocks' brightness spreads less than this. */
    private const val TEXTURE = 6.0

    private const val GRID = 6

    /**
     * One square picture of the grid, as screen fractions. [signature] is the picture's middle in [GRID]x[GRID] blocks
     * of average colour, away from the cream frame of the chosen one: the same skin gives the same blocks wherever the
     * box is scrolled, so the reader knows the skins it has done without reading their names.
     */
    class Cell(
        val column: Int,
        val left: Double,
        val top: Double,
        val right: Double,
        val bottom: Double,
        val signature: IntArray,
        val loaded: Boolean,
        val chosen: Boolean
    ) {
        val x get() = (left + right) / 2
        val y get() = (top + bottom) / 2

        fun same(other: Cell) = distance(signature, other.signature) < SAME

        override fun toString() = "ô ${column + 1} ở ${(x * 100).roundToInt()}%,${(y * 100).roundToInt()}%"
    }

    /** What one screenshot of the skin tab shows. */
    class Page(val tab: Tab?, val cells: List<Cell>, val strip: Boolean, val panel: Boolean, val video: Boolean = false)

    fun distance(a: IntArray, b: IntArray): Int {
        if (a.size != b.size || a.isEmpty()) return Int.MAX_VALUE
        var sum = 0L
        for (i in a.indices) sum += abs(a[i] - b[i])
        return (sum / a.size).toInt()
    }

    fun read(width: Int, height: Int, rows: (Int, IntArray) -> Unit): Page {
        val image = Rows(width, height, rows)
        return Page(tab(image), cells(image), strip(image), panel(image), video(image))
    }

    fun tab(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = tab(Rows(width, height, rows))

    fun cells(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = cells(Rows(width, height, rows))

    fun strip(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = strip(Rows(width, height, rows))

    fun panel(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = panel(Rows(width, height, rows))

    fun video(width: Int, height: Int, rows: (Int, IntArray) -> Unit) = video(Rows(width, height, rows))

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

    private fun gold(p: Int) = r(p) > 170 && g(p) > 130 && b(p) < 140 && r(p) - b(p) > 60

    private fun cream(p: Int) = r(p) > 200 && g(p) > 190 && b(p) > 150

    /** The open tab: the one whose stretch of the line under the tabs is gold while the other's is not. */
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
            else -> null
        }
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
     * The whole pictures of the grid, row by row from the top, left column first. The row with the clearest outline
     * fixes where the rows are ([ROW_PITCH] apart); then each place of each whole row has a picture when its outline
     * shows. None when no row's outline is clear: not the small-square view, or the effect list covers the grid.
     */
    private fun cells(image: Rows): List<Cell> {
        val first = image.y(BOX_TOP)
        val last = image.y(BOX_BOTTOM) - image.y(CELL_HEIGHT)
        if (last <= first) return emptyList()
        val scores = DoubleArray(last - first + 1) { outline(image, 0, first + it) }
        val best = scores.indices.maxByOrNull { scores[it] } ?: return emptyList()
        if (scores[best] < ANCHOR) return emptyList()
        val pitch = ROW_PITCH * image.height
        // The chosen picture's frame moves its clearest outline a few pixels: each picture is fitted on its own.
        val nudge = maxOf(4, (8 * image.sy).roundToInt())
        val out = ArrayList<Cell>()
        for (k in -3..3) {
            val guess = (first + best + k * pitch).roundToInt()
            // A whole row only: the box cuts the ones at its edges.
            val tops = (guess - nudge..guess + nudge).filter { it in first..last }
            if (tops.isEmpty()) continue
            val top = tops.maxByOrNull { scores[it - first] }!!
            if (scores[top - first] < CELL) continue
            out += cell(image, 0, top)
            val right = tops.map { it to outline(image, 1, it) }.maxByOrNull { it.second }!!
            if (right.second >= CELL) out += cell(image, 1, right.first)
        }
        return out
    }

    private fun cell(image: Rows, column: Int, top: Int): Cell {
        val l = image.x(COLUMN_LEFT[column])
        val r = l + image.x(CELL_WIDTH)
        val bottom = top + image.y(CELL_HEIGHT)
        val inset = maxOf(8, (20 * image.sx).roundToInt())
        val x0 = l + inset
        val y0 = top + inset
        val w = (r - inset - x0).coerceAtLeast(GRID)
        val h = (bottom - inset - y0).coerceAtLeast(GRID)
        val signature = IntArray(GRID * GRID * 3)
        val brightness = DoubleArray(GRID * GRID)
        for (by in 0 until GRID) {
            for (bx in 0 until GRID) {
                var sr = 0L
                var sg = 0L
                var sb = 0L
                var n = 0
                for (y in y0 + by * h / GRID until y0 + (by + 1) * h / GRID step 2) {
                    val row = image.row(y)
                    for (x in x0 + bx * w / GRID until x0 + (bx + 1) * w / GRID step 2) {
                        val p = row[x]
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
                brightness[i] = (299.0 * signature[i * 3] + 587.0 * signature[i * 3 + 1] + 114.0 * signature[i * 3 + 2]) / 1000
            }
        }
        val mean = brightness.average()
        val spread = sqrt(brightness.sumOf { (it - mean) * (it - mean) } / brightness.size)
        return Cell(
            column,
            l.toDouble() / image.width,
            top.toDouble() / image.height,
            r.toDouble() / image.width,
            bottom.toDouble() / image.height,
            signature,
            spread >= TEXTURE,
            framed(image, l, r, top, bottom)
        )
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

    /**
     * The strip of effect icons: lit icons [ICON_STEP] apart from [FIRST_ICON_X] on its dark band, the first two at
     * least (an icon and the ">" after the last). The heart alone is one wider blot nearer the edge, and the default
     * skin's video picture lights no such row.
     */
    private fun strip(image: Rows): Boolean {
        val x0 = image.x(STRIP_LEFT)
        val x1 = image.x(STRIP_RIGHT)
        val ys = (image.y(STRIP_TOP)..image.y(STRIP_BOTTOM) step 2).toList()
        val lit = BooleanArray(x1 - x0) { i ->
            val values = ys.map { luma(image.px(x0 + i, it)) }.sorted()
            values[(values.size * 9 / 10).coerceAtMost(values.size - 1)] > 150
        }
        val runs = ArrayList<IntRange>()
        var start = -1
        for (i in lit.indices) {
            if (lit[i] && start < 0) start = i
            if (!lit[i] && start >= 0) {
                runs += (x0 + start) until (x0 + i)
                start = -1
            }
        }
        if (start >= 0) runs += (x0 + start) until x1
        val widest = maxOf(8, (40 * image.sx).roundToInt())
        val slack = maxOf(6, (12 * image.sx).roundToInt())

        fun icon(n: Int) = runs.any { run ->
            val middle = (run.first + run.last) / 2.0
            run.last - run.first + 1 <= widest && abs(middle - (FIRST_ICON_X + n * ICON_STEP) * image.width) <= slack
        }
        if (!icon(0) || !icon(1)) return false
        // Between the first two icons, the strip's own dark band.
        val gapX = image.x(FIRST_ICON_X + ICON_STEP / 2)
        val gap = ys.map { luma(image.px(gapX, it)) }.average()
        return gap < 120
    }

    /** The effect list: both its margins one even navy, above its bottom edge. */

    /** The round "AOV" button of a skin animation playing full screen ([VIDEO_BUTTON_X]). */
    private fun video(image: Rows): Boolean {
        val cx = image.x(VIDEO_BUTTON_X)
        val cy = image.y(VIDEO_BUTTON_Y)
        val radius = VIDEO_BUTTON_R * image.height
        // Inside, around the letters: one flat dark colour.
        val inside = ArrayList<Int>()
        for (f in listOf(.66, .76, .87)) {
            for (a in 0 until 24) {
                val t = a * Math.PI / 12
                inside += luma(image.px((cx + f * radius * cos(t)).roundToInt(), (cy + f * radius * sin(t)).roundToInt()))
            }
        }
        val mean = inside.average()
        val spread = sqrt(inside.sumOf { (it - mean) * (it - mean) } / inside.size)
        if (mean > 70 || spread > 5) return false
        // The ring: lighter than the inside on most rays, within a few pixels of where it is drawn.
        var lit = 0
        for (a in 0 until 16) {
            val t = a * Math.PI / 8
            val brightest = (-4..4).maxOf { d ->
                val r = radius + d * image.sy
                luma(image.px((cx + r * cos(t)).roundToInt(), (cy + r * sin(t)).roundToInt()))
            }
            if (brightest >= mean + 20) lit++
        }
        if (lit < 12) return false
        // The white letters.
        var white = 0
        var all = 0
        for (y in image.y(VIDEO_TEXT[1])..image.y(VIDEO_TEXT[3]) step 2) {
            for (x in image.x(VIDEO_TEXT[0])..image.x(VIDEO_TEXT[2]) step 2) {
                all++
                if (luma(image.px(x, y)) > 180) white++
            }
        }
        return all > 0 && white >= all * .12
    }

    private fun panel(image: Rows): Boolean = PANEL_MARGINS.all { (left, right) ->
        var sr = 0.0
        var sg = 0.0
        var sb = 0.0
        val values = ArrayList<Int>()
        for (y in image.y(PANEL_TOP)..image.y(PANEL_BOTTOM) step 2) {
            for (x in image.x(left)..image.x(right) step 2) {
                val p = image.px(x, y)
                sr += r(p)
                sg += g(p)
                sb += b(p)
                values += p
            }
        }
        val n = values.size.toDouble()
        if (n == 0.0) return@all false
        val mr = sr / n
        val mg = sg / n
        val mb = sb / n

        fun spread(channel: (Int) -> Int, mean: Double) = sqrt(values.sumOf { (channel(it) - mean) * (channel(it) - mean) } / n)
        mb - mr >= 25 &&
            mb - mg >= 20 &&
            mb in 60.0..175.0 &&
            spread(::r, mr) <= 10 &&
            spread(::g, mg) <= 10 &&
            spread(::b, mb) <= 10
    }

    /** The skin's name, above the hero's name at the top right. */
    fun skinName(words: List<GameScreens.Word>): String = words.filter { it.x > .70 && it.y in 0.222..0.292 && it.right - it.left < .3 }
        .sortedBy { it.left }.joinToString(" ") { it.text.trim() }.trim()

    /** The hero's name at the top right, under the skin's name: the tallest line there. */
    fun heroName(words: List<GameScreens.Word>): String? = words.filter { it.x > .70 && it.y in 0.292..0.378 }
        .maxByOrNull { it.bottom - it.top }?.text?.trim { !it.isLetter() }
        ?.takeIf { it.count { c -> c.isLetter() } >= 2 && it.length <= 32 }

    /** Where the "Thêm vào d.sách" heart stands, from its caption: near the edge when the skin has no strip. */
    fun heartX(words: List<GameScreens.Word>): Double? = words.firstOrNull {
        it.y > .88 && it.x < .40 && GameScreens.plain(it.text).let { p -> p.contains("themvao") || p.contains("dsach") }
    }?.x

    /** The heart stands where the strip would start: the skin has no strip, and the bottom left must not be tapped. */
    fun heartAtEdge(words: List<GameScreens.Word>) = heartX(words)?.let { it < .15 } == true

    /** The large-card view: its "Share" button under the chosen card. */
    fun cardView(words: List<GameScreens.Word>) = words.any { GameScreens.plain(it.text) == "share" && it.x < .22 && it.y in 0.66..0.80 }

    /** The "Tr.phục" tab's caption, to tap when the gold line under the tabs could not be read. */
    fun skinsTab(words: List<GameScreens.Word>): GameScreens.Word? = words.firstOrNull {
        GameScreens.plain(it.text).let { p -> p == "trphuc" || p == "trangphuc" } && it.x < .30 && it.y in 0.20..0.30
    }

    /** A skin animation playing full screen: its round button, by its pixels or its "AOV" letters. */
    fun video(page: Page, words: List<GameScreens.Word>) = page.tab == null &&
        !page.panel &&
        (page.video || words.any { GameScreens.plain(it.text) == "aov" && it.x < .25 && it.y in 0.62..0.85 })

    /** The hero page's own title, "Chi tiết" at the top left, on both of its tabs. */
    fun heroPage(words: List<GameScreens.Word>) = words.any { GameScreens.plain(it.text) == "chitiet" && it.x < .25 && it.y < .10 }

    /**
     * The effect list's lines, top to bottom, below the tab captions. A long effect wraps onto a second line that sits
     * closer under the first than the next effect does: the two are joined.
     */
    fun effects(words: List<GameScreens.Word>): List<String> {
        val lines = words.filter { it.left >= LIST_LEFT && it.right <= LIST_RIGHT && it.y in LIST_TOP..LIST_BOTTOM && it.text.isNotBlank() }
            .sortedBy { it.top }
        val out = ArrayList<String>()
        var last: GameScreens.Word? = null
        for (line in lines) {
            val previous = last
            if (previous != null && out.isNotEmpty() && line.top - previous.bottom < (previous.bottom - previous.top) * WRAP) {
                out[out.size - 1] = out.last() + " " + line.text.trim()
            } else {
                out += line.text.trim()
            }
            last = line
        }
        return out
    }
}
