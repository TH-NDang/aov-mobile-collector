package vn.ndang.aovcollector

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import java.io.File

object Ui {
    /** The colours of one look of the app: text, accent, surfaces and the colours of states. */
    class Palette(
        val ink: Int,
        val muted: Int,
        val accent: Int,
        val accentFill: Int,
        val onAccent: Int,
        val pale: Int,
        val canvas: Int,
        val surface: Int,
        val border: Int,
        val danger: Int,
        val dangerPale: Int,
        val success: Int,
        val warning: Int,
        val media: Int
    )

    // One hue only (owner 2026-12-19): ink on paper, greys for the rest. Red is kept for deleting and errors.
    val LIGHT =
        Palette(
            ink = Color.rgb(22, 23, 27),
            muted = Color.rgb(107, 110, 118),
            accent = Color.rgb(22, 23, 27),
            accentFill = Color.rgb(22, 23, 27),
            onAccent = Color.WHITE,
            pale = Color.rgb(236, 237, 239),
            canvas = Color.rgb(245, 245, 246),
            surface = Color.WHITE,
            border = Color.rgb(227, 228, 231),
            danger = Color.rgb(176, 40, 52),
            dangerPale = Color.rgb(250, 236, 238),
            success = Color.rgb(22, 23, 27),
            warning = Color.rgb(107, 110, 118),
            media = Color.rgb(18, 19, 22)
        )

    // Dark: near-black surfaces and light grey ink; the same one-hue look as [LIGHT].
    val DARK =
        Palette(
            ink = Color.rgb(237, 237, 239),
            muted = Color.rgb(141, 144, 152),
            accent = Color.rgb(237, 237, 239),
            accentFill = Color.rgb(237, 237, 239),
            onAccent = Color.rgb(17, 18, 22),
            pale = Color.rgb(36, 37, 42),
            canvas = Color.rgb(14, 15, 18),
            surface = Color.rgb(24, 25, 29),
            border = Color.rgb(44, 45, 51),
            danger = Color.rgb(240, 120, 130),
            dangerPale = Color.rgb(58, 30, 34),
            success = Color.rgb(237, 237, 239),
            warning = Color.rgb(141, 144, 152),
            media = Color.rgb(6, 6, 8)
        )

    /** The look of the screens being built; set by [use]. */
    @Volatile var colors = LIGHT
    val ink get() = colors.ink
    val muted get() = colors.muted
    val accent get() = colors.accent
    val pale get() = colors.pale
    val canvas get() = colors.canvas
    val surface get() = colors.surface
    val border get() = colors.border
    val danger get() = colors.danger
    val success get() = colors.success
    val warning get() = colors.warning
    val media get() = colors.media

    /** "Giao diện": follow the phone, or always light or dark. */
    enum class Theme(val key: String, val label: String) { SYSTEM("system", "Theo hệ thống"), LIGHT("light", "Sáng"), DARK("dark", "Tối") }

    fun theme(c: Context) =
        Theme.values().firstOrNull { it.key == c.getSharedPreferences("ui", Context.MODE_PRIVATE).getString("theme", null) } ?: Theme.SYSTEM

    fun setTheme(c: Context, t: Theme) {
        c.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putString("theme", t.key).apply()
    }

