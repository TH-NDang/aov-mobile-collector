package vn.ndang.aovcollector

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * What the floating panel shows, worked out by the service from the run: one of a few [Phase]s, each with its own few
 * lines. Owner 2026-12-19: few words, few colours, and while a run goes it shows what is being taken, the last photo,
 * how far and how long.
 */
internal data class PanelState(
    val phase: Phase,
    /** The task's icon ([TaskIcons.drawable]) and name; [detail] is its one short line under the name. */
    val mode: String = "",
    val title: String = "",
    val detail: String = "",
    /** Before a run: about how long it takes, "Khoảng 3 giờ 10 phút"; null when nothing tells. */
    val estimate: String? = null,
    /** While a run goes: what is being taken (a hero's name) and the step, from the last photo saved. */
    val now: String? = null,
    val step: String? = null,
    val thumb: Bitmap? = null,
    /** Why a run stopped, or the last thing the run said. */
    val reason: String? = null,
    /** "23 / 129 tướng"; [percent] null when the end is not known yet (the list is still being found). */
    val count: String? = null,
    val percent: Int? = null,
    val elapsed: String? = null,
    val left: String? = null,
    val photos: Int? = null,
    val canStart: Boolean = false,
    val canStop: Boolean = false,
    val canChoose: Boolean = true
) {
    enum class Phase {
        /** No task chosen yet, or a task ready for a new run. */
        READY,

        /** Taking photos. */
        RUNNING,

        /** Finishing a step before it can pause, or a photo being saved. */
        BUSY,

        /** Part way, waiting for Tiếp tục. */
        PAUSED,

        /** Went to its end. */
        DONE,

        /** Ended with Dừng before its end. */
        STOPPED
    }
}

/**
 * The expanded floating panel over the game: a head to drag it by with Ảnh, Cài đặt and Thu gọn; then the task and
 * what the run is doing; then one main button and one small one. Everything that needs more room opens in the box
 * beside it ([SideSheet]), never inside it.
 */
internal class FloatingPanel private constructor(private val context: Context, private val actions: Actions) {
    companion object {
        /** Built in the look of the views over the game. */
        fun create(context: Context, actions: Actions) = Ui.overGame { FloatingPanel(context, actions) }

        private const val GLYPH_DP = 16
        private const val GLYPH_GAP_DP = 6
    }

    interface Actions {
        fun choose()

        fun photos()

        fun settings()

        fun collapse()

        fun primary()

        fun stop()

        fun capture()

        fun viewPhotos()
    }

    private fun dp(n: Int) = Ui.dp(context, n)

    val view: LinearLayout = Ui.stack(context)

    /** The head's handle: the service makes it drag the panel. */
    val grip: View

    private val faint = Color.argb(18, 255, 255, 255)
    private val track = Color.argb(46, 255, 255, 255)

    // Ready: the task row and its time.
    private val taskRow: LinearLayout
    private val taskIcon = ImageView(context)
    val taskTitle: TextView
    private val taskDetail: TextView
    private val estimate: TextView

    // A run: its kind, what it is on, how far.
    private val kind: TextView
    private val nowRow: LinearLayout
    private val thumb = ImageView(context)
    private val now: TextView
    private val step: TextView
    private val state: TextView
    private val reason: TextView
    private val bar: ProgressBar
    private val countRow: LinearLayout
    private val count: TextView
    private val percent: TextView
    private val stats: LinearLayout
    private val elapsed: TextView
    private val left: TextView
    private val photoCount: TextView

    // Buttons.
    val primary: Button
    private val secondary: Button
    val stop: ImageButton
    val capture: ImageButton

    init {
        view.setPadding(dp(12), dp(4), dp(12), dp(12))
        // Head.
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        grip = Ui.text(context, "AOV", 11f, Ui.muted, true).apply {
            letterSpacing = .12f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 0)
            compoundDrawablePadding = dp(4)
            contentDescription = "Kéo để di chuyển bảng nổi"
            context.getDrawable(R.drawable.ic_panel_grip)?.mutate()?.apply {
                setTint(Ui.muted)
                setBounds(0, 0, dp(14), dp(14))
            }?.let { setCompoundDrawables(it, null, null, null) }
        }
        head.addView(grip, LinearLayout.LayoutParams(0, dp(48), 1f))

