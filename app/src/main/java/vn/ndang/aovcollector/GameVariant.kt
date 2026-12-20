package vn.ndang.aovcollector

import android.content.SharedPreferences

/**
 * The Liên Quân builds a run can drive: the official Vietnamese game, its test server ("máy chủ thử nghiệm", a separate
 * app with its own package and accounts but the same Vietnamese text), or the Indonesian game (Arena of Valor ID, its
 * text in Indonesian and English). Chosen in Cài đặt nhanh between runs; macros keep naming the official package, and
 * the run takes the build chosen when it starts.
 */
enum class GameVariant(val packageName: String, val label: String, val slug: String, val short: String, val appName: String) {
    OFFICIAL("com.garena.game.kgvn", "Chính thức", "chinh-thuc", "Chính thức", "Liên Quân chính thức"),
    TEST("com.garena.game.kgvntest", "Máy chủ thử nghiệm", "thu-nghiem", "Thử nghiệm", "Liên Quân máy chủ thử nghiệm"),
    INDONESIA("com.garena.game.kgid", "Indonesia", "indonesia", "Indonesia", "Arena of Valor Indonesia");

    /**
     * Whether a run may pick a saved account, whose UID is checked and a wrong one logged out. Saved accounts carry no
     * build: on the Indonesian game a saved Vietnamese account would log its own account out, so a run there takes the
     * account the game is on.
     */
    val savedAccounts: Boolean get() = this != INDONESIA

    companion object {
        /** Key in the "ui" preferences. */
        const val PREFERENCE = "gameVariant"

        fun of(name: String?): GameVariant = values().firstOrNull { it.name == name } ?: OFFICIAL

        fun chosen(prefs: SharedPreferences): GameVariant = of(prefs.getString(PREFERENCE, null))

        /**
         * Why a run of [collectionMode] ([skins]: the skins of heroes) cannot start on [variant], or null when it can.
         * Event codes are entered on official accounts only. The Indonesian game has the Indonesian words of the shop and
         * the skin tab only (read on the user's phone, 19/12/2026): the other tasks look for Vietnamese words.
         */
        fun refusal(variant: GameVariant, collectionMode: String, skins: Boolean): String? = when {
            variant == OFFICIAL -> null
            collectionMode == "event-invite" -> "Sự kiện mã mời chỉ chạy trên Liên Quân chính thức. Đổi Bản game trong Cài đặt nhanh."
            variant == INDONESIA && !skins && collectionMode != "items" ->
                "Bản Indonesia mới chạy được Trang bị và Trang phục tướng. Đổi Bản game trong Cài đặt nhanh."
            else -> null
        }

        fun allows(variant: GameVariant, collectionMode: String, skins: Boolean = false): Boolean =
            refusal(variant, collectionMode, skins) == null
    }
}
