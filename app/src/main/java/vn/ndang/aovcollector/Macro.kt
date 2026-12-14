package vn.ndang.aovcollector

import java.security.MessageDigest
import org.json.JSONObject

class Macro(val raw: String) {
    val json = JSONObject(raw)
    val name: String = json.getString("name")
    val target: String = json.getString("targetPackage")
    val orientation: String = json.optString("orientation", "landscape")
    val steps = json.getJSONArray("steps")
    val photoSteps: List<Int> by lazy { (0 until steps.length()).filter { steps.getJSONObject(it).getString("type") == "screenshot" } }

    /**
     * Photos step [i] takes: a "skills" step at least the four icons' tabs, more for five icons or other forms; a
     * "skins" step one per skin, about nine for a hero; an "items" step about two for each item of its tabs.
     */
    fun photos(i: Int): Int = steps.getJSONObject(i).let { s ->
        when (s.getString("type")) {
            "screenshot" -> 1
            "skills" -> if (s.optBoolean("detailOnly")) 4 else 8
            "skins" -> SkinReader.TYPICAL
            "items" -> ItemReader.photos(BuiltInMacros.itemTabs(s).size, BuiltInMacros.itemOptions(s))
            else -> 0
        }
    }

    val photoTotal: Int by lazy { (0 until steps.length()).sumOf { photos(it) } }

    /** True when the photo count can grow at run time, as with a "skills" step. */
    val photosVary: Boolean by lazy {
        (0 until steps.length()).any {
            steps.getJSONObject(it).getString("type") in
                setOf("skills", "skins", "ranking", "board", "chess", "pro-builds", "items", "event-invite")
        }
    }
    val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Timing ignores formatting and a learned card-position hint, which change between identical tasks. */
    val timingHash: String by lazy { RunTimes.profile(json) }

