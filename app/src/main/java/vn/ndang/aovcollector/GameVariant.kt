package vn.ndang.aovcollector

import android.content.SharedPreferences

/**
 * The Liên Quân Việt Nam builds a run can drive: the official game, or its test server ("máy chủ thử nghiệm"),
 * a separate app with its own package and accounts but the same Vietnamese text. Chosen in Cài đặt nhanh between
 * runs; macros keep naming the official package, and the run takes the build chosen when it starts.
 */
enum class GameVariant(val packageName: String, val label: String, val slug: String) {
    OFFICIAL("com.garena.game.kgvn", "Chính thức", "chinh-thuc"),
    TEST("com.garena.game.kgvntest", "Máy chủ thử nghiệm", "thu-nghiem");

    companion object {
        /** Key in the "ui" preferences. */
        const val PREFERENCE = "gameVariant"

        fun of(name: String?): GameVariant = values().firstOrNull { it.name == name } ?: OFFICIAL

        fun chosen(prefs: SharedPreferences): GameVariant = of(prefs.getString(PREFERENCE, null))

        /** Event codes are entered on official accounts only; the test server has accounts of its own. */
        fun allows(variant: GameVariant, collectionMode: String): Boolean = variant == OFFICIAL || collectionMode != "event-invite"
    }
}
