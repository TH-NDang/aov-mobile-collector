package vn.ndang.aovcollector

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The box that opens beside the floating panel (owner 2026-12-19: no part spills open over the panel; go into a page
 * and back, or open a box next to it). It holds one page at a time: the task list, a task's form, the settings, the
 * account for a run. ‹ goes back to the page before, × closes the box. The panel stays where it is, so Chạy is always
 * one tap away.
 *
 * Its own window, beside the panel's ([PanelOverlayGeometry.sheet]); hidden and untouchable while the macro touches the
 * game or a picture is taken ([shield]), like the panel. A page with a text field makes the window focusable, so the
 * keyboard can type into it and Back steps back; other pages leave the keys to the game.
 */
internal class SideSheet(
    private val context: Context,
    /** The panel's window: its place and size, in the safe area's space; null when the panel is not shown. */
    private val anchor: () -> android.graphics.Rect?,
    /** Where y = 0 of the panel's window, and so of the box's, is on the screen; null when the panel is not shown. */
    private val frameTop: () -> Int?,
    /** A tap swallowed while the box was hidden: the macro sends it again. */
    private val swallowed: () -> Unit,
    private val closed: () -> Unit
) {
    /**
     * One page: [title] in the head, [body] under it (scrolled unless [scroll] is false), and at the foot an optional
     * [summary] line (the page updates it) and one [primary] action. [input] when the page has a text field.
     */
    class Page(
        val title: String,
        val body: View,
        val primary: String? = null,
        val summary: TextView? = null,
        val input: Boolean = false,
        val scroll: Boolean = true,
        val onPrimary: (() -> Unit)? = null,
        /** Each time the page comes in front, also when coming back to it from a page it opened. */
        val onShow: (() -> Unit)? = null
    ) {
        /** The foot's button while the page is shown, to enable or disable it. */
        var primaryButton: Button? = null
            internal set
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val stack = ArrayList<Page>()
    private var window: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var hidden = false
    private var scroll: ScrollView? = null

    val view: View? get() = window

    /** How the box was last placed, for the overlay smoke check's message: safe area, panel, box. */
    internal var placement = ""
        private set
    val isOpen: Boolean get() = window != null
    val page: Page? get() = stack.lastOrNull()
    val depth: Int get() = stack.size

    private fun dp(n: Int) = Ui.dp(context, n)

    /** Shows [page] alone: the box opens, or its pages are replaced. */
    fun open(page: Page) {
        stack.clear()
        stack += page
        render()
    }

    /** Goes into [page]; ‹ comes back to the one shown now. */
    fun push(page: Page) {
        stack += page
        render()
    }

    /** Shows [page] in place of the one shown now, keeping the way back. */
    fun replace(page: Page) {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        stack += page
        render()
    }

    /** Drops every page above the first [keep], then goes into [pages]: back to a list made again after a change. */
    fun rewind(keep: Int, vararg pages: Page) {
        while (stack.size > keep) stack.removeAt(stack.lastIndex)
        stack.addAll(pages)
        render()
    }

    /** Back one page; from the first page the box closes. */
    fun back() {
        if (stack.size <= 1) {
            close()
            return
        }
        stack.removeAt(stack.lastIndex)
        render()
    }

    fun close() {
        val w = window ?: return
        window = null
        scroll = null
        stack.forEach { (it.body.parent as? ViewGroup)?.removeView(it.body) }
        stack.clear()
        try {
            wm.removeView(w)
        } catch (e: Exception) {
            CrashLog.record(context, "Không gỡ được hộp bên cạnh", e)
        }
        closed()
    }

    /** Hidden and untouchable while the macro touches the game or a picture is taken. */
    fun shield(on: Boolean) {
        hidden = on
        val w = window ?: return
        val p = params ?: return
        w.visibility = if (on) View.INVISIBLE else View.VISIBLE
        p.flags =
            if (on) {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                p.flags and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
        update(w, p)
    }

    /** Beside the panel again, after it moved or the screen turned. */
    fun place() {
        val w = window ?: return
        val p = params ?: return
        if (measure(p)) update(w, p)
    }

    private fun update(w: View, p: WindowManager.LayoutParams) {
        if (!w.isAttachedToWindow) return
        try {
            wm.updateViewLayout(w, p)
        } catch (e: Exception) {
            CrashLog.record(context, "Không cập nhật được hộp bên cạnh", e)
        }
    }

    /** Sets the box's place and size from the panel's; false when nothing changed. */
    private fun measure(p: WindowManager.LayoutParams): Boolean {
        val target = beside(context, anchor())
        val (width, height) = safeArea(context)
        val shownPanel = anchor()?.toShortString() ?: "none"
        placement = "safe ${width}x$height panel $shownPanel box ${target.x},${target.y} ${target.width}x${target.height}"
        return put(p, target)
    }

    private fun render() = Ui.overGame { build() }

    private fun build() {
        val top = stack.lastOrNull() ?: return close()
        val created = window == null
        val root = window ?: object : FrameLayout(context) {
            // A tap that still reaches the hidden box must not press its buttons; the macro sends it again.
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (!hidden) return super.dispatchTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_DOWN) swallowed()
                return true
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) back()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            background = Ui.shape(Color.rgb(15, 16, 19), dp(16), Color.argb(26, 255, 255, 255))
            clipToOutline = true
            elevation = dp(8).toFloat()
        }
        root.removeAllViews()
        stack.forEach { (it.body.parent as? ViewGroup)?.removeView(it.body) }
        val column = Ui.stack(context)
        // Head: ‹ when there is a page to go back to, the title, ×. A head of a page no longer shown does nothing.
        val head = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        if (stack.size > 1) {
            head.addView(
                Ui.iconButton(context, R.drawable.ic_panel_back, "Quay lại") {
                    if (head.isAttachedToWindow) back()
                },
                LinearLayout.LayoutParams(dp(44), dp(44))
            )
        }
        head.addView(
            Ui.text(context, top.title, 16f, Ui.ink, true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(if (stack.size > 1) 2 else 12), 0, dp(4), 0)
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        head.addView(
            Ui.iconButton(context, R.drawable.ic_panel_close, "Đóng hộp") {
                if (head.isAttachedToWindow) close()
            },
            LinearLayout.LayoutParams(dp(44), dp(44))
        )
        column.addView(head, LinearLayout.LayoutParams(-1, dp(52)))
        column.addView(Ui.divider(context))
        top.body.setPadding(dp(16), dp(10), dp(16), dp(14))
        if (top.scroll) {
            val s = ScrollView(context).apply {
                // A page longer than the box shows it: the bar stays and the last line fades out.
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = false
                scrollBarSize = dp(3)
                verticalScrollbarThumbDrawable = Ui.shape(Color.argb(120, 255, 255, 255), dp(2))
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(36))
                isFillViewport = true
                addView(top.body, FrameLayout.LayoutParams(-1, -2))
            }
            scroll = s
            column.addView(s, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            scroll = null
            column.addView(top.body, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        top.primaryButton = null
        if (top.primary != null || top.summary != null) {
            column.addView(Ui.divider(context))
            val foot = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(8), dp(10), dp(10))
            }
            val summary = top.summary
            if (summary != null) {
                (summary.parent as? ViewGroup)?.removeView(summary)
                summary.setPadding(0, 0, dp(8), 0)
                foot.addView(summary, LinearLayout.LayoutParams(0, -2, 1f))
            } else {
                foot.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }
            if (top.primary != null) {
                val button = Ui.button(context, top.primary, true) { if (foot.isAttachedToWindow) top.onPrimary?.invoke() }.apply {
                    setPadding(dp(22), 0, dp(22), 0)
                }
                top.primaryButton = button
                foot.addView(button, LinearLayout.LayoutParams(-2, dp(46)))
            }
            column.addView(foot)
        }
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        top.onShow?.invoke()
        val p = params ?: WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
        }
        p.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if (top.input) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            (if (hidden) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0)
        // A page without a text field never moves for a keyboard: Android would push a box with a scroll view up above
        // it, onto the panel (seen with a keyboard left up on a phone held upright).
        p.softInputMode =
            if (top.input) {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
        measure(p)
        params = p
        root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        if (created) {
            try {
                wm.addView(root, p)
            } catch (e: Exception) {
                CrashLog.record(context, "Không mở được hộp bên cạnh", e)
                stack.clear()
                return
            }
            window = root
            root.viewTreeObserver.addOnGlobalLayoutListener { fitPushed(root) }
        } else {
            update(root, p)
        }
    }

    /**
     * Android keeps a window inside the room it leaves to windows: with a keyboard up on Android 11 that room ends at
     * the keyboard, and a box under the panel taller than what is left is pushed up, onto the panel (seen on a phone
     * held upright). Then the box is made as much shorter as it was pushed, so it stays where it was placed.
     */
    private fun fitPushed(root: View) {
        val p = params ?: return
        if (window !== root || !root.isAttachedToWindow) return
        if (shortenPushed(context, root, p, frameTop() ?: return)) update(root, p)
    }

    companion object {
        const val PREFERRED_DP = 330
        const val LEAST_DP = 280
        const val GAP_DP = 8
        const val MARGIN_DP = 8

        /** A box shortened above a keyboard still shows its head and a row; its body scrolls. */
        const val PUSHED_LEAST_DP = 96

        /** The screen less its bars and cutout: the space the panel's window, and a box's, is placed in. */
        fun safeArea(context: Context): Pair<Int, Int> {
            val metrics = context.getSystemService(WindowManager::class.java).currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return maxOf(1, metrics.bounds.width() - insets.left - insets.right) to
                maxOf(1, metrics.bounds.height() - insets.top - insets.bottom)
        }

        /** Where a box goes beside [panel] (the panel's window; null when it is not shown): [PanelOverlayGeometry.sheet]. */
        fun beside(context: Context, panel: android.graphics.Rect?): PanelOverlayGeometry.Target {
            val (width, height) = safeArea(context)
            val shown = panel ?: android.graphics.Rect()

            fun dp(n: Int) = Ui.dp(context, n)
            return PanelOverlayGeometry.sheet(
                width,
                height,
                shown.left,
                shown.top,
                shown.width(),
                shown.height(),
                dp(PREFERRED_DP),
                dp(LEAST_DP),
                dp(GAP_DP),
                dp(MARGIN_DP)
            )
        }

        /** Puts the window [p] at [target]; false when it was there already. */
        fun put(p: WindowManager.LayoutParams, target: PanelOverlayGeometry.Target): Boolean {
            val changed = p.x != target.x || p.y != target.y || p.width != target.width || p.height != target.height
            p.x = target.x
            p.y = target.y
            p.width = target.width
            p.height = target.height
            return changed
        }

        /**
         * Shortens the box [root] placed by [p] by as much as Android pushed it up (see [fitPushed]); [frameTop] is
         * where y = 0 of the panel's window is on the screen. True when [p] changed.
         */
        fun shortenPushed(context: Context, root: View, p: WindowManager.LayoutParams, frameTop: Int): Boolean {
            val xy = IntArray(2)
            root.getLocationOnScreen(xy)
            val lack = frameTop + p.y - xy[1]
            if (lack <= Ui.dp(context, 2) || p.height - lack < Ui.dp(context, PUSHED_LEAST_DP)) return false
            p.height -= lack
            return true
        }
    }
}