    init {
        require(name.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) { "Tên macro chỉ dùng chữ, số, _ và -" }
        require(target == "com.garena.game.kgvn") { "V1 chỉ hỗ trợ Liên Quân VN" }
        require(orientation in listOf("landscape", "portrait")) { "orientation không hợp lệ" }
        require(steps.length() in 1..20000) { "Cần 1–20000 bước" }
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i)
            when (s.getString("type")) {
                "tap" -> {
                    ratio(s, "x")
                    ratio(s, "y")
                }
                "swipe" -> {
                    listOf("x", "y", "toX", "toY").forEach { ratio(s, it) }
                    require(s.optLong("ms", 500) in 100..5000)
                }
                "wait" -> require(s.getLong("ms") in 0..60000) { "Thời gian chờ tối đa 60 giây" }
                "screenshot" -> require(s.getString("name").matches(Regex("[a-zA-Z0-9_-]{1,64}"))) { "Tên ảnh không hợp lệ" }
                "back" -> Unit
                "pick" -> require(s.getInt("index") in 0..9999) { "pick: index từ 0 đến 9999" }
                "find" -> {
                    if (s.optBoolean("sweep")) {
                        require(s.getString("key").matches(Regex("hero-\\d{3}"))) { "find: key là hero-001…" }
                    } else {
                        require(s.getString("name").trim().length in 1..40) { "find: cần tên tướng (tối đa 40 ký tự)" }
                        require(s.optInt("hint", -1) in -1..9999) { "find: hint từ -1 đến 9999" }
                    }
                    require(s.getInt("skipTo") in i + 1..steps.length()) { "find: skipTo phải là một bước sau nó" }
                }
                "enter" -> {
                    require(i == 0) { "enter chỉ dùng ở bước đầu" }
                    require(s.optString("to", "list") in setOf("list", "lobby")) { "enter: to là list hoặc lobby" }
                }
                "board" -> {
                    require(s.getInt("heroes") in 1..BuiltInMacros.ALL) { "board: số tướng từ 1 đến ${BuiltInMacros.ALL}" }
                    val tabs = s.getJSONArray("tabs")
                    require(tabs.length() > 0) { "board: chọn ít nhất một bảng" }
                    for (k in 0 until tabs.length()) {
                        val t = tabs.getJSONObject(k)
                        require(
                            BoardScreens.Tab.values().any {
                                it.slug == t.getString("tab")
                            } &&
                                t.getInt("top") in 1..BoardScreens.ALL
                        ) { "board: bảng không hợp lệ" }
                    }
                }
                "ranking" -> {
                    val combos = s.optJSONArray("combos")
                    if (combos != null) {
                        require(combos.length() > 0) { "ranking: chọn ít nhất một bảng" }
                        for (k in 0 until combos.length()) {
                            require(
                                RankScreens.COMBOS.any {
                                    it.slug == combos.getString(k)
                                }
                            ) { "ranking: bảng không hợp lệ" }
                        }
                    }
                }
                "skills" -> require(s.getString("prefix").matches(Regex("[a-zA-Z0-9_-]{1,40}"))) { "skills: prefix không hợp lệ" }
                "skins" -> require(s.getString("prefix").matches(Regex("[a-zA-Z0-9_-]{1,40}"))) { "skins: prefix không hợp lệ" }
                "event-invite" -> {
                    require(json.optString("collectionMode") == "event-invite" && name == "anniversary-invite") {
                        "event-invite: chỉ cho phép tác vụ sự kiện tích hợp"
                    }
                    require(steps.length() == 1 && i == 0) { "event-invite: chỉ dùng một bước" }
                    val keys = s.getJSONArray("accountKeys")
                    require(keys.length() in 1..EventInviteLedger.MAX_ACCOUNTS) { "event-invite: cần tài khoản đã chọn" }
                    val list = (0 until keys.length()).map { keys.getString(it) }
                    require(list.distinct().size == list.size && list.all { it.matches(Regex("[a-f0-9]{64}")) }) {
                        "event-invite: danh sách tài khoản trùng/không hợp lệ"
                    }
                    require(s.getString("codeFingerprint").matches(Regex("[a-f0-9]{64}"))) {
                        "event-invite: mã chương trình không hợp lệ"
                    }
                }
                "pro-builds" -> {
                    require(json.optString("collectionMode") == "pro-builds") { "pro-builds: không đúng chế độ" }
                    require(s.getInt("heroes") in 1..BuiltInMacros.ALL) { "pro-builds: số tướng không hợp lệ" }
                    require(s.optInt("combos", ProSimpleReader.MAX) in 1..BuiltInMacros.ALL) { "pro-builds: số combo không hợp lệ" }
                }
                "items" -> {
                    require(json.optString("collectionMode") == "items") { "items: không đúng chế độ" }
                    val tabs = s.getJSONArray("tabs")
                    require(tabs.length() in 1..ItemScreens.TABS.size) { "items: chọn ít nhất một tab" }
                    val list = (0 until tabs.length()).map { tabs.getString(it) }
                    require(list.distinct().size == list.size && list.all { t -> ItemScreens.TABS.any { it.slug == t } }) {
                        "items: tab không hợp lệ"
                    }
                }
                "chess" -> {
                    require(json.optString("collectionMode") == "chess") { "chess: không đúng chế độ" }
                    require((json.optJSONArray("chessTopics")?.length() ?: 0) in 1..ChessWiki.TOPICS.size) {
                        "chess: phải chọn ít nhất một mục"
                    }
                    ChessWiki.Options(
                        (0 until json.getJSONArray("chessTopics").length()).map {
                            json.getJSONArray("chessTopics").getString(it)
                        }.toSet()
                    )
                }
                else -> error("Bước ${i + 1}: type không hỗ trợ")
            }
        }
    }

    private fun ratio(s: JSONObject, k: String) {
        require(s.getDouble(k).isFinite() && s.getDouble(k) in 0.0..1.0) { "$k phải từ 0 đến 1" }
    }
}

/** Coordinates calibrated from the user's 2400x1080 VN hero menu. */
object BuiltInMacros {
    /** Bump when the generated steps change; selected built-in macros are then regenerated with the same settings. */
    const val VERSION = 11

    /** "Tất cả": more cards than the game has; the run stops at the end of the list. */
    const val ALL = 300

