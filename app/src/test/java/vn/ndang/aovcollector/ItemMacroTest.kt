package vn.ndang.aovcollector

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ItemMacroTest {
    private fun types(raw: String): List<String> {
        val steps = JSONObject(raw).getJSONArray("steps")
        return (0 until steps.length()).map { steps.getJSONObject(it).getString("type") }
    }

    @Test fun walksTheChosenTabsInTheShopsOrderFromTheLobby() {
        val raw = BuiltInMacros.items(openGame = true, checkAccount = true, tabs = listOf("phu-tro", "cong"), details = false)
        assertEquals(listOf("enter", "wait", "items"), types(raw))
        val m = Macro(raw)
        assertEquals("items", m.json.getString("collectionMode"))
        assertEquals(listOf(0, 5), BuiltInMacros.itemTabs(m.json))
        assertEquals(listOf(0, 5), BuiltInMacros.itemTabs(m.steps.getJSONObject(2)))
        assertTrue(BuiltInMacros.itemOptions(m.json).text)
        assertFalse(BuiltInMacros.itemOptions(m.json).details)
        assertTrue(m.photosVary)
        assertEquals(ItemReader.photos(2, ItemReader.Options(details = false)), m.photoTotal)
        assertEquals(GameEntryPolicy.Destination.LOBBY, GameEntryPolicy.destination(m, 0))
        assertTrue(GameEntryPolicy.resumesFromLobby(m, 2))
    }

    @Test fun everyTabWhenNoneIsNamed() {
        val m = Macro(BuiltInMacros.items())
        assertEquals(listOf("wait", "items"), types(m.raw))
        assertEquals(ItemScreens.TABS.indices.toList(), BuiltInMacros.itemTabs(m.json))
        assertEquals(ItemScreens.TABS.indices.toList(), BuiltInMacros.itemTabs(JSONObject()))
        assertTrue(BuiltInMacros.itemOptions(JSONObject()).details)
        assertTrue(ItemReader.photos(6) > ItemReader.TYPICAL)
    }

    @Test fun refusesAnItemStepOutsideItsMode() {
        fun macro(mode: String, tabs: JSONArray) = JSONObject().put("name", "item-shop").put("targetPackage", "com.garena.game.kgvn")
            .put("collectionMode", mode).put("steps", JSONArray().put(JSONObject().put("type", "items").put("tabs", tabs))).toString()
        Macro(macro("items", JSONArray().put("cong")))
        for (bad in listOf(
            macro("custom", JSONArray().put("cong")),
            macro("items", JSONArray()),
            macro("items", JSONArray().put("giay")),
            macro("items", JSONArray().put("cong").put("cong"))
        )) {
            try {
                Macro(bad)
                fail("accepted $bad")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