        fun headAction(icon: Int, description: String, action: () -> Unit) {
            head.addView(
                Ui.iconButton(context, icon, description, Ui.ink, action).apply {
                    val pad = dp(14)
                    setPadding(pad, pad, pad, pad)
                },
                LinearLayout.LayoutParams(dp(48), dp(48))
            )
        }
        headAction(R.drawable.ic_panel_photos, "Mở hoặc đóng tiến trình ảnh") { actions.photos() }
        headAction(R.drawable.ic_panel_settings, "Mở cài đặt nhanh") { actions.settings() }
        headAction(R.drawable.ic_panel_collapse, "Thu gọn bảng nổi") { actions.collapse() }
        view.addView(head)

        // The task: tap to choose another, in the box beside.
        taskRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(8), dp(8))
            minimumHeight = dp(52)
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(Color.argb(40, 255, 255, 255)),
                Ui.shape(faint, dp(12), Color.argb(22, 255, 255, 255)),
                Ui.shape(Color.WHITE, dp(12))
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { actions.choose() }
        }
        taskIcon.imageTintList = ColorStateList.valueOf(Ui.ink)
        taskRow.addView(taskIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
        val names = Ui.stack(context)
        taskTitle = line(14f, Ui.ink, true)
        taskDetail = line(11.5f, Ui.muted)
        names.addView(taskTitle)
        names.addView(taskDetail)
        taskRow.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        taskRow.addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_panel_next)
                imageTintList = ColorStateList.valueOf(Ui.muted)
            },
            LinearLayout.LayoutParams(dp(16), dp(16))
        )
        view.addView(taskRow)
        estimate = line(11f, Ui.muted).apply {
            icon(this, R.drawable.ic_stat_clock)
            setPadding(dp(2), dp(8), 0, 0)
        }
        view.addView(estimate)

        // The run.
        kind = line(11f, Ui.muted).apply { setPadding(0, dp(2), 0, 0) }
        view.addView(kind)
        nowRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = Ui.shape(faint, dp(6))
        thumb.clipToOutline = true
        thumb.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        nowRow.addView(thumb, LinearLayout.LayoutParams(dp(64), dp(36)).apply { marginEnd = dp(10) })
        val nowText = Ui.stack(context)
        now = line(16f, Ui.ink, true)
        step = line(11f, Ui.muted)
        nowText.addView(now)
        nowText.addView(step)
        nowRow.addView(nowText, LinearLayout.LayoutParams(0, -2, 1f))
        view.addView(nowRow)
        state = line(15f, Ui.ink, true).apply {
            compoundDrawablePadding = dp(6)
            setPadding(0, dp(6), 0, 0)
        }
        view.addView(state)
        reason = Ui.text(context, "", 12f, Ui.ink).apply {
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = Ui.shape(faint, dp(10))
        }
        view.addView(reason, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(Ui.ink)
            progressBackgroundTintList = ColorStateList.valueOf(track)
            indeterminateTintList = ColorStateList.valueOf(Ui.ink)
        }
        view.addView(bar, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(10) })
        countRow = LinearLayout(context).apply { setPadding(0, dp(4), 0, 0) }
        count = line(11f, Ui.ink, true)
        percent = line(11f, Ui.muted).apply { gravity = Gravity.END }
        countRow.addView(count, LinearLayout.LayoutParams(0, -2, 1f))
        countRow.addView(percent)
        view.addView(countRow)
        stats = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        elapsed = stat(R.drawable.ic_stat_clock, "Đã chạy")
        left = stat(R.drawable.ic_stat_left, "Còn lại")
        photoCount = stat(R.drawable.ic_stat_image, "Ảnh")
        listOf(elapsed, left, photoCount).forEach { stats.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) }) }
        view.addView(stats)

        // Buttons: the main one and one small one, or two halves when a run is done.
        val buttons = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        secondary = Ui.button(context, "Xem ảnh") { actions.viewPhotos() }.apply {
            setTextColor(Ui.ink)
            background = Ui.shape(faint, dp(12), Color.argb(34, 255, 255, 255))
            glyph(this, R.drawable.ic_panel_photos, Ui.ink)
        }
        buttons.addView(secondary, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        primary = Ui.button(context, "Chạy", true) { actions.primary() }.apply {
            background = Ui.shape(Ui.ink, dp(12))
        }
        buttons.addView(primary, LinearLayout.LayoutParams(0, dp(44), 1f))
        for (b in listOf(secondary, primary)) {
            b.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) b.post { fit(b) } }
        }
        stop = square(R.drawable.ic_panel_stop, "Dừng") { actions.stop() }
        buttons.addView(stop, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        capture = square(R.drawable.ic_panel_camera, "Chụp") { actions.capture() }
        buttons.addView(capture, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        view.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun line(size: Float, color: Int, bold: Boolean = false) = Ui.text(context, "", size, color, bold).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setPadding(0, dp(1), 0, dp(1))
    }

    private fun icon(view: TextView, icon: Int, size: Int = 13) {
        val d = context.getDrawable(icon)?.mutate()?.apply {
            setTint(view.currentTextColor)
            setBounds(0, 0, dp(size), dp(size))
        }
        view.setCompoundDrawables(d, null, null, null)
        view.compoundDrawablePadding = dp(5)
    }

    private fun glyph(button: Button, icon: Int, color: Int) {
        val d = context.getDrawable(icon)?.mutate()?.apply {
            setTint(color)
            setBounds(0, 0, dp(GLYPH_DP), dp(GLYPH_DP))
        }
        button.setCompoundDrawables(d, null, null, null)
        button.compoundDrawablePadding = dp(GLYPH_GAP_DP)
        button.gravity = Gravity.CENTER
        fit(button)
    }

    /** The icon and its word together in the middle of the button, not the icon at the edge and the word apart. */
    private fun fit(button: Button) {
        if (button.width == 0) return
        val content = dp(GLYPH_DP) + dp(GLYPH_GAP_DP) + button.paint.measureText(button.text.toString())
        val side = ((button.width - content) / 2f).toInt().coerceAtLeast(dp(8))
        if (button.paddingLeft != side || button.paddingRight != side) button.setPadding(side, 0, side, 0)
    }

    private fun stat(icon: Int, name: String) = line(11f, Ui.muted).apply {
        icon(this, icon, 12)
        tag = name
    }

    private fun square(icon: Int, description: String, action: () -> Unit) =
        Ui.iconButton(context, icon, description, Ui.ink, action).apply {
            val pad = dp(13)
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(Color.argb(40, 255, 255, 255)),
                Ui.shape(faint, dp(12), Color.argb(34, 255, 255, 255)),
                Ui.shape(Color.WHITE, dp(12))
            )
        }

    private fun show(v: View, on: Boolean) {
        v.visibility = if (on) View.VISIBLE else View.GONE
    }

    fun bind(s: PanelState) = Ui.overGame {
        val p = s.phase
        val ready = p == PanelState.Phase.READY
        val going = p == PanelState.Phase.RUNNING || p == PanelState.Phase.BUSY
        val paused = p == PanelState.Phase.PAUSED
        val ended = p == PanelState.Phase.DONE || p == PanelState.Phase.STOPPED

        show(taskRow, ready)
        taskIcon.setImageResource(TaskIcons.drawable(s.mode))
        taskTitle.text = s.title.ifEmpty { "Chọn việc" }
        taskDetail.text = s.detail
        show(taskDetail, s.detail.isNotEmpty())
        taskRow.contentDescription = if (s.title.isEmpty()) "Chọn việc" else "Chọn việc: ${s.title}"
        taskRow.isEnabled = s.canChoose
        taskRow.alpha = if (s.canChoose) 1f else .5f
        estimate.text = s.estimate.orEmpty()
        show(estimate, ready && !s.estimate.isNullOrEmpty())

        kind.text = s.title
        context.getDrawable(TaskIcons.drawable(s.mode))?.mutate()?.apply {
            setTint(Ui.muted)
            setBounds(0, 0, dp(13), dp(13))
        }?.let {
            kind.setCompoundDrawables(it, null, null, null)
            kind.compoundDrawablePadding = dp(5)
        }
        show(kind, !ready)

        show(nowRow, going)
        now.text = s.now ?: if (p == PanelState.Phase.BUSY) "Đang lưu…" else "Bắt đầu…"
        step.text = s.step.orEmpty()
        show(step, !s.step.isNullOrEmpty())
        if (s.thumb != null) thumb.setImageBitmap(s.thumb) else thumb.setImageDrawable(null)
        show(thumb, s.thumb != null)

        show(state, paused || ended)
        state.text = when (p) {
            PanelState.Phase.PAUSED -> "Đã tạm dừng"
            PanelState.Phase.DONE -> "Xong"
            else -> "Đã dừng"
        }
        icon(
            state,
            when (p) {
                PanelState.Phase.PAUSED -> R.drawable.ic_panel_pause
                PanelState.Phase.DONE -> R.drawable.ic_panel_check
                else -> R.drawable.ic_panel_stop
            },
            16
        )
        // The state line already says "Đã tạm dừng": the box below only says why.
        val why = s.reason.orEmpty().trim().removePrefix("Đã tạm dừng").trimStart(' ', ':', '·', '.', ',', '-', '—').trim()
            .replaceFirstChar { it.uppercase() }
        reason.text = why
        show(reason, paused && why.isNotEmpty())

        show(bar, going || paused)
        bar.isIndeterminate = going && s.percent == null
        bar.progress = s.percent ?: 0
        show(countRow, (going || paused) && (s.count != null || s.percent != null || s.photos != null))
        count.text = s.count ?: s.photos?.let { "$it ảnh" }.orEmpty()
        percent.text = when {
            paused && s.count != null && s.photos != null -> "${s.photos} ảnh"
            s.percent != null -> "${s.percent}%"
            else -> ""
        }

        show(stats, going || ended)
        if (ended) {
            elapsed.text = s.count.orEmpty()
            icon(elapsed, TaskIcons.drawable(s.mode), 12)
            show(elapsed, s.count != null)
            left.text = s.photos?.toString().orEmpty()
            icon(left, R.drawable.ic_stat_image, 12)
            show(left, s.photos != null)
            photoCount.text = s.elapsed.orEmpty()
            icon(photoCount, R.drawable.ic_stat_clock, 12)
            show(photoCount, s.elapsed != null)
        } else {
            elapsed.text = s.elapsed.orEmpty()
            icon(elapsed, R.drawable.ic_stat_clock, 12)
            show(elapsed, s.elapsed != null)
            left.text = s.left?.let { "còn $it" }.orEmpty()
            icon(left, R.drawable.ic_stat_left, 12)
            show(left, s.left != null)
            photoCount.text = s.photos?.toString().orEmpty()
            icon(photoCount, R.drawable.ic_stat_image, 12)
            show(photoCount, s.photos != null && s.count != null)
        }

        // Buttons.
        show(secondary, ended)
        show(stop, going || paused)
        stop.isEnabled = s.canStop
        stop.alpha = if (s.canStop) 1f else .4f
        show(capture, ready)
        val (caption, glyph) = when (p) {
            PanelState.Phase.READY -> "Chạy" to R.drawable.ic_panel_play
            PanelState.Phase.RUNNING -> "Tạm dừng" to R.drawable.ic_panel_pause
            PanelState.Phase.BUSY -> "Đang xử lý…" to R.drawable.ic_panel_pause
            PanelState.Phase.PAUSED -> "Tiếp tục" to R.drawable.ic_panel_play
            else -> "Lượt mới" to R.drawable.ic_panel_reset
        }
        if (primary.text.toString() != caption) {
            primary.text = caption
            primary.contentDescription = caption
            glyph(primary, glyph, Ui.colors.onAccent)
        }
        primary.isEnabled = s.canStart
        primary.alpha = if (s.canStart) 1f else .45f
    }
}