    /**
     * One guarded, checkpointed event-code run across an ordered list of separate accounts, for the event [recipe]
     * describes (Thập kỷ chung sức unless another is chosen). The recipe holds names shown in the game, never the code.
     */
    fun eventInvite(accountKeys: List<String>, codeFingerprint: String, recipe: EventCodeRecipe = EventCodeRecipe.Anniversary): String {
        require(
            accountKeys.isNotEmpty() &&
                accountKeys.size <= EventInviteLedger.MAX_ACCOUNTS &&
                accountKeys.distinct().size == accountKeys.size &&
                accountKeys.all { it.matches(Regex("[0-9a-f]{64}")) }
        )
        require(codeFingerprint.matches(Regex("[0-9a-f]{64}")))
        val action = JSONObject().put("type", "event-invite")
            .put("accountKeys", org.json.JSONArray(accountKeys))
            .put("codeFingerprint", codeFingerprint)
            .put("recipe", recipe.json())
        // The task's internal name for every event: the entry policy and the checks above know it by this name.
        return JSONObject().put("name", "anniversary-invite")
            .put("eventRecipe", recipe.json())
            .put("targetPackage", "com.garena.game.kgvn")
            .put("orientation", "landscape")
            .put("collectionMode", "event-invite")
            .put("accountCount", accountKeys.size)
            .put("builtinVersion", VERSION)
            .put("steps", org.json.JSONArray().put(action)).toString(2)
    }

    /** The event an event-code macro or its step is for; Thập kỷ chung sức for macros older than the choice. */
    fun eventRecipe(json: JSONObject): EventCodeRecipe = EventCodeRecipe.from(
        json.optJSONObject("eventRecipe") ?: json.optJSONObject("recipe")
            ?: json.optJSONArray("steps")?.optJSONObject(0)?.optJSONObject("recipe")
    )

    /**
     * Đề cử Pro for every hero: [combos] recommendations each applied and photographed ([ALL]: every one listed).
     * Preparation-only collection. Never launches, signs in, or reads account data.
     */
    fun proBuilds(heroes: Int = ALL, combos: Int = ProSimpleReader.MAX): String {
        require(heroes in 1..ALL && combos in 1..ALL)
        return JSONObject().put("name", "pro-builds").put("targetPackage", "com.garena.game.kgvn")
            .put("orientation", "landscape").put("collectionMode", "pro-builds")
            .put("heroCount", heroes).put("proCombos", combos).put("builtinVersion", VERSION)
            .put(
                "steps",
                org.json.JSONArray().put(JSONObject().put("type", "pro-builds").put("heroes", heroes).put("combos", combos))
            )
            .toString(2)
    }

    /** Combos a Đề cử Pro macro or its step takes per hero; five for macros older than the choice. */
    fun proCombos(json: JSONObject) = json.optInt("proCombos", json.optInt("combos", ProSimpleReader.MAX)).coerceIn(1, ALL)