    fun dark(c: Context) = when (theme(c)) {
        Theme.LIGHT -> false
        Theme.DARK -> true
        Theme.SYSTEM -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    /** Takes the look chosen for [c] for the views built next; true when dark. */
    fun use(c: Context): Boolean {
        val d = dark(c)
        colors = if (d) DARK else LIGHT
        return d
    }

    /**
     * Builds [block]'s views in the dark look of everything shown over the game (the panel, the box beside it), then
     * puts back the look the app's own screens use.
     */
    inline fun <T> overGame(block: () -> T): T {
        val before = colors
        colors = DARK
        try {
            return block()
        } finally {
            colors = before
        }
    }

    /** The window theme of the look chosen: dialogs and controls take its accent. */
    fun windowTheme(c: Context) = if (dark(c)) R.style.Theme_Collector_Dark else R.style.Theme_Collector_Light

    fun dp(c: Context, n: Int) = (n * c.resources.displayMetrics.density).toInt()

    fun shape(color: Int, radius: Int = 18, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(1, stroke)
    }

    fun stack(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun card(c: Context) = stack(c).apply {
        setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16))
        background = shape(surface, dp(c, 20), border)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(c, 14) }
    }

    fun text(c: Context, value: String, size: Float = 15f, color: Int = ink, bold: Boolean = false) = TextView(c).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(dp(c, 3).toFloat(), 1f)
        setPadding(0, dp(c, 4), 0, dp(c, 5))
    }

    /** A small heading over a group of a form's fields. */
    fun section(c: Context, value: String) = text(c, value.uppercase(), 11f, muted, true).apply {
        letterSpacing = .08f
        setPadding(0, dp(c, 14), 0, dp(c, 2))
    }

    private fun checkedColors(on: Int, off: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(on, off)
    )

    private fun ripple(c: Context, shape: Drawable?, radius: Int) = RippleDrawable(
        ColorStateList.valueOf(Color.argb(if (colors === DARK) 40 else 24, Color.red(ink), Color.green(ink), Color.blue(ink))),
        shape,
        shape(Color.WHITE, radius)
    )

    /** An icon the size of a thumb with its name for screen readers; [tint] defaults to the ink. */
    fun iconButton(c: Context, icon: Int, description: String, tint: Int = ink, action: () -> Unit) = ImageButton(c).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = description
        tooltipText = description
        val pad = dp(c, 11)
        setPadding(pad, pad, pad, pad)
        background = ripple(c, null, dp(c, 12))
        minimumWidth = dp(c, 44)
        minimumHeight = dp(c, 44)
        setOnClickListener { action() }
    }

    /** A line that opens another page: its name, a value at the right (a count, the choice made) and ›. */
    fun navRow(c: Context, label: String, value: String? = null, icon: Int? = null, action: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(c, 48)
        isClickable = true
        isFocusable = true
        background = ripple(c, null, dp(c, 10))
        contentDescription = label
        if (icon != null) {
            addView(
                ImageView(c).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(ink)
                },
                LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)).apply { marginEnd = dp(c, 14) }
            )
        }
        addView(
            text(c, label, 15f).apply {
                setPadding(0, 0, 0, 0)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        if (!value.isNullOrEmpty()) {
            addView(
                text(c, value, 13f, muted).apply {
                    setPadding(dp(c, 8), 0, dp(c, 4), 0)
                    maxLines = 1
                }
            )
        }
        addView(
            ImageView(c).apply {
                setImageResource(R.drawable.ic_panel_next)
                imageTintList = ColorStateList.valueOf(muted)
            },
            LinearLayout.LayoutParams(dp(c, 16), dp(c, 16))
        )
        setOnClickListener { action() }
    }

    /** An on/off line: the label is the switch's own text, so the whole line is one control. */
    fun toggle(c: Context, label: String, on: Boolean, change: (Boolean) -> Unit) = Switch(c).apply {
        text = label
        textSize = 15f
        setTextColor(ink)
        isChecked = on
        showText = false
        minHeight = dp(c, 48)
        // On reads as lit: a white knob on a light track over the game, a white knob on an ink track on paper. The
        // track is drawn here: Android's own lays its colour at a third, which left the "on" track dark.
        thumbTintList = checkedColors(Color.WHITE, if (colors === DARK) Color.rgb(132, 134, 142) else Color.WHITE)
        val dark = colors === DARK
        val track =
            checkedColors(
                if (dark) Color.rgb(176, 178, 186) else colors.accentFill,
                if (dark) Color.rgb(54, 56, 63) else Color.rgb(200, 202, 207)
            )
        trackDrawable =
            GradientDrawable().apply {
                cornerRadius = dp(c, 7).toFloat()
                setSize(dp(c, 36), dp(c, 14))
                color = track
            }
        trackTintList = null
        setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    private val glyphFits = java.util.WeakHashMap<Button, View.OnLayoutChangeListener>()

    /** An icon before a button's word, the two together in the middle of the button. Call again when the word changes. */
    fun glyph(button: Button, icon: Int, color: Int, size: Int = 16, gap: Int = 6) {
        val c = button.context
        val d = c.getDrawable(icon)?.mutate()?.apply {
            setTint(color)
            setBounds(0, 0, dp(c, size), dp(c, size))
        }
        button.setCompoundDrawables(d, null, null, null)
        button.compoundDrawablePadding = dp(c, gap)
        button.gravity = Gravity.CENTER
        if (button !in glyphFits) {
            val fit = View.OnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) button.post { fitGlyph(button) } }
            button.addOnLayoutChangeListener(fit)
            glyphFits[button] = fit
        }
        fitGlyph(button)
    }

    /** Equal room on both sides of the icon and word, rather than the icon at the edge and the word apart from it. */
    private fun fitGlyph(button: Button) {
        val d = button.compoundDrawables[0] ?: return
        if (button.width == 0) return
        val content = d.bounds.width() + button.compoundDrawablePadding + button.paint.measureText(button.text.toString())
        val side = ((button.width - content) / 2f).toInt().coerceAtLeast(dp(button.context, 8))
        if (button.paddingLeft != side ||
            button.paddingRight != side
        ) {
            button.setPadding(side, button.paddingTop, side, button.paddingBottom)
        }
    }

    /** One choice among a few, side by side; the chosen one is filled. Each is a radio button for screen readers. */
    fun segmented(c: Context, labels: List<String>, selected: Int, change: (Int) -> Unit) = RadioGroup(c).apply {
        orientation = RadioGroup.HORIZONTAL
        val pad = dp(c, 3)
        setPadding(pad, pad, pad, pad)
        background = shape(pale, dp(c, 11))
        labels.forEachIndexed { i, label ->
            addView(
                RadioButton(c).apply {
                    id = View.generateViewId()
                    text = label
                    textSize = 13f
                    buttonDrawable = null
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(checkedColors(colors.onAccent, muted))
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_checked), shape(colors.accentFill, dp(c, 8)))
                        addState(intArrayOf(), shape(Color.TRANSPARENT, dp(c, 8)))
                    }
                    setPadding(dp(c, 6), 0, dp(c, 6), 0)
                    isChecked = i == selected
                },
                RadioGroup.LayoutParams(0, dp(c, 36), 1f).apply { if (i > 0) marginStart = pad }
            )
        }
        setOnCheckedChangeListener { group, id ->
            val i = (0 until group.childCount).indexOfFirst { group.getChildAt(it).id == id }
            if (i >= 0) change(i)
        }
    }

    /** Picks [i] in a group made by [segmented]. */
    fun segment(group: RadioGroup, i: Int) {
        (group.getChildAt(i) as? RadioButton)?.isChecked = true
    }

    /** The index chosen in a group made by [segmented]. */
    fun segmentOf(group: RadioGroup) = (0 until group.childCount).indexOfFirst { (group.getChildAt(it) as? RadioButton)?.isChecked == true }

    /** A rounded toggle for a set of choices ([FlowRow]): filled when chosen. A check box for screen readers. */
    fun choice(c: Context, label: String, on: Boolean, change: ((Boolean) -> Unit)? = null) = CheckBox(c).apply {
        text = label
        textSize = 13f
        buttonDrawable = null
        gravity = Gravity.CENTER
        isChecked = on
        setTextColor(checkedColors(colors.onAccent, ink))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), shape(colors.accentFill, dp(c, 16)))
            addState(
                intArrayOf(),
                shape(
                    Color.TRANSPARENT,
                    dp(c, 16),
                    if (colors ===
                        DARK
                    ) {
                        Color.rgb(70, 72, 80)
                    } else {
                        Color.rgb(205, 207, 212)
                    }
                )
            )
        }
        minHeight = dp(c, 34)
        minimumHeight = dp(c, 34)
        setPadding(dp(c, 13), 0, dp(c, 13), 0)
        if (change != null) setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    /** A tick on a line of its own, such as a name in a list: the label is the box's own text. */
    fun checkRow(c: Context, label: String, on: Boolean, change: ((Boolean) -> Unit)? = null) = CheckBox(c).apply {
        text = label
        textSize = 15f
        setTextColor(ink)
        buttonTintList = checkedColors(ink, muted)
        isChecked = on
        minHeight = dp(c, 44)
        minimumHeight = dp(c, 44)
        if (change != null) setOnCheckedChangeListener { _, checked -> change(checked) }
    }

    /** A watcher that only cares about the text once it changed. */
    fun afterText(changed: () -> Unit) = object : android.text.TextWatcher {
        override fun afterTextChanged(s: android.text.Editable?) = changed()

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    }

    /** A thin line between groups. */
    fun divider(c: Context) = View(c).apply {
        setBackgroundColor(border)
        layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(c, 1) / 2))
    }

    /** A small rounded label, such as a run's state, in [color] on a faint wash of it. */
    fun chip(c: Context, value: String, color: Int) = TextView(c).apply {
        text = value
        textSize = 11f
        setTextColor(color)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = shape(Color.argb(if (colors === DARK) 46 else 28, Color.red(color), Color.green(color), Color.blue(color)), dp(c, 9))
        setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 3))
        includeFontPadding = false
    }

    fun button(c: Context, value: String, primary: Boolean = false, dangerous: Boolean = false, action: () -> Unit) = Button(c).apply {
        text = value
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(
            if (primary) {
                colors.onAccent
            } else if (dangerous) {
                danger
            } else {
                accent
            }
        )
        background = shape(
            if (primary) {
                colors.accentFill
            } else if (dangerous) {
                colors.dangerPale
            } else {
                pale
            },
            dp(c, 13)
        )
        stateListAnimator = null
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(c, 12), 0, dp(c, 12), 0)
        layoutParams = LinearLayout.LayoutParams(-1, dp(c, 48)).apply { topMargin = dp(c, 10) }
        setOnClickListener { action() }
    }

    fun field(c: Context, hintText: String, value: String = "", numeric: Boolean = false) = EditText(c).apply {
        hint = hintText
        setText(value)
        textSize = 16f
        setTextColor(ink)
        setHintTextColor(muted)
        setSingleLine(true)
        setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
        background = shape(canvas, dp(c, 12), border)
        if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER
        layoutParams = LinearLayout.LayoutParams(-1, dp(c, 52)).apply {
            topMargin = dp(c, 8)
            bottomMargin = dp(c, 8)
        }
    }
}

