package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameVariantTest {
    @Test fun officialUnlessTheTestServerWasChosen() {
        assertEquals(GameVariant.OFFICIAL, GameVariant.of(null))
        assertEquals(GameVariant.OFFICIAL, GameVariant.of("SOMETHING_ELSE"))
        assertEquals(GameVariant.TEST, GameVariant.of("TEST"))
        assertEquals(CollectorService.GAME, GameVariant.OFFICIAL.packageName)
        // Read off the owner's phone (vivo V2154) on 19/12/2026.
        assertEquals("com.garena.game.kgvntest", GameVariant.TEST.packageName)
        assertEquals("com.garena.game.kgid", GameVariant.INDONESIA.packageName)
        assertEquals(GameVariant.INDONESIA, GameVariant.of("INDONESIA"))
    }

    @Test fun theIndonesianGameRunsItemsAndSkinsOnly() {
        assertTrue(GameVariant.allows(GameVariant.INDONESIA, "items"))
        assertTrue(GameVariant.allows(GameVariant.INDONESIA, "pick", skins = true))
        assertTrue(GameVariant.allows(GameVariant.INDONESIA, "all", skins = true))
        for (mode in listOf("all", "pick", "single", "ranking", "board", "chess", "pro-builds", "event-invite", "")) {
            assertFalse(mode, GameVariant.allows(GameVariant.INDONESIA, mode))
        }
        assertTrue(GameVariant.refusal(GameVariant.INDONESIA, "ranking", false)!!.contains("Indonesia"))
        assertNull(GameVariant.refusal(GameVariant.OFFICIAL, "ranking", false))
    }

    @Test fun theIndonesianGameKeepsTheAccountItIsOn() {
        assertTrue(GameVariant.OFFICIAL.savedAccounts)
        assertTrue(GameVariant.TEST.savedAccounts)
        assertFalse(GameVariant.INDONESIA.savedAccounts)
    }

    @Test fun eventCodesStayOnTheOfficialGame() {
        assertTrue(GameVariant.allows(GameVariant.OFFICIAL, "event-invite"))
        assertFalse(GameVariant.allows(GameVariant.TEST, "event-invite"))
        for (mode in listOf("all", "pick", "single", "ranking", "board", "chess", "pro-builds", "items", "custom", "")) {
            assertTrue(GameVariant.allows(GameVariant.TEST, mode))
        }
    }
}