    /**
     * [fast] shortens the waits after taps (tab switches most); [detailOnly] skips the summary ("Tóm tắt")
     * shots of the passive and skills; [directSkills] taps the next skill icon while a skill panel is open,
     * which switches the panel, and closes it only after the last skill; the skills are read from the hero page
     * at run time ([SkillReader]), with heroes' other forms. [openGame], for the list only, starts with
     * an "enter" step that opens the game and goes through its popups to the All-heroes list ([GameEntry]);
     * there [checkAccount] makes sure the saved test account is in play, and [traceEntry] keeps each step for
     * review. All stay off unless chosen (the trace is on by default), so the default steps do not change.
     * [skins] photographs each hero's skins instead of its pages ([SkinReader]); the skill options do not apply.
     */
    fun create(
        heroName: String,
        count: Int = 1,
        batch: Boolean = false,
        fast: Boolean = false,
        detailOnly: Boolean = false,
        directSkills: Boolean = false,
        openGame: Boolean = false,
        checkAccount: Boolean = false,
        traceEntry: Boolean = true,
        skins: Boolean = false
    ): String {
        require(count in 1..ALL)
        val steps = org.json.JSONArray()
        val hero = Hero(steps, fast, detailOnly && !skins, directSkills && !skins, skins)
        val entering = batch && openGame
        if (entering) steps.put(JSONObject().put("type", "enter"))
        hero.waitFor(if (entering) 1000 else 3000)
        if (!batch) {
            hero.collect("hero")
        } else {
            for (i in 0 until count) {
                // "pick" scrolls the list by measured amounts and taps card i; the run ends early at the end of the list.
                steps.put(JSONObject().put("type", "pick").put("index", i))
                hero.waitFor(if (fast) 2000 else 2700)
                hero.collect("hero-%03d".format(i + 1))
                hero.back()
            }
        }
        val safeName = heroName.trim().take(80)
        return JSONObject().put("name", if (batch) "batch-heroes" else "single-hero")
            .put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put("collectionMode", if (batch) "all" else "single").put("heroName", safeName)
            .put(
                "heroCount",
                if (batch) count else 1
            ).put("fast", fast).put("detailOnly", hero.detailOnly).put("directSkills", hero.directSkills).put("openGame", entering).put(
                "checkAccount",
                entering && checkAccount
            ).put("traceEntry", traceEntry)
            // Only on skin runs, so the steps and timings of the hero runs stay as they were.
            .apply { if (skins) put("skins", true) }
            .put("builtinVersion", VERSION).put("steps", steps).toString(2)
    }

    /**
     * The steps that photograph the hero page open: overview, attributes, then the skills read at run time; or, for
     * [skins], only the skins, each read and photographed at run time on the page's "Tr.phục" tab.
     */
    private class Hero(
        val steps: org.json.JSONArray,
        val fast: Boolean,
        val detailOnly: Boolean,
        val directSkills: Boolean,
        val skins: Boolean = false
    ) {
        val settle = if (fast) 600 else 900

        fun waitFor(ms: Int = settle) {
            steps.put(JSONObject().put("type", "wait").put("ms", ms))
        }

        fun tap(x: Double, y: Double, id: String, ms: Int = settle) {
            steps.put(JSONObject().put("type", "tap").put("x", x).put("y", y).put("calibrationId", id))
            waitFor(ms)
        }

        fun shot(name: String) {
            steps.put(JSONObject().put("type", "screenshot").put("name", name))
        }

        fun collect(prefix: String) {
            if (skins) {
                steps.put(JSONObject().put("type", "skins").put("prefix", prefix))
                return
            }
            tap(.60, .82, "hero.v1.overview")
            shot("$prefix-overview")
            tap(.095, .89, "hero.v1.attributes.open")
            tap(.125, .765, "hero.v1.attributes.tab")
            waitFor(600)
            shot("$prefix-attributes")
            tap(.60, .82, "hero.v1.overview")
            tap(.60, .82, "hero.v1.overview")
            // The skill row is read on the phone: four or five icons, and the other forms behind a ↻ button ([SkillReader]).
            steps.put(
                JSONObject().put(
                    "type",
                    "skills"
                ).put("prefix", prefix).put("detailOnly", detailOnly).put("directSkills", directSkills).put("fast", fast)
            )
        }

        /** Back from the hero page to the list. */
        fun back() {
            tap(HeroGrid.BACK_X, HeroGrid.BACK_Y, "hero.v1.back")
            waitFor(if (fast) 1000 else 1400)
        }
    }

