package vn.ndang.aovcollector

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executor

/** A photo of the run on the whole screen, read apart from its thumbnail, with a bounded decode and stale-load guard. */
class CaptureImagePreview(private val c: Context, private val worker: Executor, private val swallowed: () -> Unit) {
    private val wm = c.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var frame: FrameLayout? = null
    internal val view: View? get() = frame
    private var params: WindowManager.LayoutParams? = null
    private var image: ZoomImage? = null

    @Volatile private var token = 0
    private var gallery = emptyList<CaptureHistory.Entry>()
    private var hidden = false

    private fun dp(n: Int) = Ui.dp(c, n)

    fun show(entries: List<CaptureHistory.Entry>, order: Long) {
        gallery = entries.filter { it.state == "saved" }
        val position = gallery.indexOfFirst { it.order == order }
        if (position >= 0) showAt(position)
    }

    private fun showAt(position: Int) = Ui.overGame { build(position) }

    /**
     * The photo fills the screen; over its top a bar with ×, which photo of how many, −, + and copy, and ‹ › at its
     * sides. A tap on the photo hides the bars and brings them back.
     */
    private fun build(position: Int) {
        if (position !in gallery.indices) return
        closeWindow()
        val request = ++token
        val entry = gallery[position]
        val box = object : FrameLayout(c) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (!hidden) return super.dispatchTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_DOWN) swallowed()
                return true
            }
        }.apply {
            setBackgroundColor(Ui.media)
            contentDescription = "Khung xem ảnh lớn"
        }
        val zoom = ZoomImage(c) { direction -> showAt(position + direction) }.apply { contentDescription = "Ảnh lớn số ${entry.order}" }
        box.addView(zoom, FrameLayout.LayoutParams(-1, -1))
        val message = Ui.text(c, "Đang mở ảnh…", 13f, Ui.muted).apply { gravity = Gravity.CENTER }
        box.addView(message, FrameLayout.LayoutParams(-1, -1))
        // A dark wash over the photo's top edge, so the bar's words read on any picture.
        val scrim = View(c).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(235, 0, 0, 0), Color.argb(170, 0, 0, 0), Color.TRANSPARENT)
            )
        }
        box.addView(scrim, FrameLayout.LayoutParams(-1, dp(112), Gravity.TOP))
        // The buttons keep clear of the camera cutout and the bars; the photo and the wash go under them.
        val controls = FrameLayout(c)
        box.addView(controls, FrameLayout.LayoutParams(-1, -1))
        box.setOnApplyWindowInsetsListener { _, insets ->
            val keep = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            // The same room at both sides, so ‹ and › sit alike whichever side the camera is on.
            val side = maxOf(keep.left, keep.right)
            controls.setPadding(side, keep.top, side, keep.bottom)
            insets
        }
        val bars = arrayListOf<View>(scrim)
        val top = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(8), dp(4))
        }
        top.addView(Ui.iconButton(c, R.drawable.ic_panel_close, "Đóng ảnh lớn") { close() }, LinearLayout.LayoutParams(dp(60), dp(48)))
        val place = Ui.stack(c).apply { setPadding(dp(4), 0, dp(8), 0) }
        place.addView(
            Ui.text(c, "${position + 1} / ${gallery.size}", 15f, Color.WHITE, true).apply {
                setPadding(0, 0, 0, 0)
                setShadowLayer(dp(3).toFloat(), 0f, 1f, Color.BLACK)
            }
        )
        place.addView(
            Ui.text(c, entry.name + "  " + CaptureHistory.description(entry.path), 13f, Color.rgb(214, 215, 219)).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, 0, 0, 0)
                setShadowLayer(dp(3).toFloat(), 0f, 1f, Color.BLACK)
            }
        )
        top.addView(place, LinearLayout.LayoutParams(0, -2, 1f))

        fun tool(icon: Int, label: String, action: () -> Unit) =
            Ui.iconButton(c, icon, label, action = action).also { top.addView(it, LinearLayout.LayoutParams(dp(48), dp(48))) }
        tool(R.drawable.ic_panel_zoom_out, "Thu nhỏ ảnh") { zoom.changeZoom(1 / 1.5f) }
        tool(R.drawable.ic_panel_zoom_in, "Phóng to ảnh") { zoom.changeZoom(1.5f) }
        lateinit var copy: View
        copy = tool(R.drawable.ic_panel_copy, "Sao chép ảnh") {
            copy.isEnabled = false
            copy.alpha = .4f
            worker.execute {
                try {
                    val uri = CaptureActions.clipboardSnapshot(c, entry)
                    main.post {
                        try {
                            CaptureActions.setClipboard(c, entry.name, uri)
                            Toast.makeText(c, "Đã chép ${entry.name}", Toast.LENGTH_SHORT).show()
                        } catch (
                            _: Exception
                        ) {
                            Toast.makeText(c, "Không đặt được ảnh vào bộ nhớ tạm", Toast.LENGTH_SHORT).show()
                        }
                        copy.isEnabled = true
                        copy.alpha = 1f
                    }
                } catch (
                    _: Exception
                ) {
                    main.post {
                        copy.isEnabled = true
                        copy.alpha = 1f
                        Toast.makeText(c, "Không chép được ảnh; file có thể đã bị xóa", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        controls.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        bars += top

        fun side(icon: Int, label: String, to: Int, gravity: Int) {
            val b = Ui.iconButton(c, icon, label) { showAt(to) }.apply {
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Color.argb(60, 255, 255, 255)),
                    Ui.shape(Color.argb(150, 0, 0, 0), dp(24)),
                    null
                )
                visibility = if (to in gallery.indices) View.VISIBLE else View.INVISIBLE
            }
            controls.addView(
                b,
                FrameLayout.LayoutParams(dp(48), dp(48), gravity or Gravity.CENTER_VERTICAL).apply {
                    setMargins(dp(10), 0, dp(10), 0)
                }
            )
            bars += b
        }
        side(R.drawable.ic_panel_back, "Ảnh trước", position - 1, Gravity.START)
        side(R.drawable.ic_panel_next, "Ảnh sau", position + 1, Gravity.END)
        zoom.setOnClickListener {
            val show = top.visibility != View.VISIBLE
            bars.forEach { bar ->
                bar.visibility = when {
                    !show -> View.INVISIBLE
                    bar === top || bar === scrim -> View.VISIBLE
                    bar.contentDescription == "Ảnh trước" -> if (position > 0) View.VISIBLE else View.INVISIBLE
                    else -> if (position + 1 < gallery.size) View.VISIBLE else View.INVISIBLE
                }
            }
        }
        // The whole screen, the camera cutout and the bars' places too, so no game shows at an edge (seen on a phone
        // held sideways: the strip by the camera stayed open).
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        wm.addView(box, p)
        frame = box
        params = p
        image = zoom
        shield(hidden)
        worker.execute {
            if (request != token) return@execute
            val loaded = try {
                val file = File(c.filesDir, "captures/" + entry.path)
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, size)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (maxOf(size.outWidth, size.outHeight) / inSampleSize > 4096 ||
                        (size.outWidth.toLong() / inSampleSize) * (size.outHeight / inSampleSize) > 6_000_000L
                    ) {
                        inSampleSize *= 2
                    }
                }
                if (!file.isFile) null else BitmapFactory.decodeFile(file.path, options)
            } catch (_: Exception) {
                null
            }
            main.post {
                if (request != token || frame !== box) {
                    loaded?.recycle()
                } else if (loaded == null) {
                    message.text = "Không mở được ảnh. File có thể đã bị xóa."
                } else {
                    zoom.show(loaded)
                    message.visibility = View.GONE
                }
            }
        }
    }

    fun shield(on: Boolean) {
        hidden = on
        val v = frame ?: return
        val p = params ?: return
        p.flags =
            if (on) {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                p.flags and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
        v.visibility = if (on) View.INVISIBLE else View.VISIBLE
        if (v.isAttachedToWindow) wm.updateViewLayout(v, p)
    }

    fun close() {
        closeWindow()
        gallery = emptyList()
    }

    private fun closeWindow() {
        token++
        frame?.let { if (it.isAttachedToWindow) wm.removeView(it) }
        frame = null
        params = null
        // A removed overlay can still have a pending draw; never recycle an image already displayed.
        image?.clear()
        image = null
    }

    private class ZoomImage(c: Context, private val navigate: (Int) -> Unit) : FrameLayout(c) {
        private val picture = ImageView(c).apply {
            scaleType = ImageView.ScaleType.MATRIX
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private var photo: Bitmap? = null
        private var factor = 1f
        private var fit = 1f
        private var offsetX = 0f
        private var offsetY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private val transform = Matrix()
        private val pinch = ScaleGestureDetector(
            c,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(d: ScaleGestureDetector): Boolean {
                    changeZoom(d.scaleFactor, d.focusX, d.focusY)
                    return true
                }
            }
        )
        private val taps = GestureDetector(
            c,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onFling(first: MotionEvent?, last: MotionEvent, vx: Float, vy: Float): Boolean {
                    val dx = last.x - (first?.x ?: last.x)
                    if (factor > 1.05f || kotlin.math.abs(dx) < Ui.dp(c, 48) || kotlin.math.abs(vx) < kotlin.math.abs(vy)) return false
                    navigate(if (dx < 0) 1 else -1)
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    changeZoom(if (factor > 1.1f) 1 / factor else 2.5f, e.x, e.y)
                    return true
                }

                // Not on the first tap of a double tap, which zooms.
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    performClick()
                    return true
                }
            }
        )

        init {
            addView(picture, LayoutParams(-1, -1))
            isClickable = true
        }

        fun clear() {
            photo = null
            picture.setImageDrawable(null)
        }

        fun show(b: Bitmap) {
            photo = b
            picture.setImageBitmap(b)
            resetFit()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            resetFit()
        }

        private fun resetFit() {
            val b = photo ?: return
            if (width == 0 || height == 0) return
            fit = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
            factor = 1f
            offsetX = 0f
            offsetY = 0f
            drawPosition()
        }

        fun changeZoom(amount: Float, x: Float = width / 2f, y: Float = height / 2f) {
            if (photo == null) return
            val next = (factor * amount).coerceIn(1f, 6f)
            val ratio = next / factor
            offsetX = x - (x - offsetX) * ratio
            offsetY = y - (y - offsetY) * ratio
            factor = next
            drawPosition()
        }

        private fun drawPosition() {
            val b = photo ?: return
            val w = b.width * fit * factor
            val h = b.height * fit * factor
            offsetX = if (w <= width) (width - w) / 2 else offsetX.coerceIn(width - w, 0f)
            offsetY = if (h <= height) (height - h) / 2 else offsetY.coerceIn(height - h, 0f)
            transform.setScale(fit * factor, fit * factor)
            transform.postTranslate(offsetX, offsetY)
            picture.imageMatrix = transform
            stateDescription = "Phóng to ${(factor * 100).toInt()}%"
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            pinch.onTouchEvent(e)
            taps.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x
                    lastY = e.y
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val remaining = if (e.actionIndex == 0 && e.pointerCount > 1) 1 else 0
                    lastX = e.getX(remaining)
                    lastY = e.getY(remaining)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!pinch.isInProgress && e.pointerCount == 1) {
                        offsetX += e.x - lastX
                        offsetY += e.y - lastY
                        drawPosition()
                    }
                    lastX = e.x
                    lastY = e.y
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
