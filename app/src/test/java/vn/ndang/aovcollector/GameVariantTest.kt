package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }

    @Test fun eventCodesStayOnTheOfficialGame() {
        assertTrue(GameVariant.allows(GameVariant.OFFICIAL, "event-invite"))
        assertFalse(GameVariant.allows(GameVariant.TEST, "event-invite"))
        for (mode in listOf("all", "pick", "single", "ranking", "board", "chess", "pro-builds", "items", "custom", "")) {
            assertTrue(GameVariant.allows(GameVariant.TEST, mode))
        }
    }
}
