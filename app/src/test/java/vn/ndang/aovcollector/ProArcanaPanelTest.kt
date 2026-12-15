package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Đặc tính cơ bản Ngọc" as the user's Kil'Groth screenshot shows it (2247x1011): Công vật lý +6, Xuyên giáp +40,
 * Tốc chạy +10% on the left, Tỷ lệ chí mạng +3.5%, Sát thương chí mạng +11.5%, Tốc đánh +15% on the right, over the
 * arcana row of a level 70 page. Boxes are where the text stands in that screenshot.
 */
class ProArcanaPanelTest {
    private fun w(text: String, left: Double, top: Double, right: Double, bottom: Double) = GameScreens.Word(text, left, top, right, bottom)

    private val title = w("Đặc tính cơ bản Ngọc", .608, .265, .734, .305)

    /** Names and figures as separate lines, as ML Kit splits a row at a wide gap. */
    private val apart = listOf(
        title,
        w("Công vật lý", .609, .315, .665, .345), w("+6", .730, .315, .741, .345),
        w("Tỷ lệ chí mạng", .774, .315, .846, .345), w("+3.5%", .878, .315, .905, .345),
        w("Xuyên giáp", .609, .354, .663, .384), w("+40", .722, .354, .741, .384),
        w("Sát thương chí mạng", .774, .354, .872, .384), w("+11.5%", .874, .354, .905, .384),
        w("Tốc chạy", .609, .393, .654, .423), w("+10%", .718, .393, .741, .423),
        w("Tốc đánh", .774, .393, .821, .423), w("+15%", .884, .393, .905, .423),
        w("70", .600, .590, .637, .630),
        w("x5", .592 + .0805, .640, .610 + .0805, .665), w("x10", .750, .640, .773, .665)
    )

    private fun read(words: List<GameScreens.Word>) = ProArcanaPanel.read(words).stats.associate { it.key to (it.value to it.percent) }

    private val expected = mapOf(
        "physical-attack" to (6.0 to false),
        "critical-chance" to (3.5 to true),
        "armor-penetration" to (40.0 to false),
        "critical-damage" to (11.5 to true),
        "movement-speed" to (10.0 to true),
        "attack-speed" to (15.0 to true)
    )

    @Test fun readsTheSixStatsOfTheUsersScreenshot() {
        val reading = ProArcanaPanel.read(apart)
        assertTrue(reading.title && reading.shown)
        assertEquals(expected, read(apart))
        assertEquals(70, reading.level)
        // Row by row, the left column first, as the game lists them.
        assertEquals(
            listOf("Công vật lý", "Tỷ lệ chí mạng", "Xuyên giáp", "Sát thương chí mạng", "Tốc chạy", "Tốc đánh"),
            reading.stats.map { it.name }
        )
        assertTrue(reading.row.toString(), reading.row.any { it.endsWith("x10") })
    }

    @Test fun aRowReadAsOneLineAndCommasAreTheSame() {
        val merged = listOf(
            title,
            w("Công vật lý +6 Tỷ lệ chí mạng +3,5%", .609, .315, .905, .345),
            w("Xuyên giáp +40", .609, .354, .741, .384),
            w("Sát thương chí mạng +11,5%", .774, .354, .905, .384),
            w("Tốc chạy +10%   Tốc đánh +15%", .609, .393, .905, .423)
        )
        assertEquals(expected, read(merged))
    }

    @Test fun theFocusedReadingWinsAndWordsAloneAreNotStats() {
        // The 2x crop first (lines and their words), then the half-size screen, which misread a figure.
        val focused = apart + listOf(w("Công", .609, .315, .630, .345), w("vật", .632, .315, .650, .345), w("lý", .652, .315, .665, .345))
        val ordinary = listOf(w("Công vật lý +8", .609, .315, .741, .345), w("Chuẩn bị", .13, .03, .20, .08))
        val stats = read(focused + ordinary)
        assertEquals(expected, stats)
    }

    @Test fun wordsOfALongerNameAndAPercentReadAsADigitAreNotTaken() {
        // What ML Kit gave on the emulator: a name's words apart ("Xuyên", "giáp") beside the whole name, and a
        // 2x reading of "+11,5%" as "+11.59%" before the clean one.
        val words = apart.filterNot { it.text == "+11.5%" || it.text == "Sát thương chí mạng" } + listOf(
            w("Xuyên", .609, .354, .634, .384),
            w("giáp", .637, .354, .663, .384),
            w("Sát thương chí mạng +11.59%", .774, .354, .905, .384),
            w("+11.59%", .872, .354, .905, .384),
            w("Sát thương chí mạng +11,5%", .774, .354, .905, .384)
        )
        assertEquals(expected, read(words))
        // Only the misread one: its tenths are kept.
        assertEquals(11.5, read(words.filterNot { it.text.endsWith("11,5%") })["critical-damage"]!!.first, 1e-9)
    }

    @Test fun misreadNamesStillFindTheirStatButNotAnother() {
        assertEquals("critical-chance", ProArcanaPanel.statKey("Ty le chi mang"))
        assertEquals("critical-damage", ProArcanaPanel.statKey("Sát thươnq chí mạng"))
        assertEquals("magic-penetration", ProArcanaPanel.statKey("Xuyên giáp phép"))
        assertEquals("armor-penetration", ProArcanaPanel.statKey("Xuyên giáp"))
        assertEquals("magic-defense", ProArcanaPanel.statKey("Giáp phép"))
        assertEquals("armor", ProArcanaPanel.statKey("Giáp"))
        assertEquals("magic-lifesteal", ProArcanaPanel.statKey("Hút máu phép"))
        assertEquals("health-regen-per-five-seconds", ProArcanaPanel.statKey("Hồi máu/5s"))
        assertNull(ProArcanaPanel.statKey("Công"))
        assertNull(ProArcanaPanel.statKey("Trang bị"))
    }

    @Test fun aStatNotKnownIsKeptByItsNameWhenWrittenWithItsFigure() {
        val reading = ProArcanaPanel.read(listOf(title, w("Kháng hiệu ứng +5%", .609, .315, .741, .345)))
        val stat = reading.stats.single()
        assertNull(stat.key)
        assertEquals("Kháng hiệu ứng", stat.name)
        assertEquals(5.0, stat.value, 0.0)
    }

    @Test fun chuanBiWithoutThePanelIsNotIt() {
        val chuanBi = listOf(
            w("Chuẩn bị", .13, .03, .20, .08),
            w("Trang bị", .60, .17, .64, .20),
            w("Phù hiệu", .60, .35, .64, .38),
            w("Ngọc", .60, .53, .63, .56),
            w("90", .600, .590, .637, .630),
            w("III", .665, .620, .680, .640),
            w("x10", .662, .640, .685, .665)
        )
        val reading = ProArcanaPanel.read(chuanBi)
        assertFalse(reading.shown)
        assertTrue(reading.stats.isEmpty())
        assertEquals(90, reading.level)
    }

    @Test fun theReadingIsKeptAsJson() {
        val json = ProArcanaPanel.read(apart).json()
        assertEquals(70, json.getInt("level"))
        val first = json.getJSONArray("stats").getJSONObject(0)
        assertEquals("physical-attack", first.getString("key"))
        assertEquals("", first.getString("unit"))
        assertEquals("%", json.getJSONArray("stats").getJSONObject(1).getString("unit"))
    }
}