/**
 * The panel folded into a round button: "AOV", or while a run goes, how far it is as a ring and a number. Tap opens
 * the panel; it drags like the panel.
 */
// The app has no AppCompat: a plain TextView like every other view over the game.
@SuppressLint("AppCompatCustomView")
internal class RingBubble(context: Context) : TextView(context) {
    private val density = resources.displayMetrics.density
    private val stroke = 3 * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()

    /** Where the quarter of a run without a known end stands: it moves on a little with each refresh. */
    private var turn = 0f

    /** 0–100 while a run goes; -1 while it goes without a known end (a quarter that moves on); null when no run goes. */
    var progress: Int? = null
        set(value) {
            if (value == -1) turn = (turn + 36f) % 360f
            field = value
            invalidate()
        }

    init {
        gravity = Gravity.CENTER
        textSize = 12f
        includeFontPadding = false
        setTextColor(Color.rgb(237, 237, 239))
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        contentDescription = "Mở bảng điều khiển thu thập"
    }

    override fun onDraw(canvas: Canvas) {
        val p = progress
        if (p != null) {
            val inset = stroke / 2 + 3 * density
            oval.set(inset, inset, width - inset, height - inset)
            paint.color = Color.argb(46, 255, 255, 255)
            canvas.drawArc(oval, 0f, 360f, false, paint)
            paint.color = Color.rgb(237, 237, 239)
            if (p < 0) {
                canvas.drawArc(oval, turn - 90f, 90f, false, paint)
            } else {
                canvas.drawArc(oval, -90f, 360f * p.coerceIn(0, 100) / 100f, false, paint)
            }
        }
        super.onDraw(canvas)
    }
}
