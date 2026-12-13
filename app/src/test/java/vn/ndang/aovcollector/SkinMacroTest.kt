package vn.ndang.aovcollector

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinMacroTest {
    private fun types(raw: String): List<String> {
        val steps = JSONObject(raw).getJSONArray("steps")
        return (0 until steps.length()).map { steps.getJSONObject(it).getString("type") }
    }

    @Test fun listRunTakesOnlyTheSkinsOfEachHero() {
        val raw = BuiltInMacros.create("Danh sách tướng", 2, batch = true, openGame = true, skins = true)
        // Back to the list: the tap's own settle, then the wait for the list.
        assertEquals(
            listOf("enter", "wait", "pick", "wait", "skins", "tap", "wait", "wait", "pick", "wait", "skins", "tap", "wait", "wait"),
            types(raw)
        )
        val m = Macro(raw)
        assertTrue(m.json.getBoolean("skins"))
        assertTrue(m.photosVary)
        assertEquals(2 * SkinReader.TYPICAL, m.photoTotal)
        assertEquals("hero-002", m.steps.getJSONObject(10).getString("prefix"))
    }

    @Test fun byNameAndSingleHero() {
        val named = BuiltInMacros.named(listOf("Violet", "Marja"), skins = true, detailOnly = true)
        assertEquals(
            listOf("wait", "find", "wait", "skins", "tap", "wait", "wait", "find", "wait", "skins", "tap", "wait", "wait"),
            types(named)
        )
        // A hero not found goes on to the next block.
        assertEquals(7, JSONObject(named).getJSONArray("steps").getJSONObject(1).getInt("skipTo"))
        assertFalse(JSONObject(named).getBoolean("detailOnly"))
        Macro(named)
        val single = BuiltInMacros.create("Violet", skins = true)
        assertEquals(listOf("wait", "skins"), types(single))
        assertEquals("hero", Macro(single).steps.getJSONObject(1).getString("prefix"))
    }

    @Test fun heroRunsKeepTheirSteps() {
        val raw = BuiltInMacros.create("Danh sách tướng", 1, batch = true)
        assertFalse(JSONObject(raw).has("skins"))
        assertTrue("skills" in types(raw) && "skins" !in types(raw))
    }

    @Test fun skinTimesAreKeptApart() {
        assertTrue(RunTimes.hero(true, false, false, false) != RunTimes.hero(true, false, false, false, skins = true))
        assertTrue(BuiltInMacros.secondsPerHero(true, false, false, false, skins = true) > SkinReader.seconds())
    }
}