    /**
     * Heroes by name ([names]), taken as one pass down the All-heroes list meets them ([HeroSweep]): block hero-001 is
     * the first of them on the list, whatever order they were typed in, and its "find" step ("sweep") reads the names
     * on each screen on the way. Places saved from earlier runs are not followed: they may be another account's, in
     * another order (the user's run of 35 dragged up and down between them and stopped at the 10th). A hero not on
     * the list is skipped: its block's "find" step jumps to the next block ("skipTo"). Options as for the list ([create]).
     */
    fun named(
        names: List<String>,
        fast: Boolean = false,
        detailOnly: Boolean = false,
        directSkills: Boolean = false,
        openGame: Boolean = false,
        checkAccount: Boolean = false,
        traceEntry: Boolean = true,
        skins: Boolean = false
    ): String {
        // A name the sweep would read as one before it ("Supenman" after "Superman") would take that hero twice.
        val heroes = names.map { it.trim() }.filter { it.isNotEmpty() }.fold(ArrayList<String>()) { kept, name ->
            val slug = HeroNames.slug(name)
            if (kept.none { HeroFinder.same(HeroNames.slug(it), slug) }) kept += name
            kept
        }
        require(heroes.size in 1..ALL) { "Chọn ít nhất một tướng" }
        require(heroes.all { it.length <= 40 }) { "Tên tướng tối đa 40 ký tự" }
        val steps = org.json.JSONArray()
        val hero = Hero(steps, fast, detailOnly && !skins, directSkills && !skins, skins)
        if (openGame) steps.put(JSONObject().put("type", "enter"))
        hero.waitFor(if (openGame) 1000 else 3000)
        for (i in heroes.indices) {
            val key = "hero-%03d".format(i + 1)
            val find = JSONObject().put("type", "find").put("sweep", true).put("key", key)
            steps.put(find)
            hero.waitFor(if (fast) 2000 else 2700)
            hero.collect(key)
            hero.back()
            find.put("skipTo", steps.length())
        }
        return JSONObject().put("name", "named-heroes")
            .put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put("collectionMode", "pick").put("sweep", true)
            .put("heroName", heroes.joinToString(", ").take(80)).put("heroNames", org.json.JSONArray(heroes))
            .put(
                "heroCount",
                heroes.size
            ).put("fast", fast).put("detailOnly", hero.detailOnly).put("directSkills", hero.directSkills).put("openGame", openGame).put(
                "checkAccount",
                openGame && checkAccount
            ).put("traceEntry", traceEntry)
            // Only on skin runs, so the steps and timings of the hero runs stay as they were.
            .apply { if (skins) put("skins", true) }
            .put("builtinVersion", VERSION).put("steps", steps).toString(2)
    }

    /** The names a macro of heroes by name asks for, in order. */
    fun heroNames(json: JSONObject): List<String> {
        val a =
            json.optJSONArray("heroNames") ?: return emptyList()
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    }

    /**
     * The hero statistics ([RankingReader]) for the tables named in [combos] ([RankScreens.Combo.slug]): with
     * [openGame], the game is opened and left at the lobby first, as for the list ([checkAccount], [traceEntry] the same).
     */
    fun ranking(
        openGame: Boolean = false,
        checkAccount: Boolean = false,
        traceEntry: Boolean = true,
        combos: List<String> = RankScreens.COMBOS.map { it.slug }
    ): String {
        require(combos.isNotEmpty()) { "Chọn ít nhất một bảng" }
        val steps = org.json.JSONArray()
        if (openGame) steps.put(JSONObject().put("type", "enter").put("to", "lobby"))
        steps.put(JSONObject().put("type", "wait").put("ms", if (openGame) 1000 else 3000))
        steps.put(JSONObject().put("type", "ranking").put("combos", org.json.JSONArray(combos)))
        return JSONObject().put("name", "hero-ranking").put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put(
                "collectionMode",
                "ranking"
            ).put("heroName", "").put("openGame", openGame).put("checkAccount", openGame && checkAccount).put("traceEntry", traceEntry)
            .put("rankCombos", org.json.JSONArray(combos)).put("builtinVersion", VERSION).put("steps", steps).toString(2)
    }

