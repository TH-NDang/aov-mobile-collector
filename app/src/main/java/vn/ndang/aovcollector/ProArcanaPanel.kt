package vn.ndang.aovcollector

import kotlin.math.abs
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Đặc tính cơ bản Ngọc": the panel the game shows over Chuẩn bị while a finger holds the arcana level circle (the
 * "70"/"90" ring of the Ngọc row). It sums what the page's arcana give, stat by stat, in two columns: the arcana icons
 * alone cannot tell apart the kinds that share one picture, and these sums can. Positions are fractions of the screen,
 * measured on the user's screenshot of Kil'Groth (2247x1011, the panel x .602-.915, y .246-.555, the ring .621/.609).
 */
object ProArcanaPanel {
    /** The level ring of the Ngọc row, where the finger holds; the same on every hero's Chuẩn bị. */
    const val RING_X = .621
    const val RING_Y = .609

    /** The panel with some room around it: read at twice the size so its small figures are not lost. */
    const val LEFT = .58
    const val TOP = .20
    const val RIGHT = .94
    const val BOTTOM = .70

    /** The arcana row under the panel: the ring, the arcana icons with their tier numerals and counts ("x10"). */
    private const val ROW_TOP = .55
    private const val ROW_BOTTOM = .69

    /** The stats as the game names them in Vietnamese, by the shared stat codes the Wiki and the solver use. */
    val STATS = linkedMapOf(
        "Công vật lý" to "physical-attack",
        "Công phép" to "magic-attack",
        "Xuyên giáp" to "armor-penetration",
        "Xuyên giáp phép" to "magic-penetration",
        "Tốc đánh" to "attack-speed",
        "Tỷ lệ chí mạng" to "critical-chance",
        "Tỉ lệ chí mạng" to "critical-chance",
        "Sát thương chí mạng" to "critical-damage",
        "Hút máu" to "physical-lifesteal",
        "Hút máu phép" to "magic-lifesteal",
        "Máu tối đa" to "max-health",
        "Hồi máu" to "health-regen-per-five-seconds",
        "Hồi máu/5s" to "health-regen-per-five-seconds",
        "Hồi máu mỗi 5 giây" to "health-regen-per-five-seconds",
        "Tốc chạy" to "movement-speed",
        "Giáp" to "armor",
        "Giáp phép" to "magic-defense",
        "Giảm hồi chiêu" to "cooldown-reduction"
    )

    private val plainStats = STATS.entries.associate { (name, key) -> GameScreens.plain(name) to key }

    data class Stat(val name: String, val key: String?, val value: Double, val percent: Boolean)

    class Reading(val title: Boolean, val stats: List<Stat>, val level: Int?, val row: List<String>, val lines: List<String>) {
        /** The panel is in front: its title read, or two stats with their figures. */
        val shown get() = title || stats.size >= 2

        fun json(): JSONObject = JSONObject()
            .put("title", title)
            .put("level", level ?: JSONObject.NULL)
            .put(
                "stats",
                JSONArray(
                    stats.map {
                        JSONObject().put("name", it.name).put("key", it.key ?: JSONObject.NULL).put("value", it.value)
                            .put("unit", if (it.percent) "%" else "")
                    }
                )
            )
            .put("row", JSONArray(row))
            .put("lines", JSONArray(lines))
    }

    private val figure = Regex("([+＋−-])\\s*(\\d{1,4}(?:[.,]\\d{1,2})?)\\s*(%?)")
    private val bareFigure = Regex("^[+＋−-]?\\s*(\\d{1,4}(?:[.,]\\d{1,2})?)\\s*(%?)$")

    /** The level ring read as a number from 1 to 90, or null. */
    fun ring(words: List<GameScreens.Word>): GameScreens.Word? = words.filter {
        it.x in .59..0.655 && it.y in .55..0.67 && it.text.trim().matches(Regex("\\d{1,2}"))
    }.minByOrNull { abs(it.x - RING_X) + abs(it.y - RING_Y) }

    /** A stat name as read: one of [STATS] closely enough, else null. */
    fun statKey(name: String): String? {
        val p = GameScreens.plain(name)
        if (p.length < 3) return null
        plainStats[p]?.let { return it }
        // OCR may drop or change a letter or two; the nearest name, only when it is the one near enough.
        val ranked = plainStats.entries.map { it to distance(p, it.key) }.sortedBy { it.second }
        val best = ranked.first()
        val allowed = if (best.first.key.length >= 10) 2 else 1
        if (best.second > allowed) return null
        if (ranked.size > 1 && ranked[1].second == best.second && ranked[1].first.value != best.first.value) return null
        return best.first.value
    }