object MacroStore {
    fun current(c: Context) = File(c.filesDir, "macro.json")

    fun archive(c: Context, raw: String) {
        val m = Macro(raw)
        val folder = File(c.filesDir, "macros").apply { mkdirs() }
        File(folder, "${m.hash}.json").writeText(raw)
    }

    fun saved(c: Context): List<File> = File(c.filesDir, "macros").listFiles()?.filter {
        it.extension == "json"
    }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun title(m: Macro): String = when (m.json.optString("collectionMode")) {
        "single", "all", "pick" -> if (m.json.optBoolean("skins")) "Trang phục tướng" else "Lấy thông tin tướng"
        "ranking" -> "Thống kê tướng"
        "board" -> "Chiến khu"
        "chess" -> "Cờ Liên Quân · Bách khoa"
        "items" -> "Trang bị"
        "event-invite" -> "Sự kiện · Nhập mã nhiều tài khoản"
        else -> m.name // Imported macro: show its real name, not the generic "Macro đã nhập".
    }

    /** One short line under the task's name on the panel: whom or what a run takes. */
    fun brief(m: Macro): String = when (m.json.optString("collectionMode")) {
        "all" -> if (m.json.optInt("heroCount", 1) >= BuiltInMacros.ALL) "Tất cả tướng" else "${m.json.optInt("heroCount", 1)} tướng đầu"
        "pick" -> BuiltInMacros.heroNames(m.json).let { n ->
            if (n.size <= 2) n.joinToString(", ") else "${n.size} tướng · ${n.take(2).joinToString(", ")}…"
        }
        "single" -> m.json.optString("heroName", "").ifBlank { "Tướng đang mở" }
        "ranking" -> "${BuiltInMacros.rankCombos(m.json).size} bảng"
        "board" -> BuiltInMacros.boardWants(m.json).let { wants ->
            val top = wants.firstOrNull { it.tab != BoardScreens.Tab.TOP }?.top
            "${wants.size} bảng" + when {
                top == null -> ""
                top >= BoardScreens.ALL -> " · hết danh sách"
                else -> " · top $top"
            } + if (BuiltInMacros.boardPlayers(m.json)) " · mở người chơi" else ""
        }
        "items" -> BuiltInMacros.itemTabs(m.json).size.let { if (it == ItemScreens.TABS.size) "Cả $it tab" else "$it tab" }
        "chess" -> "${m.json.optJSONArray("chessTopics")?.length() ?: 0} mục"
        "pro-builds" -> BuiltInMacros.proCombos(m.json).let { if (it >= BuiltInMacros.ALL) "Mọi combo" else "$it combo mỗi tướng" }
        "event-invite" -> "${m.json.optInt("accountCount", 0)} tài khoản"
        else -> ""
    }