    /**
     * The players' ranking of each hero, "Chiến khu" ([BoardReader]): [heroes] of "Chọn tướng" in order, the tabs
     * [wanted], each down to its top players. With [openGame], the game is opened and left at the lobby first, as for
     * the list ([checkAccount], [traceEntry] the same).
     */
    fun board(
        openGame: Boolean = false,
        checkAccount: Boolean = false,
        traceEntry: Boolean = true,
        heroes: Int = ALL,
        wanted: List<BoardScreens.Want> = BoardScreens.DEFAULT,
        players: Boolean = true
    ): String {
        require(heroes in 1..ALL && wanted.isNotEmpty())
        val tabs = org.json.JSONArray()
        wanted.forEach { tabs.put(JSONObject().put("tab", it.tab.slug).put("top", it.top)) }
        val steps = org.json.JSONArray()
        if (openGame) steps.put(JSONObject().put("type", "enter").put("to", "lobby"))
        steps.put(JSONObject().put("type", "wait").put("ms", if (openGame) 1000 else 3000))
        steps.put(JSONObject().put("type", "board").put("heroes", heroes).put("tabs", tabs).put("players", players))
        return JSONObject().put("name", "hero-board").put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put("collectionMode", "board").put("heroName", "").put("heroCount", heroes).put("boardTabs", tabs)
            .put("boardPlayers", players)
            .put("openGame", openGame).put("checkAccount", openGame && checkAccount).put("traceEntry", traceEntry)
            .put("builtinVersion", VERSION).put("steps", steps).toString(2)
    }

    /**
     * Every item of the shop's [tabs] ([ItemScreens.TABS] slugs), "Trang bị" ([ItemReader]): reached from the lobby
     * through any hero's Chuẩn bị. [text] drags a long text up for the rest; [details] opens "Chi tiết đồ" of each item.
     * With [openGame], the game is opened and left at the lobby first ([checkAccount], [traceEntry] as for the list).
     */
    fun items(
        openGame: Boolean = false,
        checkAccount: Boolean = false,
        traceEntry: Boolean = true,
        tabs: List<String> = ItemScreens.TABS.map { it.slug },
        text: Boolean = true,
        details: Boolean = true
    ): String {
        require(tabs.isNotEmpty()) { "Chọn ít nhất một tab" }
        // In the shop's order, whatever order they were chosen in.
        val ordered = ItemScreens.TABS.map { it.slug }.filter { it in tabs }
        val steps = org.json.JSONArray()
        if (openGame) steps.put(JSONObject().put("type", "enter").put("to", "lobby"))
        steps.put(JSONObject().put("type", "wait").put("ms", if (openGame) 1000 else 1500))
        steps.put(JSONObject().put("type", "items").put("tabs", org.json.JSONArray(ordered)).put("text", text).put("details", details))
        return JSONObject().put("name", "item-shop").put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put("collectionMode", "items").put("heroName", "").put("itemTabs", org.json.JSONArray(ordered))
            .put("itemText", text).put("itemDetails", details)
            .put("openGame", openGame).put("checkAccount", openGame && checkAccount).put("traceEntry", traceEntry)
            .put("builtinVersion", VERSION).put("steps", steps).toString(2)
    }

    /** The shop tabs ([ItemScreens.TABS] indexes, in their order) an item macro or its step asks for; all when it names none. */
    fun itemTabs(json: JSONObject): List<Int> {
        val names = json.optJSONArray("itemTabs") ?: json.optJSONArray("tabs") ?: return ItemScreens.TABS.indices.toList()
        val wanted = (0 until names.length()).map { names.optString(it) }.toSet()
        return ItemScreens.TABS.indices.filter { ItemScreens.TABS[it].slug in wanted }.ifEmpty { ItemScreens.TABS.indices.toList() }
    }

    /** What an item macro or its step does for each item; both on when it says nothing. */
    fun itemOptions(json: JSONObject) = ItemReader.Options(
        json.optBoolean("itemText", json.optBoolean("text", true)),
        json.optBoolean("itemDetails", json.optBoolean("details", true))
    )