    private fun distance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var diagonal = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val up = d[j]
                d[j] = min(min(d[j] + 1, d[j - 1] + 1), diagonal + if (a[i - 1] == b[j - 1]) 0 else 1)
                diagonal = up
            }
        }
        return d[b.length]
    }

    private fun number(text: String) = text.replace(',', '.').toDoubleOrNull()

    /**
     * What [words] show of the panel: the panel's own lines and words read at twice the size first, then the
     * whole-screen lines. A name and its figure may come in one line ("Công vật lý +6", or both columns of a row
     * in one) or apart, the figure to the right on the same row; each stat is taken once, as first read.
     */
    fun read(words: List<GameScreens.Word>): Reading {
        val inside = words.filter { it.x in LEFT..RIGHT && it.y in TOP..ROW_TOP }
        val title = inside.any { w -> w.plain.let { "dactinh" in it || "cobanngoc" in it || "tinhcoban" in it } }
        val body = inside.filter { w -> w.y > .29 && w.plain.let { "dactinh" !in it && "cobanngoc" !in it } }
        // Each stat once, as first read; a figure with two decimals (the game shows one at most: every arcana gives
        // whole numbers or tenths) gives way to a later clean reading of the same stat.
        val stats = LinkedHashMap<String, Triple<Stat, GameScreens.Word, Boolean>>()

        fun add(at: GameScreens.Word, name: String, sign: String, value: String, percent: String, known: Boolean = false) {
            val n = name.trim().trimEnd(':').trim()
            if (n.count { it.isLetter() } < 3) return
            val clean = value.matches(Regex("\\d+(?:[.,]\\d)?"))
            // "+11,5%" read as "+11.59%": the percent sign doubled into a digit. Keep the tenths.
            val v = number(if (clean) value else value.dropLast(1)) ?: return
            val key = statKey(n)
            if (known && key == null) return
            val id = key ?: GameScreens.plain(n)
            if (id.isEmpty()) return
            val before = stats[id]
            if (before != null && (before.third || !clean)) return
            stats[id] = Triple(Stat(n, key, if (sign == "-" || sign == "−") -v else v, percent == "%"), at, clean)
        }

        // A word that is only part of a longer stat name read at the same place ("giáp" out of "Xuyên giáp"): not a
        // name of its own. The names of a line are what stands before its figures, or the line when it is a name.
        fun names(o: GameScreens.Word): List<String> {
            val parts = figure.split(o.text).map { it.trim() }.filter { it.isNotEmpty() }
            return if (figure.containsMatchIn(o.text)) parts else listOfNotNull(o.text.takeIf { statKey(it) != null })
        }

        fun fragment(w: GameScreens.Word) = body.any { o ->
            o !== w &&
                o.left <= w.left + .005 &&
                o.right >= w.right - .005 &&
                abs(o.y - w.y) < .015 &&
                names(o).any { GameScreens.plain(it).let { n -> n.length > w.plain.length && w.plain in n } }
        }
        // In the order read. A line holding names with their figures: each figure closes the name written before it.
        // A stat's name alone: the nearest figure alone to its right on its row.
        val figures = body.filter { bareFigure.matches(it.text.trim()) && it.text.trim().firstOrNull() in setOf('+', '＋', '-', '−') }
        for (w in body) {
            val found = figure.findAll(w.text).toList()
            if (found.isNotEmpty()) {
                var from = 0
                for (m in found) {
                    val name = w.text.substring(from, m.range.first)
                    from = m.range.last + 1
                    add(w, name, m.groupValues[1], m.groupValues[2], m.groupValues[3])
                }
                continue
            }
            if (fragment(w)) continue
            val f = figures.filter { it.left > w.right - .005 && abs(it.y - w.y) < .02 && it.left - w.right < .2 }
                .minByOrNull { it.left - w.right } ?: continue
            val m = bareFigure.matchEntire(f.text.trim()) ?: continue
            add(w, w.text, f.text.trim().first().toString(), m.groupValues[1], m.groupValues[2], known = true)
        }
        val row = words.filter { it.x in .64..0.90 && it.y in ROW_TOP..ROW_BOTTOM && it.text.isNotBlank() }
            .sortedWith(compareBy({ it.x }, { it.y })).map { "%.3f %.3f %s".format(java.util.Locale.ROOT, it.x, it.y, it.text.trim()) }
            .distinct()
        val lines = inside.sortedWith(compareBy({ it.y }, { it.x })).map { it.text.trim() }.filter { it.isNotEmpty() }.distinct().take(40)
        // In the game's order: row by row, the left column first.
        val rows = ArrayList<MutableList<Pair<Stat, GameScreens.Word>>>()
        for (s in stats.values.map { it.first to it.second }.sortedBy { it.second.y }) {
            val last = rows.lastOrNull()
            if (last != null && s.second.y - last.first().second.y < .015) last += s else rows += mutableListOf(s)
        }
        val ordered = rows.flatMap { r -> r.sortedBy { it.second.x }.map { it.first } }
        return Reading(title, ordered, ring(words)?.text?.trim()?.toIntOrNull()?.takeIf { it in 1..90 }, row.take(40), lines)
    }
}