    fun description(m: Macro): String = when (m.json.optString("collectionMode")) {
        "board" ->
            "BXH người chơi · " +
                "tất cả tướng" +
                " · " +
                BuiltInMacros.boardWants(m.json).joinToString(", ") { w ->
                    w.tab.label +
                        when {
                            w.tab == BoardScreens.Tab.TOP -> ""
                            w.top >= BoardScreens.ALL -> " (hết)"
                            else -> " top ${w.top}"
                        }
                } +
                (if (BuiltInMacros.boardPlayers(m.json)) " · mở hồ sơ, sao chép tên và UID từng người" else "") +
                (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        "ranking" -> "Bảng xếp hạng tướng · ${BuiltInMacros.rankCombos(m.json).size}/${RankScreens.COMBOS.size} bảng" +
            (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        "event-invite" -> "${m.json.optInt("accountCount",0)} tài khoản riêng · ${BuiltInMacros.eventRecipe(m.json).label}"
        "items" -> BuiltInMacros.itemOptions(m.json).let { o ->
            BuiltInMacros.itemTabs(m.json).let { tabs ->
                if (tabs.size == ItemScreens.TABS.size) "Cả ${tabs.size} tab" else tabs.joinToString(", ") { ItemScreens.TABS[it].label }
            } +
                (if (o.text) " · kéo hết mô tả dài" else "") + (if (o.details) " · Chi tiết đồ" else "") +
                (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        }
        "chess" -> "${m.json.optJSONArray("chessTopics")?.length() ?: 0} tab đã chọn · luôn chụp đến cuối" +
            (m.json.optJSONArray("chessNativeGroups")?.length()?.let { if (it > 0) " · tải $it nhóm ảnh gốc" else "" } ?: "") +
            (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        "pro-builds" ->
            "Tất cả tướng · " +
                BuiltInMacros.proCombos(m.json).let { if (it >= BuiltInMacros.ALL) "mọi combo Pro" else "$it combo Pro" } +
                " mỗi tướng · Dùng combo rồi chụp Chuẩn bị"
        "single", "all", "pick" -> if (m.json.optBoolean("skins")) {
            base(m) + " · mỗi trang phục một ảnh, mở danh sách hiệu ứng nếu có" +
                (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        } else {
            base(m) + (if (m.json.optBoolean("fast")) " · nhanh" else "") +
                (if (m.json.optBoolean("detailOnly")) " · chỉ Chi tiết" else "") +
                (if (m.json.optBoolean("directSkills")) " · chuyển thẳng chiêu" else "") +
                (if (m.json.optBoolean("openGame")) " · tự vào game" else "")
        }
        else -> m.name
    }

    private fun base(m: Macro): String = when (m.json.optString("collectionMode")) {
        "single" -> m.json.optString("heroName", "").ifBlank { "Tướng đang mở" } + " · ${m.photoTotal}${if (m.photosVary) "+" else ""} ảnh"
        "pick" ->
            "Theo tên: " +
                BuiltInMacros.heroNames(m.json).let { n ->
                    n.take(3).joinToString(", ") + (if (n.size > 3) " và ${n.size - 3} tướng khác" else "")
                } +
                " · tìm trong danh sách"
        "all" -> if (m.json.optInt("heroCount", 1) >=
            BuiltInMacros.ALL
        ) {
            "Tất cả tướng · dừng ở cuối danh sách"
        } else {
            "${m.json.optInt("heroCount",1)} ô tướng · cuộn có đo, dừng ở cuối danh sách"
        }
        else -> m.name
    }

    fun instruction(m: Macro): String = if (m.json.optString("collectionMode") == "event-invite") {
        "Từ sảnh Liên Quân, tự đăng xuất/đăng nhập từng tài khoản sự kiện; vào Sự kiện → ${BuiltInMacros.eventRecipe(
            m.json
        ).label}, làm sạch và nhập mã, ghi kết quả thực nhận."
    } else if (m.json.optString("collectionMode") == "items") {
        (
            if (m.json.optBoolean("openGame")) {
                "Bấm Chạy: app tự vào sảnh rồi Trang bị → Chuẩn bị → > ở hàng Trang bị."
            } else {
                "Mở sảnh, Chuẩn bị của một tướng hoặc trang Trang bị rồi bấm Chạy."
            }
            )
    } else if (m.json.optString("collectionMode") == "chess") {
        (
            if (m.json.optBoolean("openGame")) {
                "Bấm Chạy: app tự vào sảnh rồi Chế độ giải trí → Cờ Liên Quân → Trang chủ → Bách khoa."
            } else {
                "Mở sảnh Cờ Liên Quân hoặc Bách khoa rồi bấm Chạy."
            }
            )
    } else if (m.json.optString("collectionMode") ==
        "board"
    ) {
        (
            if (m.json.optBoolean(
                    "openGame"
                )
            ) {
                "Bấm Chạy: app tự mở Liên Quân, vào sảnh rồi Đấu hạng → Chiến khu."
            } else {
                "Mở sảnh game (hoặc Chiến khu) rồi bấm Chạy."
            }
            )
    } else if (m.json.optString("collectionMode") ==
        "ranking"
    ) {
        (
            if (m.json.optBoolean(
                    "openGame"
                )
            ) {
                "Bấm Chạy: app tự mở Liên Quân, vào sảnh rồi tới Bảng Phân Bậc Tướng."
            } else {
                "Mở sảnh game hoặc Bảng Phân Bậc Tướng rồi bấm Chạy."
            }
            )
    } else if (m.json.optBoolean("openGame")) {
        "Bấm Chạy: app tự mở Liên Quân, đóng popup sự kiện và vào danh sách Tất cả tướng."
    } else if (m.json.optString("collectionMode") == "all") {
        "Mở danh sách Tất cả tướng; app tự đưa về đầu danh sách."
    } else if (m.json.optString("collectionMode") ==
        "pick"
    ) {
        "Mở danh sách Tất cả tướng; app tự tìm từng tướng theo tên."
    } else if (m.json.optString("collectionMode") == "single" && m.json.optBoolean("skins")) {
        "Mở trang tướng (Chi tiết hoặc Tr.phục); app tự sang Tr.phục, chế độ ô vuông nhỏ."
    } else if (m.json.optString("collectionMode") ==
        "single"
    ) {
        "Mở trang chi tiết tướng, đóng bảng mô tả chiêu."
    } else {
        "Mở đúng màn hình bắt đầu của macro."
    }
}