    /** Selectable Cờ Liên Quân encyclopedia: no section is implicitly collected. */
    fun chess(options: ChessWiki.Options): String {
        val steps = org.json.JSONArray()
        if (options.openGame) steps.put(JSONObject().put("type", "enter").put("to", "lobby"))
        steps.put(JSONObject().put("type", "wait").put("ms", if (options.openGame) 1000 else 1500))
        steps.put(JSONObject().put("type", "chess"))
        return JSONObject().put("name", "chess-wiki")
            .put("targetPackage", "com.garena.game.kgvn").put("orientation", "landscape")
            .put("collectionMode", "chess").put("heroName", "")
            .put("fast", options.fast).put("chessQuick", options.quick)
            .put("chessTopics", org.json.JSONArray(options.topics().map { it.key }))
            .put("chessHeroDetails", options.heroDetails)
            .put("chessSynergyDetails", options.synergyDetails).put("chessEquipmentDetails", options.equipmentDetails)
            .put("chessNativeGroups", org.json.JSONArray(options.nativeGroups.sorted()))
            .put("openGame", options.openGame).put("checkAccount", options.openGame && options.checkAccount)
            .put("traceEntry", options.traceEntry).put("builtinVersion", VERSION)
            .put("steps", steps).toString(2)
    }

    fun chessOptions(json: JSONObject): ChessWiki.Options {
        val a = json.getJSONArray("chessTopics")
        return ChessWiki.Options(
            (0 until a.length()).map { a.getString(it) }.toSet(),
            json.optBoolean("openGame"), json.optBoolean("checkAccount"), json.optBoolean("traceEntry", true),
            json.optBoolean("chessHeroDetails"),
            json.optBoolean("chessSynergyDetails"), json.optBoolean("chessEquipmentDetails"),
            (json.optJSONArray("chessNativeGroups")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()),
            json.optBoolean("fast", true),
            // Macros from before v0.13.45 have no choice saved: they get the fast capture too.
            json.optBoolean("chessQuick", true)
        )
    }

    /** The tabs a Chiến khu macro or its step asks for, with their top players; the default when it names none. */
    fun boardWants(json: JSONObject): List<BoardScreens.Want> {
        val tabs = json.optJSONArray("boardTabs") ?: json.optJSONArray("tabs") ?: return BoardScreens.DEFAULT
        return (0 until tabs.length()).mapNotNull { k ->
            tabs.optJSONObject(k)?.let { t ->
                BoardScreens.Tab.values().firstOrNull {
                    it.slug ==
                        t.optString("tab")
                }?.let { BoardScreens.Want(it, t.optInt("top", BoardScreens.defaultTop(it))) }
            }
        }
            .ifEmpty { BoardScreens.DEFAULT }
    }

    /** Whether a Chiến khu macro or its step opens each top player's page and picture; macros older than it do too. */
    fun boardPlayers(json: JSONObject) = json.optBoolean("boardPlayers", json.optBoolean("players", true))

    /** The tables a ranking macro asks for, all when it names none. */
    fun rankCombos(json: JSONObject): List<RankScreens.Combo> {
        val names =
            json.optJSONArray("rankCombos") ?: json.optJSONArray("combos") ?: return RankScreens.COMBOS
        val wanted = (0 until names.length()).map { names.getString(it) }.toSet()
        return RankScreens.COMBOS.filter { it.slug in wanted }.ifEmpty { RankScreens.COMBOS }
    }

    /**
     * Rough seconds per hero, read from the steps themselves: every wait, plus typical times measured for a tap
     * (hiding the panel first), a screenshot and finding the card in the list.
     */
    fun secondsPerHero(batch: Boolean, fast: Boolean, detailOnly: Boolean, directSkills: Boolean, skins: Boolean = false): Double {
        val steps = JSONObject(create("", 1, batch, fast, detailOnly, directSkills, skins = skins)).getJSONArray("steps")
        // Step 0 is the wait before the run starts, once per run.
        return (1 until steps.length()).sumOf { i ->
            val s = steps.getJSONObject(i)
            when (s.getString("type")) {
                "wait" -> s.getLong("ms") / 1000.0
                "tap" -> .28
                "screenshot" -> .45
                "pick" -> 1.5
                "find" -> 3.0
                // Four icons; heroes with five icons or other forms take longer.
                "skills" -> SkillReader.seconds(SkillReader.Options(detailOnly, directSkills, fast))
                "skins" -> SkinReader.seconds()
                else -> 0.0
            }
        }
    }
}
