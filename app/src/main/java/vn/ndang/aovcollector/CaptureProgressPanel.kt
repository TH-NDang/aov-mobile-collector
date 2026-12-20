package vn.ndang.aovcollector

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/**
 * The photos of the run shown, in a box beside the floating panel like [SideSheet]'s (owner 2026-12-19: nothing spills
 * over the panel, one colour, few words). Newest first, two to a row with what each shows; a tap opens it large
 * ([CaptureImagePreview]), Chọn picks some to save as a ZIP. The foot says what the run does now and what is still
 * being copied or packed, in two lines that never grow.
 *
 * Its own window, so it can stay open beside the panel while a run goes; hidden and untouchable while the macro touches
 * the game or a picture is taken ([shield]). Disk reads and thumbnail decoding never run on the main thread.
 */
class CaptureProgressPanel(
    private val c: Context,
    /** The panel's window, in the safe area's space, as for [SideSheet]; null when the panel is not shown. */
    private val anchor: () -> Rect?,
    /** Where y = 0 of the panel's window is on the screen; null when the panel is not shown. */
    private val frameTop: () -> Int?,
    private val swallowed: () -> Unit,
    private val export: (List<CaptureHistory.Entry>) -> Unit,
    /** The run shown, and what it does now. */
    private val current: () -> Pair<String, String>
) {
    private val wm = c.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val preview = CaptureImagePreview(c, worker, swallowed)
    internal val previewView: View? get() = preview.view
    private var layout: FrameLayout? = null
    internal val view: View? get() = layout
    private var params: WindowManager.LayoutParams? = null
    private var status: TextView? = null
    private val statusSnapshot = CaptureProgressStatus()
    private var count: TextView? = null
    private var empty: TextView? = null
    private var rows: LinearLayout? = null

    @Volatile private var signature = ""
    private var epoch = 0
    private var loading = false
    private var poked = false
    private var hidden = false
    private var shownRun: String? = null
    private var total = 0
    private var selecting = false
    private val selected = linkedMapOf<Long, CaptureHistory.Entry>()
    private var displayed = emptyList<CaptureHistory.Entry>()
    private var displayedThumbs = emptyList<Bitmap?>()
    private var selectButton: Button? = null
    private var allButton: Button? = null
    private var exportButton: Button? = null

    private fun dp(n: Int) = Ui.dp(c, n)

    fun toggle() {
        if (layout == null) show() else close()
    }

    fun rotate() {
        if (layout != null) {
            val picks = selected.toMap()
            val mode = selecting
            val run = shownRun
            close()
            selected.putAll(picks)
            selecting = mode
            shownRun = run
            params = null
            show()
        }
    }

    fun shield(on: Boolean) {
        hidden = on
        preview.shield(on)
        val v = layout ?: return
        val p = params ?: return
        p.flags =
            if (on) {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                p.flags and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
        v.visibility = if (on) View.INVISIBLE else View.VISIBLE
        update(v, p)
    }

    /** Beside the panel again, after it moved or changed its height; where it is while the panel is folded. */
    fun place() {
        val v = layout ?: return
        val p = params ?: return
        val panel = anchor() ?: return
        if (SideSheet.put(p, SideSheet.beside(c, panel))) update(v, p)
    }

    private fun update(v: View, p: WindowManager.LayoutParams) {
        if (!v.isAttachedToWindow) return
        try {
            wm.updateViewLayout(v, p)
        } catch (e: Exception) {
            CrashLog.record(c, "Không cập nhật được hộp ảnh", e)
        }
    }

    /** As [SideSheet]'s box: a keyboard left up must not push the box onto the panel. */
    private fun fitPushed(root: View) {
        val p = params ?: return
        if (layout !== root || !root.isAttachedToWindow) return
        if (SideSheet.shortenPushed(c, root, p, frameTop() ?: return)) update(root, p)
    }

    private fun show() = Ui.overGame { build() }

    private fun build() {
        val p = params ?: WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
        SideSheet.put(p, SideSheet.beside(c, anchor()))
        params = p
        val box = object : FrameLayout(c) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (!hidden) return super.dispatchTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_DOWN) swallowed()
                return true
            }
        }.apply {
            background = Ui.shape(Color.rgb(15, 16, 19), dp(16), Color.argb(26, 255, 255, 255))
            clipToOutline = true
            elevation = dp(8).toFloat()
            contentDescription = "Bảng tiến trình ảnh"
        }
        val column = Ui.stack(c)
        // Head: the name, how many photos the run has (or how many are picked), ×.
        val head = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), 0)
        }
        head.addView(Ui.text(c, "Ảnh", 16f, Ui.ink, true).apply { setPadding(dp(12), 0, dp(8), 0) })
        count = Ui.text(c, "", 14f, Ui.muted).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        head.addView(count, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(
            // A full thumb's size, the × drawn as small and at the same place as the side box's.
            Ui.iconButton(c, R.drawable.ic_panel_close, "Đóng tiến trình ảnh") { if (layout === box) close() }.apply {
                setPadding(dp(13), dp(13), dp(13), dp(13))
            },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        column.addView(head, LinearLayout.LayoutParams(-1, dp(52)))
        column.addView(Ui.divider(c))
        val body = FrameLayout(c)
        rows = Ui.stack(c).apply { setPadding(dp(10), dp(10), dp(10), dp(12)) }
        body.addView(
            ScrollView(c).apply {
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = false
                scrollBarSize = dp(3)
                verticalScrollbarThumbDrawable = Ui.shape(Color.argb(120, 255, 255, 255), dp(2))
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(36))
                addView(rows, FrameLayout.LayoutParams(-1, -2))
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        empty = Ui.text(c, "Đang đọc ảnh…", 13f, Ui.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), 0, dp(24), dp(12))
        }
        body.addView(empty, FrameLayout.LayoutParams(-1, -1))
        column.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(Ui.divider(c))
        // Foot: what the run does now, Chọn; while picking: Tất cả, Xong, Lưu ZIP. Its edges line up with the photos'
        // (the rows' padding and a cell's margin).
        val foot = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(8), dp(13), dp(8))
        }
        status = Ui.text(c, "", 12f, Ui.muted).apply {
            setLines(2)
            // One line sits level with the button beside it.
            gravity = Gravity.CENTER_VERTICAL
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1f)
            setPadding(dp(2), 0, dp(8), 0)
            contentDescription = "Trạng thái tiến trình ảnh"
        }
        foot.addView(status, LinearLayout.LayoutParams(0, -2, 1f))

        fun action(text: String, label: String, primary: Boolean, click: () -> Unit) =
            Ui.button(c, text, primary) { if (layout === box) click() }.apply {
                contentDescription = label
                textSize = 13f
                maxLines = 1
                setPadding(dp(12), 0, dp(12), 0)
                // Tất cả comes first while picking, at the left edge of the photos.
                foot.addView(this, LinearLayout.LayoutParams(-2, dp(44)).apply { leftMargin = if (foot.childCount > 1) dp(6) else 0 })
            }
        allButton = action("Tất cả", "Chọn tất cả ảnh đang hiện", false) {
            val available = displayed.filter { it.state == "saved" }
            if (available.all { it.order in selected }) {
                available.forEach { selected.remove(it.order) }
            } else {
                available.forEach { selected[it.order] = it }
            }
            render(displayed, displayedThumbs)
        }
        selectButton = action("Chọn", "Chọn ảnh trong lượt", false) {
            selecting = !selecting
            if (!selecting) selected.clear()
            render(displayed, displayedThumbs)
        }
        exportButton = action("Lưu ZIP", "Xuất ảnh đã chọn", true) { if (selected.isNotEmpty()) export(selected.values.toList()) }
        column.addView(foot, LinearLayout.LayoutParams(-1, dp(62)))
        box.addView(column, FrameLayout.LayoutParams(-1, -1))
        try {
            wm.addView(box, p)
        } catch (e: Exception) {
            CrashLog.record(c, "Không mở được hộp ảnh", e)
            clearViews()
            return
        }
        layout = box
        box.viewTreeObserver.addOnGlobalLayoutListener { fitPushed(box) }
        refreshSelection()
        shield(hidden)
        signature = ""
        epoch++
        refresh()
    }

    private val tick = Runnable { refresh() }

    /** The status changed: say it now, not at the next tick. */
    fun poke() {
        if (layout == null) return
        val (run, line) = current()
        if (run == shownRun) statusSnapshot.now(run, line)?.let { status?.text = it }
        if (loading) {
            poked = true
            return
        }
        main.removeCallbacks(tick)
        refresh()
    }

    private fun refresh() {
        if (layout == null || loading) return
        loading = true
        val token = epoch
        val (run, line) = current()
        statusSnapshot.begin(run, line)?.let { status?.text = it }
        if (shownRun !=
            run
        ) {
            shownRun = run
            selected.clear()
            preview.close()
            signature = ""
            rows?.removeAllViews()
            displayed = emptyList()
            displayedThumbs =
                emptyList()
            total = 0
            refreshSelection()
        }
        worker.execute {
            var images = emptyList<Bitmap>()
            try {
                val all = if (run.isBlank()) emptyList() else CaptureHistory.entries(c).filter { it.run == run }
                val entries = all.takeLast(SHOWN)
                val after = if (run.isBlank()) null else AfterRun.state(c, run)
                val native = if (run.isBlank()) null else GamePhotoSession.state(c, run)
                val details = listOfNotNull(
                    line.ifBlank { null },
                    native?.let {
                        val imported = it.optInt("imported")
                        val pending = ((it.optJSONArray("saves")?.length() ?: 0) - imported).coerceAtLeast(0)
                        "Ảnh gốc: đã chép $imported" + if (pending > 0) ", chờ $pending" else ""
                    },
                    after?.optString("message")?.ifBlank { null },
                    FileJob.line.takeIf { FileJob.running }
                ).joinToString("\n")
                val key = run + "|" + entries.joinToString { "${it.order}:${it.state}:${it.bytes}" }
                val changed = key != signature
                val thumbs = if (changed) {
                    entries.map { e ->
                        if (e.state != "saved") null else thumbnail(File(c.filesDir, "captures/" + e.path))
                    }
                } else {
                    emptyList()
                }
                images = thumbs.filterNotNull()
                main.post {
                    loading = false
                    if (token != epoch || layout == null || current().first != run) {
                        images.forEach { it.recycle() }
                        if (layout != null) refresh()
                    } else {
                        // A line changed while reading is read again at once; poke() showed it already, not back to the old one.
                        val stale = current().second != line
                        if (!stale) statusSnapshot.complete(run, details, line)?.let { status?.text = it }
                        total = all.size
                        // Window removal/rotation may still draw the previous view for another frame.
                        // Let Android release displayed bitmaps after its drawables stop referencing them.
                        if (changed) {
                            signature = key
                            entries.filter { it.state != "saved" }.forEach { selected.remove(it.order) }
                            render(entries, thumbs)
                        } else {
                            refreshCount()
                        }
                        main.postDelayed(tick, if (poked || stale) 0L else 750L)
                        poked = false
                    }
                }
            } catch (_: Exception) {
                images.forEach { it.recycle() }
                main.post {
                    loading = false
                    if (layout !=
                        null
                    ) {
                        if (displayed.isEmpty()) {
                            empty?.text = "Chưa đọc được ảnh, đang thử lại…"
                            empty?.visibility = View.VISIBLE
                        }
                        main.postDelayed(tick, 1500)
                    }
                }
            }
        }
    }

    private fun thumbnail(f: File): Bitmap? = try {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, size)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(size.outWidth, size.outHeight) / inSampleSize >
                THUMB_PX
            ) {
                inSampleSize *= 2
            }
        }
        BitmapFactory.decodeFile(f.path, options)
    } catch (_: Exception) {
        null
    }

    /** [entries] oldest first, as the history keeps them; shown newest first. */
    private fun render(entries: List<CaptureHistory.Entry>, thumbs: List<Bitmap?>) {
        displayed = entries
        displayedThumbs = thumbs
        refreshSelection()
        val body = rows ?: return
        Ui.overGame {
            body.removeAllViews()
            empty?.text = "Chưa có ảnh trong lượt hiện tại"
            empty?.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
            val columns = if ((params?.width ?: 0) >= dp(WIDE_DP)) 3 else 2
            entries.indices.reversed().chunked(columns).forEach { line ->
                val row = LinearLayout(c)
                line.forEach { i ->
                    row.addView(cell(entries[i], thumbs[i]), LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                }
                repeat(columns - line.size) {
                    row.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                }
                body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
        }
    }

    /** One photo: the picture (or why there is none) and, under it, its name and what it shows. */
    private fun cell(e: CaptureHistory.Entry, thumb: Bitmap?): View {
        val saved = e.state == "saved"
        val picked = e.order in selected

        fun pick() {
            if (e.order in selected) {
                selected.remove(e.order)
            } else if (e.state == "saved") {
                selected[e.order] = e
            }
            render(displayed, displayedThumbs)
        }

        // The large view steps through the photos in the order the box shows them.
        fun open() {
            if (selecting) {
                pick()
            } else if (saved) {
                preview.show(displayed.asReversed(), e.order)
            }
        }
        val cell = Ui.stack(c).apply {
            contentDescription = "${e.name} · ${CaptureHistory.status(e.state)}"
            isClickable = true
            setOnClickListener { open() }
            setOnLongClickListener {
                selecting = true
                pick()
                true
            }
        }
        val frame = Wide(c).apply {
            background = Ui.shape(Color.rgb(30, 31, 36), dp(10))
            clipToOutline = true
            if (picked) {
                foreground = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(2), Ui.ink)
                }
            }
        }
        frame.addView(
            ImageView(c).apply {
                setImageBitmap(thumb)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = if (saved) "Mở ảnh ${e.name}" else "Ảnh ${e.name} chưa xem được"
                if (saved) setOnClickListener { open() }
                if (selecting && !picked) alpha = .55f
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        if (!saved) {
            frame.addView(
                Ui.text(c, CaptureHistory.status(e.state), 11f, if (e.state == "saving") Ui.muted else Ui.danger).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(8), 0, dp(8), 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(-1, -1)
            )
        }
        if (selecting) {
            frame.addView(
                CheckBox(c).apply {
                    contentDescription = "Chọn ${e.name}"
                    isEnabled = saved
                    isChecked = picked
                    buttonDrawable = roundCheck()
                    buttonTintList = null
                    background = null
                    setPadding(0, 0, 0, 0)
                    minimumWidth = 0
                    minimumHeight = 0
                    setOnCheckedChangeListener { _, _ -> pick() }
                },
                FrameLayout.LayoutParams(dp(CHECK_DP), dp(CHECK_DP), Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) }
            )
        }
        cell.addView(frame, LinearLayout.LayoutParams(-1, -2))
        cell.addView(
            Ui.text(c, e.name, 12f, Ui.ink, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(2), dp(6), dp(2), 0)
            }
        )
        cell.addView(
            Ui.text(c, CaptureHistory.description(e.path), 11f, Ui.muted).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(2), 0, dp(2), 0)
            }
        )
        return cell
    }

    /** A round tick: a white ring on a dark wash, filled white with a dark tick once picked. */
    private fun roundCheck(): android.graphics.drawable.Drawable {
        val size = dp(CHECK_DP)

        fun ring(fill: Int, stroke: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(2), stroke)
            setSize(size, size)
        }
        val tick = checkNotNull(c.getDrawable(R.drawable.ic_panel_check)).mutate().apply { setTint(Color.rgb(17, 18, 22)) }
        // The tick a fixed size in the middle: its own 24 dp would be cut by the round's edge.
        val on = android.graphics.drawable.LayerDrawable(arrayOf(ring(Color.WHITE, Color.WHITE), tick)).apply {
            setLayerSize(1, dp(16), dp(16))
            setLayerGravity(1, Gravity.CENTER)
        }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), ring(Color.argb(110, 0, 0, 0), Color.WHITE))
        }
    }

    private fun refreshCount() {
        count?.text = if (selecting) {
            "Đã chọn ${selected.size}"
        } else if (total > 0) {
            total.toString()
        } else {
            ""
        }
    }

    private fun refreshSelection() {
        refreshCount()
        selectButton?.text = if (selecting) "Xong" else "Chọn"
        // Nothing to pick before a photo is saved.
        val pickable = selecting || displayed.any { it.state == "saved" }
        selectButton?.isEnabled = pickable
        selectButton?.alpha = if (pickable) 1f else .4f
        status?.visibility = if (selecting) View.GONE else View.VISIBLE
        // While picking, the three actions share the foot.
        listOfNotNull(allButton, selectButton, exportButton).forEach {
            val shared = it.layoutParams as? LinearLayout.LayoutParams ?: return@forEach
            val weight = if (selecting) 1f else 0f
            if (shared.weight != weight) {
                shared.width = if (selecting) 0 else -2
                shared.weight = weight
                it.layoutParams = shared
            }
        }
        allButton?.visibility = if (selecting) View.VISIBLE else View.GONE
        exportButton?.visibility = if (selecting) View.VISIBLE else View.GONE
        exportButton?.isEnabled = selected.isNotEmpty()
        exportButton?.alpha = if (selected.isNotEmpty()) 1f else .4f
    }

    fun resetSession() {
        statusSnapshot.clear()
        shownRun = null
        selected.clear()
        selecting = false
        preview.close()
        signature = ""
        rows?.removeAllViews()
        displayed = emptyList()
        displayedThumbs = emptyList()
        total = 0
        status?.text = ""
        empty?.text = "Chưa có ảnh trong lượt hiện tại"
        empty?.visibility = View.VISIBLE
        refreshSelection()
    }

    fun close() {
        statusSnapshot.clear()
        preview.close()
        epoch++
        main.removeCallbacks(tick)
        poked = false
        selected.clear()
        selecting = false
        shownRun = null
        displayed = emptyList()
        displayedThumbs = emptyList()
        total = 0
        layout?.let {
            try {
                if (it.isAttachedToWindow) wm.removeView(it)
            } catch (e: Exception) {
                CrashLog.record(c, "Không gỡ được hộp ảnh", e)
            }
        }
        clearViews()
    }

    private fun clearViews() {
        layout = null
        rows = null
        status = null
        count = null
        empty = null
        selectButton =
            null
        allButton = null
        exportButton = null
    }

    fun destroy() {
        close()
        worker.shutdown()
    }

    /** A frame as high as a phone screen held sideways is for its width: game photos fill it. */
    private class Wide(c: Context) : FrameLayout(c) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(w * 9 / 16, MeasureSpec.EXACTLY))
        }
    }

    private companion object {
        /** The newest photos of a run shown; older ones are in the app's history. */
        const val SHOWN = 30

        /** Longest side of a thumbnail: sharp in a box half its width wide. */
        const val THUMB_PX = 320

        /** A box this wide takes three photos to a row. */
        const val WIDE_DP = 420

        /** The round tick on a photo while picking. */
        const val CHECK_DP = 26
    }
}
