package vn.ndang.aovcollector

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.*
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

class MainActivity : Activity() {
    private val captures by lazy { File(filesDir, "captures").apply { mkdirs() } }
    private var folder: File? = null
    private var selected = linkedSetOf<File>()
    private var selecting = false
    private var pendingExport = listOf<File>()
    private var pendingCopy = listOf<File>()
    private val copyFolderRequest = 15
    private var historyRoot: LinearLayout? = null

    // Rebuilding the list must not throw the reader back to the top.
    private val scrollMemory = HashMap<String, Int>()
    private var historyScroll: ScrollView? = null
    private var shownKey = "root"
    private val historyQueries = HashMap<String, String>()
    private val historyPages = HashMap<String, Int>()
    private val historyTrail = ArrayList<File?>()
    private val historySearchHandler = Handler(Looper.getMainLooper())
    private val historySearchExecutor = Executors.newSingleThreadExecutor()
    private val imageExecutor = java.util.concurrent.ThreadPoolExecutor(
        1,
        1,
        0L,
        java.util.concurrent.TimeUnit.MILLISECONDS,
        java.util.concurrent.LinkedBlockingQueue<Runnable>()
    )
    private val viewerExecutor = Executors.newSingleThreadExecutor()
    private var viewerTask: java.util.concurrent.Future<*>? = null
    private var historySearchTask: Runnable? = null
    private var historySearchToken = 0
    private var historyResultsKey = ""
    private var historyResults = emptyList<File>()
    private val thumbs = ImageLoadCache<Bitmap>(24 * 1024 * 1024) { it.byteCount }

    private fun cancelImageRequests() {
        thumbs.cancelRequests()
        imageExecutor.queue.clear()
        viewerTask?.cancel(false)
    }

    private fun decodeThumb(request: ImageLoadCache.Request): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(request.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = ImageSampling.sample(bounds.outWidth, bounds.outHeight, request.width, request.height, request.crop)
        return BitmapFactory.decodeFile(request.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun loadThumb(file: File, width: Int, height: Int, view: ImageView, crop: Boolean = true) {
        val token = Any()
        view.tag = token
        if (!crop) viewerTask?.cancel(false)
        val request = thumbs.request(file, width, height, crop)
        val cached = request?.let { thumbs.cached(it) }
        view.setImageBitmap(cached)
        if (cached != null || request == null) return
        val generation = thumbs.generation
        val task = Runnable {
            val bitmap = try {
                thumbs.load(request, generation) { decodeThumb(request) }
            } catch (_: Exception) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
            runOnUiThread {
                if (!isDestroyed && generation == thumbs.generation && view.tag === token && request.unchanged()) {
                    view.setImageBitmap(bitmap)
                }
            }
        }
        try {
            if (crop) imageExecutor.execute(task) else viewerTask = viewerExecutor.submit(task)
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun createdAt(dir: File): Long {
        val m = meta(dir)
        if (m.has("createdAt")) return m.optLong("createdAt")
        Regex("\\d{8}-\\d{6}").find(dir.name)?.let { found ->
            try {
                return SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(found.value)!!.time
            } catch (
                _: Exception
            ) {}
        }
        return dir.lastModified()
    }

    private fun dp(n: Int) = Ui.dp(this, n)

    private fun meta(dir: File): JSONObject = try {
        JSONObject(File(dir, if (File(dir, "hero.json").exists()) "hero.json" else "run.json").readText())
    } catch (_: Exception) {
        JSONObject()
    }

    private fun photos(dir: File) = dir.walkTopDown().filter { GamePhotoImport.isImage(it) }.toList()

    private fun title(file: File): String {
        val capturePath = if (file.path.startsWith(captures.path + File.separator)) {
            file.relativeTo(captures).invariantSeparatorsPath
        } else {
            null
        }
        val photoPath = capturePath?.let(ChessCaptureFiles::nativeRelativePath)
        if (!file.isDirectory) {
            if (file.path.startsWith(captures.path + File.separator)) {
                ChessCaptureFiles.exactDisplayName(file.relativeTo(captures).invariantSeparatorsPath)
                    ?.let { return it }
            }
            val n = file.nameWithoutExtension
            // Keep type, mode and page visible for both legacy and descriptive filenames.
            RankingCaptureFiles.title(n)?.let { return it }
            if (photoPath != null) {
                return file.nameWithoutExtension.replace(Regex("-[a-f0-9]{14}$"), "").replace('-', ' ')
            }
            // A hero's other form: form-2-skill-3-detail, and its skill row form-2-icons.
            val form = Regex("form-(\\d)-").find(n)?.let { "Dạng ${it.groupValues[1]} · " }.orEmpty()
            return when {
                n.endsWith("-overview") -> "Tổng quan"
                n.endsWith("-attributes") -> "Thuộc tính"
                n.endsWith("-icons") -> form + "Hàng chiêu"
                n.endsWith("skill-row-unknown") -> "Hàng chiêu không nhận ra"
                n.contains("passive") -> form + "Nội tại · " + if (n.endsWith("detail")) "Chi tiết" else "Tóm tắt"
                Regex("skill-[1-4]").containsMatchIn(n) -> form + "Chiêu ${Regex("skill-([1-4])").find(n)!!.groupValues[1]} · " +
                    if (n.endsWith("detail")) "Chi tiết" else "Tóm tắt"
                n.contains("page-") -> "Trang danh sách"
                n.contains("chess__") -> if (n.contains("__trang__")) {
                    "Trang " + (n.substringAfterLast("__").toIntOrNull() ?: "")
                } else {
                    "Chi tiết · trang " + (n.substringAfterLast("__").toIntOrNull() ?: "")
                }
                // A player of a hero's ranking: 0003-hero-001-quoc-gia-hang-02-ho-so, …-uid (…-anh-dai-dien before v0.13.50).
                Regex("-(tinh|mien|quoc-gia|may-chu)-hang-(\\d{2,3})-(ho-so|uid|anh-dai-dien)$").find(n) != null ->
                    Regex("-(tinh|mien|quoc-gia|may-chu)-hang-(\\d{2,3})-(ho-so|uid|anh-dai-dien)$").find(n)!!.groupValues.let { g ->
                        BoardScreens.Tab.values().first { it.slug == g[1] }.label + " · hạng ${g[2].toInt()} · " +
                            when (g[3]) {
                                "ho-so" -> "Thông tin kiện tướng"
                                "uid" -> "Hộp UID"
                                else -> "Ảnh đại diện"
                            }
                    }
                // A screen of a hero's players' ranking: 0003-hero-001-quoc-gia-02.
                Regex(
                    "-(so-1-may-chu|tinh|mien|quoc-gia|may-chu)-(\\d{2})$"
                ).find(n) != null -> Regex("-(so-1-may-chu|tinh|mien|quoc-gia|may-chu)-(\\d{2})$").find(n)!!.groupValues.let { g ->
                    BoardScreens.Tab.values().first { it.slug == g[1] }.label + " · trang ${g[2].toInt()}"
                }
                else -> "Ảnh chụp"
            }
        }
        RankScreens.folderTitle(file.name)?.let { return it }
        capturePath?.let(ChessCaptureFiles::nativeFolderTitle)?.let { return it }
        ChessWiki.TOPICS.firstOrNull { it.key == file.name }?.let { return it.label }
        when (file.name) {
            "thong-tin" -> return "Thông tin cơ bản"
            "quan-co" -> return "Quân cờ"
            "tuong-tac" -> return "Tương tác"
            "trang-bi" -> return "Trang bị"
            "nhiem-vu" -> return "Nhiệm vụ"
            "chuc-phuc" -> return "Chúc Phúc"
            "tuong" -> return "Chi tiết quân cờ"
            "phe" -> return "Phe"
            "nghe" -> return "Nghề"
            "vat-pham" -> return "Chi tiết trang bị"
        }
        if (Regex("^[a-z0-9_-]+-[a-f0-9]{8}$").matches(file.name)) {
            return file.name.substringBeforeLast('-').replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
        proHero(file)?.let { return it }
        val m = meta(file)
        if (File(file, "hero.json").exists()) return m.optString("name", "Chưa rõ tên")
        if (m.optString("label").isNotBlank()) return m.optString("label")
        if (m.optBoolean("skins") && m.optString("collectionMode") in setOf("single", "all", "pick")) {
            return "Trang phục · " + when (m.optString("collectionMode")) {
                "single" -> m.optString("heroName").takeIf { it.isNotBlank() && it != "Chưa đặt tên" } ?: "Tướng đang mở"
                "all" -> "Danh sách tướng"
                else -> m.optString("heroName").takeIf { it.isNotBlank() } ?: "Theo tên"
            }
        }
        return when (m.optString("collectionMode")) {
            "single" -> m.optString("heroName").takeIf { it.isNotBlank() && it != "Chưa đặt tên" } ?: "Một tướng"
            "all" -> "Danh sách tướng"
            "pick" -> m.optString("heroName").takeIf { it.isNotBlank() } ?: "Lấy thông tin tướng"
            "ranking" -> "Thống kê tướng"
            "board" -> "Chiến khu"
            "chess" -> "Cờ Liên Quân · Bách khoa"
            "pro-builds" -> "Đề cử Pro · Combo tướng"
            "items" -> "Trang bị · Cửa hàng"
            "event-invite" -> "Sự kiện · Mã nhiều tài khoản"
            else -> if (file.name == "manual") "Chụp nhanh" else "Lượt thu thập"
        }
    }

    private val proJournals = HashMap<String, Pair<Long, JSONObject>>()

    /**
     * A Đề cử Pro hero folder's hero: the name read on Chuẩn bị, kept in its run's pro-progress.json under the folder's
     * name. Null for any other folder, or when no name could be read.
     */
    private fun proHero(dir: File): String? {
        val journal = File(dir.parentFile ?: return null, "pro-progress.json")
        if (!dir.isDirectory || !journal.isFile) return null
        val heroes = proJournals[journal.path]?.takeIf { it.first == journal.lastModified() }?.second ?: (
            try {
                JSONObject(journal.readText()).optJSONObject("heroes")
            } catch (_: Exception) {
                null
            } ?: JSONObject()
            ).also { proJournals[journal.path] = journal.lastModified() to it }
        return heroes.optJSONObject(dir.name)?.optString("hero")?.takeIf { it.isNotBlank() }
    }

    private fun message(s: String) {
        AlertDialog.Builder(this).setMessage(s).setPositiveButton("Đã hiểu", null).show()
    }

    /**
     * Dialog for a long ZIP export or import, showing [FileJob]. "Hủy" stops the job; "Chạy nền" closes the dialog
     * and leaves the job to its notification, which opens the dialog again when tapped.
     */
    private inner class FileProgress : FileJob.Dialog {
        private val bar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            isIndeterminate = true
            progressTintList =
                android.content.res.ColorStateList.valueOf(Ui.accent)
        }
        private val line = Ui.text(this@MainActivity, "", 14f)
        private val detail = Ui.text(this@MainActivity, "", 12f, Ui.muted).apply { maxLines = 2 }
        private val dialog = AlertDialog.Builder(this@MainActivity).setTitle(FileJob.title)
            .setView(
                Ui.stack(this@MainActivity).apply {
                    setPadding(dp(22), dp(10), dp(22), 0)
                    addView(bar, LinearLayout.LayoutParams(-1, dp(16)))
                    addView(line)
                    addView(detail)
                }
            )
            .setCancelable(false).setNegativeButton("Hủy", null).setPositiveButton("Chạy nền", null).create()

        init {
            dialog.show()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { FileJob.cancel() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                close()
                runInBackground()
            }
            // A long export must not stop because the screen went off.
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            FileJob.dialog = this
            progress()
        }

        override fun progress() {
            val total = FileJob.total
            bar.isIndeterminate = total <= 0
            if (total > 0) bar.progress = (FileJob.done * 1000 / total).toInt().coerceIn(0, 1000)
            line.text = FileJob.line
            detail.text = FileJob.file
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = !FileJob.cancelled
        }

        override fun finished() {
            close()
        }

        fun close() {
            if (FileJob.dialog ===
                this
            ) {
                FileJob.dialog = null
            }
            if (dialog.isShowing) dialog.dismiss()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (this@MainActivity.progress ===
                this
            ) {
                this@MainActivity.progress = null
            }
        }
    }

    private var progress: FileProgress? = null

    /** Opens the dialog of the job running in the background. */
    private fun showJob() {
        if (FileJob.running && FileJob.dialog == null && !isFinishing) progress = FileProgress()
    }

    private fun runInBackground() {
        // Android may have refused the service when the job started; the app is surely in front now.
        FileJob.keepRunning()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 13)
        } else {
            Toast.makeText(this, "Đang chạy nền. Xem tiến độ trên thanh thông báo; bấm vào thông báo để mở lại.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != 13) return
        if (results.firstOrNull() ==
            PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(
                this,
                "Đang chạy nền. Xem tiến độ trên thanh thông báo; bấm vào thông báo để mở lại.",
                Toast.LENGTH_LONG
            ).show()
        } else {
            message(
                "Chưa cho phép thông báo nên tiến độ không hiện trên thanh thông báo. Việc lưu vẫn chạy nền; mở lại app để xem tiến độ và kết quả."
            )
        }
    }

    // The screen in front gets the result of a job; with none in front, the result comes as a notification.
    private val jobDone: (String) -> Unit = { result ->
        showHistory()
        message(result)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The look chosen in "Giao diện" (or the phone's), before any view or dialog is made.
        Ui.use(this)
        setTheme(Ui.windowTheme(this))
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        if (!MacroStore.current(this).exists()) MacroStore.current(this).writeText(BuiltInMacros.create(""))
        folder =
            savedInstanceState?.getString("folder")?.let { File(it) }?.takeIf {
                it.isDirectory &&
                    it.canonicalPath.startsWith(captures.canonicalPath + "/")
            }
        savedInstanceState?.getString("history-search")?.let { historyQueries[(folder ?: captures).path] = it }
        settingsShown = savedInstanceState?.getBoolean("settings", false) ?: false
        pendingExport = savedInstanceState?.getStringArrayList("export")?.map { File(it) }.orEmpty()
        pendingCopy = savedInstanceState?.getStringArrayList("copy")?.map { File(it) }.orEmpty()
        window.statusBarColor = Ui.canvas
        window.navigationBarColor = Ui.canvas
        window.decorView.systemUiVisibility =
            if (Ui.colors === Ui.DARK) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        showHistory()
        if (intent.getBooleanExtra(FileJob.SHOW, false)) showJob()
        if (intent.getBooleanExtra(Accounts.OPEN, false)) {
            intent.removeExtra(Accounts.OPEN)
            accountDialog()
        }
        acceptCaptureExport()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("folder", folder?.path)
        out.putBoolean("settings", settingsShown)
        out.putString(
            "history-search",
            historyQueries[
                (
                    folder
                        ?: captures
                    ).path
            ].orEmpty()
        )
        out.putStringArrayList("export", ArrayList(pendingExport.map { it.path }))
        out.putStringArrayList("copy", ArrayList(pendingCopy.map { it.path }))
    }

    override fun onResume() {
        super.onResume()
        quietBox?.let {
            // Back from Settings without the grant: the box must not stay on for nothing.
            if (it.isChecked && !QuietRun(this).allowed) {
                it.isChecked = false
                Toast.makeText(this, "Chưa cấp quyền Không làm phiền; thông báo vẫn có thể bật lên khi chạy", Toast.LENGTH_LONG).show()
            }
        }
        FileJob.screen = jobDone
        if (historyRoot != null || settingsShown) showHistory()
        crashNotice()
        // Returning from the game: fetch exactly the photos marked by Save Photo in the last run.
        GamePhotoSync.request(this)
        AfterRun.recover(this)
        photoRevision = GamePhotoSync.revision
        historySearchHandler.postDelayed(photoRefresh, 1500)
    }

    override fun onPause() {
        historySearchHandler.removeCallbacks(photoRefresh)
        if (FileJob.screen ===
            jobDone
        ) {
            FileJob.screen = null
        }
        super.onPause()
    }

    override fun onDestroy() {
        cancelImageRequests()
        thumbs.clear()
        historySearchToken++
        historySearchTask?.let { historySearchHandler.removeCallbacks(it) }
        historySearchExecutor.shutdownNow()
        imageExecutor.shutdownNow()
        viewerExecutor.shutdownNow()
        progress?.close()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(FileJob.SHOW, false)) showJob()
        if (intent.getBooleanExtra(Accounts.OPEN, false)) {
            intent.removeExtra(Accounts.OPEN)
            accountDialog()
        }
        acceptCaptureExport()
    }

    private fun acceptCaptureExport() {
        val token = intent.getStringExtra(CaptureActions.EXPORT) ?: return
        intent.removeExtra(CaptureActions.EXPORT)
        val files = CaptureActions.takeExport(token)
        if (files.isNullOrEmpty()) {
            message("Lựa chọn xuất ảnh đã hết hạn; chọn lại ảnh trong bảng tiến trình.")
            return
        }
        requestExport(files)
    }

    private fun crashNotice() {
        val log = CrashLog.file(this)
        if (!log.exists()) return
        val prefs = getPreferences(MODE_PRIVATE)
        if (log.lastModified() <= prefs.getLong("crash-seen", 0L)) return
        prefs.edit().putLong("crash-seen", log.lastModified()).apply()
        showLog("Lần trước có lỗi hoặc bị gián đoạn")
    }

    private fun showLog(title: String) {
        val text = try {
            CrashLog.file(this).readText()
        } catch (_: Exception) {
            ""
        }
        // A crashed accessibility service stays off until the user re-enables it.
        val hint = if (CollectorService.current ==
            null
        ) {
            "Trợ năng đang tắt hoặc bị Android dừng: bấm Bật Trợ năng, tắt rồi bật lại AOV Collector.\n\n"
        } else {
            ""
        }
        AlertDialog.Builder(
            this
        ).setTitle(
            title
        ).setMessage(hint + "Bấm Sao chép để gửi nhật ký khi báo lỗi.\n\n" + text.takeLast(1500)).setPositiveButton("Đã hiểu", null)
            .setNeutralButton("Sao chép") { _, _ ->
                (
                    getSystemService(
                        CLIPBOARD_SERVICE
                    ) as android.content.ClipboardManager
                    ).setPrimaryClip(android.content.ClipData.newPlainText("AOV Collector", text))
                Toast.makeText(this, "Đã sao chép nhật ký", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun shell(): LinearLayout {
        cancelImageRequests()
        Ui.use(this)
        val root = Ui.stack(this).apply { setBackgroundColor(Ui.canvas) }
        root.setOnApplyWindowInsetsListener { v, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            ins
        }
        setContentView(root)
        root.requestApplyInsets()
        return root
    }

    /** The home screen's head: the name, the settings, the one thing to do (open the panel), and Trợ năng when it is off. */
    private fun header(root: LinearLayout) {
        val top = Ui.stack(this).apply { setPadding(dp(20), dp(6), dp(8), dp(6)) }
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(Ui.text(this, "AOV Collector", 22f, Ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(
            Ui.iconButton(this, R.drawable.ic_panel_settings, "Cài đặt") {
                showSettings()
            },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        top.addView(heading)
        val inner = Ui.stack(this).apply { setPadding(0, dp(2), dp(12), dp(6)) }
        if (CollectorService.current == null) {
            val banner = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(6), dp(6), dp(6))
                background = Ui.shape(Ui.pale, dp(14))
            }
            banner.addView(Ui.text(this, "Trợ năng đang tắt", 14f, Ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            banner.addView(
                Ui.button(this, "Bật", true) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.apply {
                    contentDescription = "Bật Trợ năng"
                    setPadding(dp(20), 0, dp(20), 0)
                },
                LinearLayout.LayoutParams(-2, dp(40))
            )
            inner.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        inner.addView(
            Ui.button(this, "Mở bảng nổi", true) { openPanel() }.apply {
                contentDescription = "Bảng nổi"
                getDrawable(R.drawable.ic_panel_play)?.mutate()?.apply {
                    setTint(Ui.colors.onAccent)
                    setBounds(0, 0, dp(16), dp(16))
                }?.let { setCompoundDrawables(it, null, null, null) }
                compoundDrawablePadding = dp(8)
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(-1, dp(48))
        )
        top.addView(inner)
        root.addView(top)
    }

    private fun openPanel() {
        val service = CollectorService.current
        if (service == null) {
            message("Bật Trợ năng cho AOV Collector rồi quay lại.")
        } else {
            service.showPanel()
            Toast.makeText(this, "Bảng nổi đã mở · vào Liên Quân", Toast.LENGTH_SHORT).show()
        }
    }

    /** Settings is a screen of its own; ‹ or Back returns to the list. */
    private var settingsShown = false

    private fun showSettings() {
        historyScroll?.let { scrollMemory[shownKey] = it.scrollY }
        ++historySearchToken
        historyRoot = null
        historyScroll = null
        settingsShown = true
        val root = shell()
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(20), dp(6))
        }
        bar.addView(
            Ui.iconButton(this, R.drawable.ic_panel_back, "Quay lại") {
                settingsShown = false
                showHistory()
            },
            LinearLayout.LayoutParams(dp(48), dp(48))
        )
        bar.addView(Ui.text(this, "Cài đặt", 20f, Ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(bar)
        val body = Ui.stack(this).apply { setPadding(dp(20), 0, dp(20), dp(28)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        body.addView(Ui.section(this, "Chung"))
        body.addView(
            Ui.navRow(this, "Trợ năng", if (CollectorService.current != null) "Đang bật" else "Đang tắt", R.drawable.ic_panel_check) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )
        body.addView(Ui.navRow(this, "Giao diện", Ui.theme(this).label, R.drawable.ic_panel_theme) { themeDialog() })
        body.addView(
            Ui.navRow(
                this,
                "Tài khoản",
                Accounts.list(this).size.takeIf {
                    it > 0
                }?.toString(),
                R.drawable.ic_panel_account
            ) { accountDialog() }
        )
        body.addView(
            Ui.navRow(
                this,
                "Ảnh gốc của game",
                if (GamePhotoImport.hasSource(this)) GamePhotoImport.sourceLabel(this) else "Chưa chọn",
                R.drawable.ic_panel_folder
            ) { gamePhotosDialog() }.apply { contentDescription = "Thiết lập tự đồng bộ ảnh gốc vào cùng lượt thu thập" }
        )
        body.addView(
            Ui.navRow(this, "Sau khi hoàn tất", icon = R.drawable.ic_panel_cloud) {
                AfterRunSettings.show(this@MainActivity) { showHistory() }
            }
        )
        body.addView(Ui.navRow(this, "Nhập file", icon = R.drawable.ic_panel_import) { importMenu() })
        body.addView(Ui.section(this, "Khi chạy"))
        body.addView(
            Ui.toggle(this, "Hiện vùng thao tác", ui.getBoolean(GestureDebugOverlay.PREFERENCE, false)) { checked ->
                ui.edit().putBoolean(GestureDebugOverlay.PREFERENCE, checked).apply()
                CollectorService.current?.updateGestureDebug()
            }.apply { contentDescription = "Hiện điểm chạm, đường vuốt và khung nhận dạng; tự ẩn khi chụp ảnh" },
            LinearLayout.LayoutParams(-1, -2)
        )
        lateinit var quiet: android.widget.Switch
        quiet = Ui.toggle(this, "Im lặng thông báo", ui.getBoolean(QuietRun.PREFERENCE, false)) { checked ->
            ui.edit().putBoolean(QuietRun.PREFERENCE, checked).apply()
            CollectorService.current?.quietChanged()
            if (checked && !QuietRun(this@MainActivity).allowed) askQuietAccess(quiet)
        }.apply {
            contentDescription = "Khi lượt chạy, bật Không làm phiền của app: vẫn nhận cuộc gọi và báo thức"
        }
        quietBox = quiet
        body.addView(quiet, LinearLayout.LayoutParams(-1, -2))
        body.addView(Ui.section(this, "Trợ giúp"))
        body.addView(Ui.navRow(this, "Hướng dẫn", icon = R.drawable.ic_panel_help) { help() })
        if (CrashLog.file(this).exists()) {
            body.addView(Ui.navRow(this, "Nhật ký lỗi", icon = R.drawable.ic_panel_history) { showLog("Nhật ký lỗi") })
        }
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: Exception) {
            ""
        }
        body.addView(
            Ui.text(this, "AOV Collector $version\nIcon: game-icons.net · CC BY 3.0", 12f, Ui.muted).apply {
                setPadding(0, dp(20), 0, 0)
            }
        )
    }

    private var quietBox: android.widget.CompoundButton? = null

    /** Do Not Disturb needs the user's grant in Settings; without it the box would promise nothing. */
    private fun askQuietAccess(box: android.widget.CompoundButton) {
        AlertDialog.Builder(this)
            .setTitle("Cho phép Không làm phiền")
            .setMessage(
                "Khi lượt chạy, AOV Collector bật Không làm phiền riêng của app: cuộc gọi, người gọi lại và báo thức vẫn đổ chuông; " +
                    "các thông báo khác không kêu và không bật lên che game, vẫn nằm trong thanh thông báo. " +
                    "Tạm dừng hay kết thúc lượt là tắt. Cài đặt riêng của bạn không bị đổi.\n\n" +
                    "Mở cài đặt rồi bật quyền cho AOV Collector."
            )
            .setPositiveButton("Mở cài đặt") { _, _ ->
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                } catch (_: Exception) {
                    box.isChecked = false
                    Toast.makeText(this, "Không mở được cài đặt Không làm phiền", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Để sau") { _, _ -> box.isChecked = false }
            .setOnCancelListener { box.isChecked = false }
            .show()
    }

    // A run's record of the way into the game is opened from the run's menu, not listed as a hero folder.
    private fun items(): List<File> = (folder ?: captures).listFiles()?.filter {
        (it.isDirectory && it.name != GameEntry.TRACE_DIR) ||
            GamePhotoImport.isImage(it)
    }?.sortedWith(
        compareBy<File> { !it.isDirectory }.thenByDescending {
            if (folder ==
                null
            ) {
                meta(it).optLong("updatedAt", it.lastModified())
            } else {
                0L
            }
        }.thenBy { RankingCaptureFiles.sortKey(it.name) }.thenBy { it.name }
    ).orEmpty()

    /** The screen in front made again: the settings when they are open, else the list. */
    private fun showHistory() {
        if (settingsShown) showSettings() else renderHistory()
    }

    /** Local search in this folder, or every nested folder when searching from history root. */
    private fun renderHistory() {
        historyScroll?.let { scrollMemory[shownKey] = it.scrollY }
        ++historySearchToken
        historySearchTask?.let { historySearchHandler.removeCallbacks(it) }
        if (folder?.isDirectory == false) {
            folder = null
            historyTrail.clear()
        }
        val scope = folder ?: captures
        val scopeKey = scope.path
        val query = historyQueries[scopeKey].orEmpty()
        val root = shell()
        historyRoot = root
        header(root)
        selected.removeAll { !it.exists() || !it.path.startsWith(scope.path + "/") }
        var visible = emptyList<File>()
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(20), dp(6))
        }
        if (folder != null) {
            bar.addView(
                Ui.text(this, "‹", 30f, Ui.accent).apply {
                    setPadding(0, 0, dp(16), 0)
                    contentDescription = "Quay lại thư mục trước"
                    setOnClickListener { goBack() }
                }
            )
        }
        bar.addView(
            Ui.text(
                this,
                if (selecting) "Đã chọn " + selected.size else folder?.let { title(it) } ?: "Các lượt",
                20f,
                Ui.ink,
                true
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        bar.addView(
            Ui.text(this, if (selecting) "Xong" else "Chọn", 14f, Ui.accent, true).apply {
                setPadding(dp(16), dp(12), 0, dp(12))
                setOnClickListener {
                    selecting = !selecting
                    selected.clear()
                    showHistory()
                }
            }
        )
        root.addView(bar)
        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        val input = Ui.field(this, if (folder == null) "Tìm tướng, ảnh…" else "Tìm trong " + title(scope) + "…", query).apply {
            textSize = 14f
            setSingleLine(true)
            isEnabled = !selecting
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            contentDescription = "Tìm kiếm trong lịch sử và thư mục hiện tại"
        }
        searchRow.addView(input, LinearLayout.LayoutParams(0, dp(46), 1f))
        val clear = Ui.text(this, "×", 24f, Ui.accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, 0, 0)
            contentDescription = "Xóa tìm kiếm"
            visibility = if (query.isBlank()) View.GONE else View.VISIBLE
            setOnClickListener { input.setText("") }
        }
        searchRow.addView(clear, LinearLayout.LayoutParams(dp(40), dp(46)))
        root.addView(searchRow)
        val hint = Ui.text(this, "", 12f, Ui.muted).apply {
            includeFontPadding = false
            setPadding(dp(20), 0, dp(20), dp(4))
        }
        root.addView(hint)
        var selectAll: TextView? = null
        if (selecting) {
            selectAll = Ui.text(this, "Chọn tất cả kết quả", 13f, Ui.accent, true).apply {
                setPadding(dp(20), 0, dp(20), dp(10))
                setOnClickListener {
                    if (visible.isNotEmpty()) {
                        if (selected.containsAll(visible)) {
                            selected.removeAll(visible.toSet())
                        } else {
                            selected.addAll(visible)
                        }
                    }
                    showHistory()
                }
            }
            root.addView(selectAll)
        }
        val scroll = ScrollView(this)
        val body = Ui.stack(this).apply { setPadding(dp(20), dp(4), dp(20), dp(16)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        shownKey = scopeKey + "|" + query
        historyScroll = scroll
        val savedY = scrollMemory[shownKey] ?: 0
        if (savedY > 0) {
            scroll.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    scroll.scrollTo(0, savedY)
                }
            })
        }

        fun render(list: List<File>, filter: String) {
            if (historyRoot !== root) return
            cancelImageRequests()
            visible = list
            body.removeAllViews()
            val searching = filter.isNotBlank()
            // A count only while searching; the list says the rest.
            hint.text = if (searching) {
                list.size.toString() + (if (list.size >= HistorySearch.LIMIT) "+ kết quả · gõ cụ thể hơn" else " kết quả")
            } else {
                ""
            }
            hint.visibility = if (searching) View.VISIBLE else View.GONE
            if (list.isEmpty()) {
                body.addView(
                    Ui.text(this, if (searching) "Không tìm thấy" else "Chưa có lượt nào", 15f, Ui.muted).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(40), 0, dp(40))
                    }
                )
            }
            // A run that went on after a pause: its folders gathered by the going that wrote them, each with a head.
            val runDir = folder?.takeIf { !searching && it.parentFile == captures }
            val runParts = runDir?.let { RunSessions.parts(it) }?.takeIf { it.size >= 2 }
            val rows = runParts?.let { parts ->
                list.sortedBy { f -> parts.indexOfFirst { it.has(f) }.let { i -> if (i < 0) Int.MAX_VALUE else i } }
            } ?: list
            val pageId = scopeKey + "|" + filter
            val pages = maxOf(1, (list.size + 49) / 50)
            val requested = if (searching) {
                historyPages[pageId] ?: 0
            } else {
                getPreferences(MODE_PRIVATE).getInt("page-" + (folder?.path ?: "root"), 0)
            }
            val page = requested.coerceIn(0, pages - 1)
            var headed: RunSessions.Part? = null
            for (file in rows.drop(page * 50).take(50)) {
                runParts?.firstOrNull { it.has(file) }?.takeIf { it !== headed }?.let { part ->
                    addPartHead(body, runDir!!, part, rows.filter { part.has(it) })
                    headed = part
                }
                addRow(body, file, if (searching) scope else null)
            }
            if (pages > 1) {
                val pager = LinearLayout(this)

                fun turn(to: Int) {
                    if (searching) {
                        historyPages[pageId] = to
                    } else {
                        getPreferences(MODE_PRIVATE).edit().putInt("page-" + (folder?.path ?: "root"), to).apply()
                    }
                    render(list, filter)
                    scroll.post { scroll.scrollTo(0, 0) }
                }
                pager.addView(Ui.button(this, "‹ Trước") { turn(maxOf(0, page - 1)) }, LinearLayout.LayoutParams(0, dp(44), 1f))
                pager.addView(
                    Ui.text(this, (page + 1).toString() + "/" + pages, 14f, Ui.muted).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(dp(66), dp(44))
                )
                pager.addView(Ui.button(this, "Sau ›") { turn(minOf(pages - 1, page + 1)) }, LinearLayout.LayoutParams(0, dp(44), 1f))
                body.addView(pager)
            }
            selectAll?.text = if (list.isNotEmpty() && selected.containsAll(list)) "Bỏ chọn tất cả kết quả" else "Chọn tất cả kết quả"
            selectAll?.isEnabled = list.isNotEmpty()
        }

        fun startSearch(text: String) {
            val token = ++historySearchToken
            historySearchTask?.let { historySearchHandler.removeCallbacks(it) }
            historySearchTask = null
            if (text.isBlank()) {
                historyResultsKey = ""
                historyResults = emptyList()
                render(items(), "")
                return
            }
            val key = scopeKey + "|" + text
            if (historyResultsKey == key) {
                render(historyResults, text)
            } else {
                visible = emptyList()
                body.removeAllViews()
                hint.text = "Đang tìm trong " + (folder?.let { title(it) } ?: "toàn bộ lịch sử") + "…"
            }
            if (selecting && historyResultsKey == key) return
            val task = Runnable {
                historySearchExecutor.execute {
                    val matches = try {
                        HistorySearch.find(scope, text, { title(it) })
                    } catch (_: Exception) {
                        emptyList()
                    }
                    runOnUiThread {
                        if (token != historySearchToken || historyRoot !== root || isFinishing) return@runOnUiThread
                        historyResultsKey = key
                        historyResults = matches
                        render(matches, text)
                    }
                }
            }
            historySearchTask = task
            historySearchHandler.postDelayed(task, 250)
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val next = s?.toString().orEmpty()
                historyQueries[scopeKey] = next
                historyPages[scopeKey + "|" + next] = 0
                selected.clear()
                clear.visibility = if (next.isBlank()) View.GONE else View.VISIBLE
                scrollMemory[shownKey] = scroll.scrollY
                shownKey = scopeKey + "|" + next
                scroll.scrollTo(0, 0)
                startSearch(next)
            }

            override fun afterTextChanged(s: android.text.Editable?) {}
        })

        val free = " · còn trống " + Format.size(filesDir.usableSpace)
        if (selecting) {
            root.addView(
                Ui.text(
                    this,
                    if (selected.isEmpty()) {
                        "Chạm để chọn" + free
                    } else {
                        "Đã chọn " +
                            Format.size(
                                selected.sumOf { f ->
                                    if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()
                                }
                            ) +
                            free
                    },
                    12f,
                    Ui.muted
                ).apply { setPadding(dp(20), dp(6), dp(20), 0) }
            )
        } else if (folder == null) {
            root.addView(
                Ui.text(
                    this,
                    Format.size(captures.walkTopDown().filter { it.isFile }.sumOf { it.length() }) + " ảnh đã lưu" + free,
                    12f,
                    Ui.muted
                )
                    .apply { setPadding(dp(20), dp(6), dp(20), dp(6)) }
            )
        }
        if (selecting) {
            val actions = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), dp(12)) }
            actions.addView(
                Ui.button(this, "Lưu ZIP", true) { exportSelected() }
                    .apply {
                        isEnabled = selected.isNotEmpty()
                        alpha = if (isEnabled) 1f else .45f
                        textSize = 12f
                    },
                LinearLayout.LayoutParams(0, dp(48), 1f)
            )
            actions.addView(
                Ui.button(this, "Sao chép") { requestCopy(selected.toList()) }
                    .apply {
                        isEnabled = selected.isNotEmpty()
                        alpha = if (isEnabled) 1f else .45f
                        textSize = 12f
                    },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(7) }
            )
            actions.addView(
                Ui.button(this, "Xóa", dangerous = true) { delete(selected.toList()) }
                    .apply {
                        isEnabled = selected.isNotEmpty()
                        alpha = if (isEnabled) 1f else .45f
                        textSize = 12f
                    },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(7) }
            )
            root.addView(actions)
        }
        startSearch(query)
    }

    private fun addRow(body: LinearLayout, file: File, searchRoot: File? = null) {
        val card = Ui.card(this).apply {
            setPadding(dp(12), dp(12), dp(10), dp(12))
            if (selected.contains(file)) {
                background =
                    Ui.shape(Ui.pale, dp(20), Ui.accent)
            }
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val all = if (file.isDirectory) photos(file) else listOf(file)
        if (selecting) {
            row.addView(
                Ui.text(this, if (selected.contains(file)) "✓" else "○", 23f, Ui.accent, true),
                LinearLayout.LayoutParams(dp(30), -2)
            )
        }
        val cover = all.firstOrNull()
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.shape(Ui.pale, dp(12))
            clipToOutline = true
            contentDescription =
                null
            if (cover != null) loadThumb(cover, dp(74), dp(60), this) else setImageDrawable(ActionIcon("float", Ui.accent))
        }
        row.addView(thumb, LinearLayout.LayoutParams(dp(74), dp(60)))
        val m = meta(file)
        val info = Ui.stack(this).apply { setPadding(dp(12), 0, dp(6), 0) }
        info.addView(
            Ui.text(this, title(file), 16f, Ui.ink, true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (file.isDirectory && !File(file, "hero.json").exists()) {
                    TaskIcons.decorate(
                        this,
                        if (file.name == "manual") {
                            "manual"
                        } else if (m.optBoolean("skins")) {
                            "skins"
                        } else {
                            m.optString("collectionMode")
                        }
                    )
                }
            }
        )
        if (searchRoot != null && file.parentFile != searchRoot) {
            val relative = try {
                file.parentFile.relativeTo(searchRoot).invariantSeparatorsPath
            } catch (_: Exception) {
                ""
            }
            if (relative.isNotBlank()) {
                info.addView(
                    Ui.text(this, "Trong: " + relative.split('/').joinToString(" › "), 11f, Ui.muted)
                        .apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                        }
                )
            }
        }
        val size = all.sumOf { it.length() }
        val time = if (file.isDirectory) {
            SimpleDateFormat(
                "dd/MM/yyyy HH:mm",
                Locale.getDefault()
            ).format(Date(createdAt(file))) + " · "
        } else {
            ""
        }
        val ran = m.optLong("activeMs", 0L).takeIf { it > 0 }?.let { " · chạy " + duration(it) } ?: ""
        info.addView(
            Ui.text(
                this,
                time + (if (file.isDirectory) "${all.size} ảnh · " else file.extension.uppercase() + " · ") + Format.size(size) + ran,
                12f,
                Ui.muted
            )
        )
        // What the folder is and how its run ended, as small coloured labels.
        val chips = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }

        fun chip(text: String, color: Int) {
            chips.addView(
                Ui.chip(this, text, color),
                LinearLayout.LayoutParams(-2, -2).apply {
                    if (chips.childCount >
                        0
                    ) {
                        leftMargin = dp(6)
                    }
                }
            )
        }
        if (file.isDirectory &&
            !File(file, "hero.json").exists()
        ) {
            kind(file, m)?.takeUnless { k -> title(file).contains(k, true) }?.let { chip(it, Ui.accent) }
        }
        when (m.optString("nameSource")) {
            "ocr" -> chip("Tên từ ảnh", Ui.muted)
            "unknown" -> chip("Cần đặt tên", Ui.warning)
        }
        when (m.optString("state")) {
            "completed" -> chip("Hoàn tất", Ui.success)
            "paused" -> chip("Tạm dừng", Ui.warning)
            "stopped" -> chip("Đã kết thúc", Ui.muted)
            "running" -> chip("Đang chạy", Ui.accent)
        }
        if (chips.childCount > 0) info.addView(chips)
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        if (!selecting) {
            row.addView(
                Ui.text(this, "⋮", 26f, Ui.muted).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener { itemMenu(file) }
                    contentDescription =
                        "Tùy chọn ${title(file)}"
                },
                LinearLayout.LayoutParams(dp(36), dp(48))
            )
        }
        card.addView(row)
        body.addView(card)
        card.setOnClickListener {
            if (selecting) {
                if (!selected.add(file)) selected.remove(file)
                showHistory()
            } else if (file.isDirectory) {
                historyTrail.add(folder)
                folder =
                    file
                selected.clear()
                showHistory()
            } else {
                preview(file)
            }
        }
        card.setOnLongClickListener {
            selecting = true
            selected.add(file)
            showHistory()
            true
        }
    }

    /** The task a run folder holds, for its label. */
    private fun kind(file: File, m: JSONObject): String? = when (m.optString("collectionMode")) {
        "single", "all", "pick" -> if (m.optBoolean("skins")) "Trang phục tướng" else "Thông tin tướng"
        "ranking" -> "Thống kê"
        "board" -> "Chiến khu"
        "chess" -> "Cờ Liên Quân"
        "pro-builds" -> "Đề cử Pro"
        "items" -> "Trang bị"
        "event-invite" -> "Mã mời"
        "custom" -> "Macro"
        else -> if (file.name == "manual") "Chụp nhanh" else null
    }

    /** "Giao diện": the phone's light or dark mode, or always light or dark; the screen is built again in it. */
    private fun themeDialog() {
        val options = Ui.Theme.values()
        val current = Ui.theme(this)
        AlertDialog.Builder(this).setTitle("Giao diện").setSingleChoiceItems(
            options.map {
                it.label
            }.toTypedArray(),
            options.indexOf(current)
        ) { dialog, i ->
            dialog.dismiss()
            if (options[i] != current) {
                Ui.setTheme(this, options[i])
                recreate()
            }
        }.setNegativeButton("Đóng", null).show()
    }

    private fun goBack() {
        if (selecting) {
            selecting = false
            selected.clear()
        } else {
            folder = if (historyTrail.isNotEmpty()) {
                historyTrail.removeAt(historyTrail.lastIndex)
            } else {
                folder?.parentFile?.takeUnless { it == captures }
            }
        }
        showHistory()
    }

    @Deprecated("Legacy navigation")
    override fun onBackPressed() {
        if (settingsShown) {
            settingsShown = false
            showHistory()
        } else if (historyRoot ==
            null
        ) {
            showHistory()
        } else if (folder != null || selecting) {
            goBack()
        } else {
            super.onBackPressed()
        }
    }

    private fun preview(file: File) {
        historyRoot = null
        val root = shell()
        val images = (
            file.parentFile?.listFiles()?.filter {
                GamePhotoImport.isImage(it)
            }?.sortedWith(compareBy<File> { RankingCaptureFiles.sortKey(it.name) }.thenBy { it.name })
            ).orEmpty().ifEmpty { listOf(file) }
        var pos = images.indexOf(file).coerceAtLeast(0)
        val content = Ui.stack(this).apply { setPadding(dp(16), dp(6), dp(16), dp(12)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(
            Ui.text(this, "‹", 30f, Ui.accent).apply {
                setPadding(dp(4), 0, dp(14), 0)
                contentDescription = "Về danh sách"
                setOnClickListener { showHistory() }
            }
        )
        val heading = Ui.text(this, "", 19f, Ui.ink, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val counter = Ui.text(this, "", 13f, Ui.muted, true)
        top.addView(counter)
        content.addView(top)
        val caption = Ui.text(this, "", 11f, Ui.muted).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        content.addView(caption)
        val frame = FrameLayout(this)
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.shape(Ui.media, dp(14))
            clipToOutline = true
            contentDescription =
                "Ảnh đang xem, vuốt ngang để đổi ảnh"
        }
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))

        fun arrow(text: String, gravity: Int) = Ui.text(this, text, 26f, Color.WHITE, true).apply {
            this.gravity = Gravity.CENTER
            background =
                Ui.shape(Color.argb(110, 0, 0, 0), dp(22))
            frame.addView(
                this,
                FrameLayout.LayoutParams(dp(44), dp(44), gravity or Gravity.CENTER_VERTICAL).apply {
                    marginStart = dp(8)
                    marginEnd =
                        dp(8)
                }
            )
        }
        val prev = arrow("‹", Gravity.START).apply { contentDescription = "Ảnh trước" }
        val next = arrow("›", Gravity.END).apply { contentDescription = "Ảnh sau" }
        content.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        val strip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val cells = LinearLayout(this)
        strip.addView(cells)
        content.addView(strip, LinearLayout.LayoutParams(-1, dp(66)).apply { topMargin = dp(10) })
        val actions = LinearLayout(this)
        actions.addView(
            Ui.button(this, "Lưu ZIP", true) { requestExport(listOf(images[pos])) }.apply { textSize = 12f },
            LinearLayout.LayoutParams(0, dp(46), 1f)
        )
        actions.addView(
            Ui.button(this, "Sao chép") { requestCopy(listOf(images[pos])) }.apply { textSize = 12f },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(7) }
        )
        actions.addView(
            Ui.button(this, "Xóa ảnh", dangerous = true) { delete(listOf(images[pos])) }.apply { textSize = 12f },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(7) }
        )
        content.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        root.addView(content, LinearLayout.LayoutParams(-1, -1))
        val thumbsViews = images.mapIndexed { i, f ->
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                setPadding(dp(2), dp(2), dp(2), dp(2))
                contentDescription =
                    title(f)
                cells.addView(this, LinearLayout.LayoutParams(dp(112), -1).apply { if (i > 0) leftMargin = dp(6) })
            }
        }

        fun show(i: Int) {
            pos = i.coerceIn(0, images.size - 1)
            val f = images[pos]
            heading.text = title(f)
            counter.text = "${pos + 1}/${images.size}"
            caption.text = f.name
            loadThumb(f, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels, image, false)
            image.alpha = .3f
            image.animate().alpha(1f).setDuration(140).start()
            prev.visibility = if (pos >
                0
            ) {
                View.VISIBLE
            } else {
                View.INVISIBLE
            }
            next.visibility = if (pos < images.size - 1) View.VISIBLE else View.INVISIBLE
            thumbsViews.forEachIndexed { k, v ->
                v.background = Ui.shape(
                    if (k ==
                        pos
                    ) {
                        Ui.accent
                    } else {
                        Color.TRANSPARENT
                    },
                    dp(10)
                )
                v.alpha = if (k == pos) 1f else .65f
            }
            val cell = thumbsViews[pos]
            strip.post { strip.smoothScrollTo(cell.left - (strip.width - cell.width) / 2, 0) }
        }
        prev.setOnClickListener { show(pos - 1) }
        next.setOnClickListener { show(pos + 1) }
        thumbsViews.forEachIndexed { i, v -> v.setOnClickListener { show(i) } }
        val swipe = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true

                override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                    val dx = e2.x - (e1?.x ?: e2.x)
                    if (kotlin.math.abs(dx) < dp(48) || kotlin.math.abs(vx) < kotlin.math.abs(vy)) return false
                    show(if (dx < 0) pos + 1 else pos - 1)
                    return true
                }
            }
        )
        image.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            swipe.onTouchEvent(e)
        }
        show(pos)
        // Filmstrip thumbnails decode off the main thread; the cache makes revisits instant.
        images.forEachIndexed { i, f -> loadThumb(f, dp(112), dp(66), thumbsViews[i]) }
    }

    private fun duration(ms: Long): String {
        val t =
            ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun itemMenu(file: File) {
        val events = File(file, "events.txt")
        val steps = File(file, "${GameEntry.TRACE_DIR}/steps.jsonl")
        val cleanup = file.isDirectory &&
            file.parentFile == captures &&
            GamePhotoSession.state(this, file.name)?.optInt("storageVersion", 0)?.let { it >= 2 } == true
        val reopenable = file.isDirectory && file.parentFile == captures && CollectorService.current?.reopenable(file) == true
        // A run that went on after a pause can be saved one going at a time.
        val going = file.isDirectory && file.parentFile == captures && RunSessions.parts(file).size >= 2
        val labels = if (file.isDirectory) {
            listOfNotNull(
                if (reopenable) "Chạy tiếp lượt này" else null,
                "Lưu thư mục thành ZIP",
                if (going) "Lưu ZIP theo lần chạy…" else null,
                "Sao chép vào Pictures / thư mục…",
                "Đổi tên",
                "Xóa thư mục",
                if (events.exists()) "Nhật ký lượt" else null,
                if (steps.exists()) "Xem lại các bước vào game" else null,
                if (cleanup) "Dọn ảnh đã đồng bộ…" else null
            )
        } else {
            listOf("Lưu ảnh trong ZIP", "Sao chép vào Pictures / thư mục…", "Xóa ảnh")
        }
        AlertDialog.Builder(this).setTitle(title(file)).setItems(labels.toTypedArray()) { _, i ->
            when (labels[i]) {
                "Lưu thư mục thành ZIP", "Lưu ảnh trong ZIP" -> requestExport(listOf(file))
                "Sao chép vào Pictures / thư mục…" -> requestCopy(listOf(file))
                "Đổi tên" -> rename(file)
                "Nhật ký lượt" -> runLog(events)
                "Xem lại các bước vào game" -> entrySteps(steps.parentFile!!)
                "Dọn ảnh đã đồng bộ…" -> GamePhotoCleanupDialog.show(this, file.name)
                "Chạy tiếp lượt này" -> reopen(file)
                "Lưu ZIP theo lần chạy…" -> partsDialog(file)
                else -> delete(listOf(file))
            }
        }.show()
    }

    /** A run ended before its end (Dừng by a slip), made the open one again: Tiếp tục on the panel goes on with it. */
    private fun reopen(dir: File) {
        val service = CollectorService.current
        val why = if (service == null) "Bật dịch vụ trợ năng của app trước" else service.reopen(dir)
        AlertDialog.Builder(this).setTitle(if (why == null) "Đã mở lại lượt" else "Chưa mở lại được")
            .setMessage(why ?: "Mở Liên Quân rồi bấm Tiếp tục trên bảng điều khiển: lượt chạy tiếp từ chỗ đã dừng, giữ ảnh đã có.")
            .setPositiveButton("OK", null).show()
        if (why == null) showHistory()
    }

    /** Starts, pauses with their reasons, failures and the end of a run, written by the collector. */
    private fun runLog(events: File) {
        val text = try {
            events.readText()
        } catch (_: Exception) {
            ""
        }
        AlertDialog.Builder(this).setTitle("Nhật ký lượt").setMessage(
            text.takeLast(4000).ifBlank {
                "Chưa có sự kiện."
            }
        ).setPositiveButton("Đóng", null)
            .setNeutralButton("Sao chép") { _, _ ->
                (
                    getSystemService(
                        CLIPBOARD_SERVICE
                    ) as android.content.ClipboardManager
                    ).setPrimaryClip(android.content.ClipData.newPlainText("AOV Collector", text))
                Toast.makeText(this, "Đã sao chép nhật ký", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun editable(): Boolean {
        if (CollectorService.libraryBusy || GamePhotoSync.busy) {
            if (FileJob.running && FileJob.dialog == null) {
                AlertDialog.Builder(this).setMessage("${FileJob.title} ở nền. Vui lòng chờ hoàn tất.")
                    .setPositiveButton("Xem tiến độ") { _, _ -> showJob() }.setNegativeButton("Đóng", null).show()
            } else {
                message("Đang xử lý file. Vui lòng chờ hoàn tất.")
            }
            return false
        }
        if (CollectorService.current?.prepareEdit() ==
            false
        ) {
            message("Đang hoàn tất thao tác chụp. Chờ một chút rồi thử lại.")
            return false
        }
        return true
    }

    private fun resetIfActive(files: List<File>) {
        val prefs = getSharedPreferences("collector", MODE_PRIVATE)
        val run = prefs.getString("run", "") ?: ""
        if (run.isBlank()) return
        val active = File(captures, run).canonicalPath
        if (files.any { it.canonicalPath == active || it.canonicalPath.startsWith(active + "/") }) {
            CollectorService.current?.reset()
            prefs.edit().clear().commit()
        }
    }

    private fun delete(files: List<File>) {
        if (files.isEmpty() || !editable()) return
        AlertDialog.Builder(this).setTitle("Xóa ${files.size} mục đã chọn?")
            .setMessage("Ảnh trong các thư mục đã chọn cũng sẽ bị xóa. File ZIP đã lưu bên ngoài app vẫn được giữ.")
            .setPositiveButton("Xóa") { _, _ ->
                if (editable()) {
                    resetIfActive(files)
                    CollectorService.libraryBusy = true
                    Thread {
                        var failed = 0
                        files.forEach { if (!(if (it.isDirectory) it.deleteRecursively() else it.delete())) failed++ }
                        runOnUiThread {
                            CollectorService.libraryBusy = false
                            selected.clear()
                            selecting = false
                            showHistory()
                            if (failed >
                                0
                            ) {
                                message("Không xóa được $failed mục.")
                            }
                        }
                    }.start()
                }
            }.setNegativeButton("Hủy", null).show()
    }

    private fun rename(file: File) {
        if (!editable()) return
        val stamp = " · " + SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(createdAt(file)))
        val current = title(file)
        val field = Ui.field(this, "Tên thư mục", current.removeSuffix(stamp))
        val withTime = CheckBox(this).apply {
            text = "Thêm mốc thời gian (${stamp.removePrefix(" · ")})"
            textSize = 14f
            isChecked =
                current.endsWith(stamp) ||
                !File(file, "hero.json").exists()
        }
        val wrapper = Ui.stack(this).apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(field)
            addView(withTime)
        }
        val dialog = AlertDialog.Builder(
            this
        ).setTitle("Đổi tên").setView(wrapper).setPositiveButton("Lưu", null).setNegativeButton("Hủy", null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                val base = field.text.toString().trim()
                require(base.length in 1..80) { "Nhập tên từ 1 đến 80 ký tự" }
                if (!editable()) return@setOnClickListener
                val value = if (withTime.isChecked) base + stamp else base
                if (File(file, "hero.json").exists()) {
                    val newDir = File(file.parentFile, HeroNames.slug(value))
                    require(newDir == file || !newDir.exists()) { "Tên thư mục đã tồn tại" }
                    require(newDir == file || file.renameTo(newDir)) { "Không đổi tên được thư mục" }
                    val m = meta(newDir).put("name", value).put("nameSource", "manual")
                    File(newDir, "hero.json").writeText(m.toString(2))
                    val mapFile = File(newDir.parentFile, "hero-folders.json")
                    if (mapFile.exists()) {
                        val map = JSONObject(mapFile.readText())
                        map.keys().asSequence().toList().forEach {
                            if (map.optString(it) ==
                                file.name
                            ) {
                                map.put(it, newDir.name)
                            }
                        }
                        mapFile.writeText(map.toString(2))
                    }
                } else {
                    File(file, "run.json").writeText(meta(file).put("label", value).toString(2))
                }
                dialog.dismiss()
                showHistory()
            } catch (e: Exception) {
                field.error = e.message
            }
        }
    }

    private var photoRevision = 0L
    private val photoRefresh = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (photoRevision != GamePhotoSync.revision) {
                photoRevision = GamePhotoSync.revision
                if (!FileJob.running && !selecting) showHistory()
            }
            historySearchHandler.postDelayed(this, 1500)
        }
    }

    /** Import only files newly created by confirmed Cờ Liên Quân Save Photo actions in a run. */
    private fun syncGamePhotoRun(runId: String) {
        if (!editable()) return
        FileJob.start(this, "Đang lấy ảnh mới từ Pictures", "Ảnh gốc Cờ Liên Quân")
        selected.clear()
        selecting = false
        showHistory()
        progress = FileProgress()
        Thread {
            val result = try {
                val stats = GamePhotoSession.importNew(this, runId, { FileJob.cancelled }) { n, total, name ->
                    FileJob.report(n.toLong(), total.toLong(), "Đang chép ảnh " + n + "/" + total, name)
                }
                val sameRun = (GamePhotoSession.state(this, runId)?.optInt("storageVersion", 1) ?: 1) >= 2
                "Trước lượt: " + stats.before + " ảnh · Sau lượt: " + stats.after +
                    " ảnh · Thêm: " + stats.added + " ảnh.\n" +
                    "Đã sao chép: " + stats.copied +
                    (if (sameRun) " ảnh vào cùng lượt thu thập." else " ảnh vào thư mục ảnh gốc của lượt cũ.") +
                    (if (stats.already > 0) " " + stats.already + " ảnh đã chép trước đó, không lặp." else "") +
                    (
                        if (stats.uncertain > 0) {
                            " Không lấy " + stats.uncertain +
                                " ảnh mới không khớp thao tác Save Photo được xác nhận."
                        } else {
                            ""
                        }
                        ) +
                    (if (stats.errors > 0) " Lỗi đọc " + stats.errors + " ảnh." else "") +
                    (if (stats.deferred > 0) " " + GamePhotoSession.nativeReviewSummary(this, runId).description else "") +
                    (
                        if (stats.pending > 0) {
                            " Còn " + stats.pending +
                                " lần lưu chưa thấy ảnh tương ứng trong Pictures; app sẽ tự thử lại."
                        } else {
                            ""
                        }
                        ) +
                    (if (stats.cancelled) " Đã hủy giữa chừng, có thể đồng bộ lại." else "") +
                    " Ảnh cá nhân trong Pictures vẫn giữ nguyên."
            } catch (e: Exception) {
                "Chưa đồng bộ được Pictures: " + (e.message ?: "Lỗi đọc ảnh") +
                    ". Bạn có thể chọn lại thư mục nguồn và thử lại; ảnh gốc không bị xóa."
            }
            FileJob.finish(result)
            GamePhotoSync.request(this)
        }.start()
    }

    private fun gamePhotosDialog() {
        if (FileJob.running) {
            message("Đang xử lý ảnh, vui lòng chờ hoàn tất.")
            return
        }
        val run = GamePhotoSession.lastRun(this)
        val state = run?.let { GamePhotoSession.state(this, it) }
        val before = state?.optInt("before", -1) ?: -1
        val saved = state?.optJSONArray("saves")?.length() ?: 0
        val pending = state?.optInt("pending", 0) ?: 0
        val info =
            "Game lưu tại /storage/emulated/0/Pictures. Hãy chọn đúng thư mục Pictures trong Bộ nhớ trong.\n\nThư mục nguồn: " +
                GamePhotoImport.sourceLabel(this) +
                (
                    if (before >= 0) {
                        "\nLượt gần nhất: " + run +
                            "\nSố ảnh trước lượt: " + before +
                            "\nSố thao tác Save Photo đã xác nhận: " + saved +
                            "\nĐã có trong app: " + (state?.optInt("imported", 0) ?: 0) +
                            (if (state?.has("after") == true) "\nSố ảnh sau lượt: " + state.optInt("after") else "") +
                            (if (pending > 0) "\nĐang chờ ảnh xuất hiện / đọc lại: " + pending else "")
                    } else {
                        "\nChưa có lượt tải ảnh gốc nào được ghi mốc."
                    }
                    ) +
                "\n\nVới lượt mới, sau Save Photo → Sure, app tự chép ảnh vào Ảnh gốc trong cùng lượt thu thập. Không cần nhập thủ công. " +
                "Ảnh được phân loại theo mục đang thu thập: Quân cờ, chiêu, Phe, Nghề, Trang bị và ba nhóm Chúc Phúc. " +
                "Chỉ sao chép ảnh mới khớp thao tác lưu, không quét chép ảnh cũ trong Pictures."
        val options = arrayOf(
            "Chọn / đổi thư mục Pictures",
            "Thử đồng bộ lại ảnh đang chờ",
            "Mở ảnh gốc của lượt gần nhất"
        )
        // AlertDialog's message hides its item list. Use explicit buttons so source setup and
        // the imported gallery remain reachable even with a long session summary.
        val body = Ui.stack(this).apply { setPadding(dp(20), dp(4), dp(20), dp(12)) }
        val dialog = AlertDialog.Builder(this).setTitle("Ảnh gốc Cờ Liên Quân")
            .setView(ScrollView(this).apply { addView(body) }).setNegativeButton("Đóng", null).create()
        options.forEachIndexed { i, label ->
            body.addView(
                Ui.button(this, label, action = {
                    dialog.dismiss()
                    when (i) {
                        0 -> {
                            try {
                                startActivityForResult(
                                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                                        putExtra(
                                            DocumentsContract.EXTRA_INITIAL_URI,
                                            android.net.Uri.parse(
                                                "content://com.android.externalstorage.documents/document/primary%3APictures"
                                            )
                                        )
                                        addFlags(
                                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                                        )
                                    },
                                    GamePhotoImport.REQUEST_FOLDER
                                )
                            } catch (e: Exception) {
                                message("Không chọn được Pictures: " + (e.message ?: "Lỗi mở bộ chọn"))
                            }
                        }
                        1 -> if (!GamePhotoImport.hasSource(this)) {
                            gamePhotosDialog()
                        } else if (run == null) {
                            message("Hãy chạy macro Cờ Liên Quân, bật nhóm Tải ảnh gốc và lưu ảnh trước.")
                        } else {
                            syncGamePhotoRun(run)
                        }
                        2 -> {
                            val images = if (run != null && (state?.optInt("storageVersion", 1) ?: 1) >= 2) {
                                File(captures, "$run/${ChessCaptureFiles.NATIVE_FOLDER}")
                            } else {
                                File(captures, GamePhotoImport.ROOT)
                            }
                            if (images.isDirectory) {
                                settingsShown = false
                                historyTrail.add(folder)
                                folder = images
                                selected.clear()
                                showHistory()
                            } else {
                                message("Chưa có ảnh gốc nào được sao chép.")
                            }
                        }
                    }
                }),
                LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) }
            )
        }
        body.addView(Ui.text(this, info, 13f, Ui.muted).apply { setPadding(0, dp(12), 0, 0) })
        dialog.show()
    }

    private fun importMenu() {
        AlertDialog.Builder(
            this
        ).setTitle("Nhập file").setItems(arrayOf("Ảnh và thư mục từ ZIP", "Macro từ JSON", "Thiết lập tự đồng bộ ảnh gốc")) {
                _,
                i
            ->
            if (!editable()) return@setItems
            if (i == 2) {
                gamePhotosDialog()
            } else {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        type = if (i == 0) "application/zip" else "application/json"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    },
                    if (i == 0) 12 else 10
                )
            }
        }.show()
    }

    private fun help() {
        val dialog = AlertDialog.Builder(this).setTitle("Hướng dẫn").setMessage(
            "1. Bật Trợ năng cho AOV Collector.\n" +
                "2. Mở bảng nổi, vào Liên Quân.\n" +
                "3. Chạm dòng việc trên bảng, chọn việc rồi Chạy.\n\n" +
                "Tạm dừng giữ chỗ đang chạy. ■ kết thúc lượt, ảnh vẫn giữ. − thu gọn bảng, việc vẫn chạy. " +
                "Kéo bảng xuống thùng rác để đóng.\n\n" +
                "Mỗi lượt là một mục ở trang chính. Giữ một mục để chọn nhiều, lưu ZIP hoặc xóa; ⋮ để đổi tên.\n\n" +
                "Icon: game-icons.net (CC BY 3.0)."
        ).setPositiveButton("Đã hiểu", null)
        if (CrashLog.file(this).exists()) dialog.setNeutralButton("Nhật ký lỗi") { _, _ -> showLog("Nhật ký lỗi") }
        dialog.show()
    }

    /** Choose Pictures or any folder in Android Files. Copy originals without creating a ZIP. */
    private fun requestCopy(files: List<File>) {
        if (files.isEmpty() || !editable()) return
        pendingCopy = files
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                )
            }
            startActivityForResult(intent, copyFolderRequest)
        } catch (e: Exception) {
            message("Không mở được bộ chọn thư mục: " + (e.message ?: "Không hỗ trợ"))
        }
    }

    /** Copy runs/folders/selected images to the chosen Android document directory, preserving their tree. */
    private fun copySelectedTo(uri: android.net.Uri, flags: Int) {
        val selections = pendingCopy.toList()
        if (selections.isEmpty()) {
            message("Chưa chọn ảnh để sao chép.")
            return
        }
        if (!editable()) return
        val perms = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (perms and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0) {
            message("Thư mục đã chọn không cấp quyền ghi. Vui lòng chọn thư mục khác.")
            return
        }
        try {
            contentResolver.takePersistableUriPermission(uri, perms)
        } catch (e: Exception) {
            message("Không giữ được quyền ghi thư mục. Chọn lại thư mục Pictures hoặc thư mục bạn có quyền truy cập.")
            return
        }
        FileJob.start(this, "Đang sao chép ảnh", "Sao chép ảnh")
        selected.clear()
        selecting = false
        showHistory()
        progress = FileProgress()
        Thread {
            val result = try {
                val items = PictureCopyPlan.create(captures, selections)
                val stat = PictureFolderCopy.copy(this, uri, items, { FileJob.cancelled }) { bytes, total, number, count, name ->
                    FileJob.report(bytes, total, "Đã xử lý " + number + "/" + count + " ảnh · " + Format.sizes(bytes, total), name)
                }
                "Đã sao chép " + stat.copied + " ảnh." +
                    (if (stat.skipped > 0) " Bỏ qua " + stat.skipped + " ảnh cùng tên đã có (không ghi đè)." else "") +
                    " Ảnh gốc vẫn còn trong AOV Collector."
            } catch (e: ZipFiles.Cancelled) {
                "Đã hủy sao chép. Các ảnh đã chép vẫn giữ trong thư mục đích; ảnh gốc không thay đổi."
            } catch (e: Exception) {
                "Sao chép chưa hoàn tất: " + (e.message ?: "Lỗi truy cập thư mục") +
                    ". Các ảnh đã chép vẫn giữ nguyên; ảnh gốc không bị xóa."
            } finally {
                try {
                    contentResolver.releasePersistableUriPermission(uri, perms)
                } catch (_: Exception) {}
            }
            FileJob.finish(result)
        }.start()
    }

    /** [name]: what the ZIP is offered as, for example one going of a run; a time-stamped name otherwise. */
    private fun requestExport(files: List<File>, name: String? = null) {
        if (files.isEmpty() || !editable()) return
        pendingExport = files
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/zip"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, name ?: "aov-${System.currentTimeMillis()}.zip")
            },
            11
        )
    }

    /** The rows of [part] in its run's folder: its top folders and loose pictures, not those of the way into the game. */
    private fun partRows(run: File, part: RunSessions.Part) = part.folders + part.loose.filter { it.parentFile == run }

    /**
     * Saves what is selected. Inside a run's folder, the run's records (run.json, pro-progress.json…) come along, so a
     * part can be read on its own; when the selection is whole goings of the run, the ZIP is exactly those goings and
     * is named after them.
     */
    private fun exportSelected() {
        val chosen = selected.toList()
        val run = folder?.takeIf { it.parentFile == captures && chosen.isNotEmpty() && chosen.all { f -> f.parentFile == it } }
            ?: return requestExport(chosen)
        val parts = RunSessions.parts(run)
        val whole = parts.filter { part -> partRows(run, part).let { it.isNotEmpty() && selected.containsAll(it) } }
        if (parts.size >= 2 && whole.isNotEmpty() && whole.flatMap { partRows(run, it) }.toSet() == chosen.toSet()) {
            requestExport(RunSessions.files(run, whole), RunSessions.zipName(run, whole))
        } else {
            requestExport(RunSessions.records(run) + chosen)
        }
    }

    /** "pro-031 → pro-053 · 23 thư mục · 138 ảnh · 160 MB": what one going of a run wrote. */
    private fun partSummary(part: RunSessions.Part): String = listOfNotNull(
        part.folders.takeIf { it.isNotEmpty() }?.let { f ->
            (if (f.size == 1) title(f.first()) else title(f.first()) + " → " + title(f.last())) + " · ${f.size} thư mục"
        },
        "${part.photos} ảnh",
        Format.size(part.bytes)
    ).joinToString(" · ")

    /** The head of one going's folders in a run that went on after a pause: when it ran, what it wrote, and its own ZIP. */
    private fun addPartHead(body: LinearLayout, run: File, part: RunSessions.Part, rows: List<File>) {
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(if (body.childCount == 0) 2 else 16), 0, dp(6))
        }
        val text = Ui.stack(this)
        text.addView(Ui.text(this, "Lần ${part.number} · " + RunSessions.span(part), 15f, Ui.ink, true))
        text.addView(
            Ui.text(this, partSummary(part), 12f, Ui.muted).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        head.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        val all = rows.isNotEmpty() && selected.containsAll(rows)
        head.addView(
            Ui.text(
                this,
                if (!selecting) {
                    "Lưu ZIP"
                } else if (all) {
                    "Bỏ chọn"
                } else {
                    "Chọn lần này"
                },
                13f,
                Ui.accent,
                true
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(4), dp(10))
                contentDescription = (if (selecting) "Chọn" else "Lưu ZIP") + " lần chạy ${part.number}"
                setOnClickListener {
                    if (!selecting) {
                        requestExport(RunSessions.files(run, listOf(part)), RunSessions.zipName(run, listOf(part)))
                    } else {
                        if (all) selected.removeAll(rows.toSet()) else selected.addAll(rows)
                        showHistory()
                    }
                }
            },
            LinearLayout.LayoutParams(-2, dp(48))
        )
        body.addView(head)
    }

    /** Picks goings of [run] to save in one ZIP; the last one is picked to start with. */
    private fun partsDialog(run: File) {
        val parts = RunSessions.parts(run)
        if (parts.size < 2) return message("Lượt này chỉ chạy một lần; dùng Lưu thư mục thành ZIP.")
        val checked = BooleanArray(parts.size) { it == parts.lastIndex }
        val labels = parts.map { "Lần ${it.number} · " + RunSessions.span(it) + "\n" + partSummary(it) }
        AlertDialog.Builder(this).setTitle("Lưu ZIP theo lần chạy")
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Lưu ZIP") { _, _ ->
                val chosen = parts.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) {
                    message("Chưa chọn lần chạy nào")
                } else {
                    requestExport(RunSessions.files(run, chosen), RunSessions.zipName(run, chosen))
                }
            }
            .setNegativeButton("Hủy", null).show()
    }

    @Deprecated("Legacy activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (GamePhotoCleanupDialog.handleActivityResult(this, requestCode, resultCode, data)) return
        if (resultCode != RESULT_OK) {
            if (requestCode == AfterRun.REQUEST_FOLDER || requestCode == AfterRun.REQUEST_ZIP) {
                AfterRunSettings.show(this) { showHistory() }
            }
            return
        }
        val uri = data?.data ?: return
        if (requestCode == AfterRun.REQUEST_FOLDER || requestCode == AfterRun.REQUEST_ZIP) {
            try {
                if (requestCode == AfterRun.REQUEST_FOLDER) AfterRun.choose(this, uri) else AfterRun.chooseZip(this, uri)
                AfterRunSettings.show(this) { showHistory() }
            } catch (e: Exception) {
                message("Không chọn được Drive: " + (e.message ?: "Lỗi quyền thư mục"))
            }
            return
        }
        if (!editable()) return
        if (requestCode == GamePhotoImport.REQUEST_FOLDER) {
            try {
                GamePhotoImport.choose(this, uri)
                GamePhotoSync.request(this)
                showHistory()
                gamePhotosDialog()
            } catch (
                e: Exception
            ) {
                message("Không chọn được thư mục ảnh: " + (e.message ?: "Lỗi quyền truy cập"))
            }
            return
        }
        if (requestCode == copyFolderRequest) {
            copySelectedTo(uri, data.flags)
            return
        }
        if (requestCode == 10) {
            try {
                val raw =
                    contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var n = input.read(buffer)
                        while (n !=
                            -1
                        ) {
                            require(out.size() + n <= 1024 * 1024) { "Macro tối đa 1 MB" }
                            out.write(buffer, 0, n)
                            n = input.read(buffer)
                        }
                        out.toString("UTF-8")
                    }
                        ?: error("Không đọc được file")
                MacroStore.archive(this, raw)
                message("Đã thêm macro. Mở Bảng nổi → Chọn macro → Macro đã nhập để chọn.")
            } catch (e: Exception) {
                message(e.message ?: "Không nhập được macro")
            }
            return
        }
        val exporting = requestCode == 11
        // The job may outlive this screen, which loses its access to the chosen file when it closes.
        if (exporting) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
        }
        FileJob.start(this, if (exporting) "Đang lưu ZIP" else "Đang nhập ZIP", if (exporting) "Lưu ZIP" else "Nhập ZIP")
        selected.clear()
        selecting = false
        showHistory()
        progress = FileProgress()
        Thread {
            val result = try {
                if (exporting) {
                    val entries = pendingExport.flatMap {
                        if (it.isDirectory) it.walkTopDown().filter { f -> f.isFile }.toList() else listOf(it)
                    }.filter(CaptureExports::include).distinctBy { it.canonicalPath }
                    require(entries.isNotEmpty()) { "Không có file để lưu" }
                    val out = contentResolver.openOutputStream(uri) ?: error("Không mở được nơi lưu")
                    val parts = try {
                        ZipFiles.export(entries, captures, out, { FileJob.cancelled }) { done, all, number, part, name ->
                            FileJob.report(done, all, "Phần $part · file $number/${entries.size} · ${Format.sizes(done,all)}", name)
                        }
                    } catch (
                        e: Exception
                    ) {
                        if (FileJob.cancelled) {
                            try {
                                DocumentsContract.deleteDocument(contentResolver, uri)
                            } catch (
                                _: Exception
                            ) {}
                        }
                        throw e
                    }
                    "Đã lưu ZIP gồm ${entries.size} file, chia thành ${parts.size} ZIP nhỏ dưới 450 MB theo thứ tự chữ cái · ${Format.size(
                        parts.sumOf {
                            it.bytes
                        }
                    )}."
                } else {
                    var total = 0L
                    var count = 0
                    var imageCount = 0
                    val made = linkedSetOf<File>()
                    val prefix = "import-${System.currentTimeMillis()}-"
                    // Progress follows how much of the ZIP has been read.
                    val size = try {
                        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                            if (it.moveToFirst() &&
                                !it.isNull(0)
                            ) {
                                it.getLong(0)
                            } else {
                                -1L
                            }
                        }
                            ?: -1L
                    } catch (_: Exception) {
                        -1L
                    }
                    var read = 0L
                    val source = object : java.io.FilterInputStream(contentResolver.openInputStream(uri) ?: error("Không đọc được ZIP")) {
                        override fun read(): Int = super.read().also { if (it >= 0) read++ }

                        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) read += it }
                    }

                    fun take(zip: java.util.zip.ZipInputStream, outer: Boolean) {
                        var entry = zip.nextEntry
                        while (entry != null) {
                            require(++count <= 20000) { "ZIP có quá nhiều file" }
                            val parts = entry.name.trimEnd('/').split('/')
                            require(
                                parts.all {
                                    it.isNotBlank() && it != ".." && it != "." && !it.contains('\\')
                                }
                            ) { "Đường dẫn ZIP không hợp lệ" }
                            // An export from v0.4.5 holds part ZIPs, read in turn as they stream out of it.
                            if (outer && !entry.isDirectory && parts.size == 1 && parts[0].endsWith(".zip", true)) {
                                java.util.zip.ZipInputStream(object : java.io.FilterInputStream(zip) {
                                    override fun close() {}
                                }).use { take(it, false) }
                            } else if (!entry.isDirectory &&
                                parts.size in 2..8 &&
                                (listOf("png", "jpg", "jpeg", "webp", "json", "jsonl").any { parts.last().endsWith("." + it, true) })
                            ) {
                                require(parts[0].matches(Regex("[a-zA-Z0-9_-]{1,200}"))) { "Tên thư mục không hợp lệ" }
                                val dir = File(captures, prefix + parts[0]).apply { mkdirs() }
                                made.add(dir)
                                val target = File(dir, parts.drop(1).joinToString("/"))
                                require(
                                    target.canonicalPath.startsWith(
                                        dir.canonicalPath + "/"
                                    )
                                )
                                target.parentFile?.mkdirs()
                                target.outputStream().use { out ->
                                    val buffer = ByteArray(8192)
                                    var n = zip.read(buffer)
                                    var fileSize = 0L
                                    while (n !=
                                        -1
                                    ) {
                                        total += n
                                        fileSize += n
                                        require(
                                            total < 5L * 1024 * 1024 * 1024 &&
                                                fileSize < 64L * 1024 * 1024 &&
                                                filesDir.usableSpace > 30L * 1024 * 1024
                                        ) {
                                            "File quá lớn hoặc không đủ dung lượng"
                                        }
                                        out.write(buffer, 0, n)
                                        if (FileJob.cancelled) throw ZipFiles.Cancelled()
                                        FileJob.report(
                                            read,
                                            size,
                                            "$imageCount ảnh · " + (
                                                if (size >
                                                    0
                                                ) {
                                                    Format.sizes(read, size)
                                                } else {
                                                    Format.size(read)
                                                }
                                                ),
                                            parts.joinToString("/")
                                        )
                                        n =
                                            zip.read(buffer)
                                    }
                                }
                                if (GamePhotoImport.isImage(target)) imageCount++
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                    try {
                        java.util.zip.ZipInputStream(source).use { take(it, true) }
                    } catch (
                        e: Exception
                    ) {
                        made.forEach { it.deleteRecursively() }
                        throw e
                    }
                    "Đã nhập $imageCount ảnh."
                }
            } catch (
                e: Exception
            ) {
                if (FileJob.cancelled) {
                    if (exporting) "Đã hủy lưu ZIP; file ZIP dở đã được xóa." else "Đã hủy nhập ZIP; phần đã nhập được xóa."
                } else {
                    "Không hoàn tất: ${e.message}"
                }
            }
            if (exporting) {
                try {
                    contentResolver.releasePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                } catch (_: Exception) {}
            }
            FileJob.finish(result)
        }.start()
    }

    /**
     * The Garena test account a run with "Kiểm tra UID" logs in with when the game is on another account. The
     * password is encrypted by the phone's keystore and never shown again; only the UID and account name are.
     */
    private fun accountDialog() {
        val accounts = Accounts.list(this)
        val body = Ui.stack(this).apply { setPadding(dp(22), dp(6), dp(22), 0) }
        body.addView(
            Ui.text(
                this,
                Accounts.problem(this) ?: if (accounts.isEmpty()) {
                    "Chưa có tài khoản đã lưu. Bấm Thêm tài khoản để thiết lập."
                } else {
                    "Đã lưu ${accounts.size} tài khoản. Chọn tài khoản muốn dùng mỗi khi bắt đầu lượt có Kiểm tra UID."
                },
                13f,
                Ui.muted
            )
        )
        val dialog = AlertDialog.Builder(this).setTitle("Tài khoản đã lưu")
            .setView(
                ScrollView(this).apply {
                    addView(body)
                }
            ).setPositiveButton("Thêm tài khoản", null).setNegativeButton("Đóng", null).create()
        for (account in accounts) {
            body.addView(
                Ui.text(
                    this,
                    account.caption +
                        if (account.id == Accounts.selectedId(this)) " · mặc định" else "",
                    14f,
                    Ui.ink,
                    true
                ).apply {
                    setPadding(0, dp(14), 0, 0)
                }
            )
            val actions = LinearLayout(this)

            fun action(label: String, then: () -> Unit) {
                actions.addView(Ui.button(this, label, action = then), LinearLayout.LayoutParams(0, dp(44), 1f))
            }
            action("Mặc định") {
                try {
                    Accounts.select(this, account.id)
                    dialog.dismiss()
                    showHistory()
                    accountDialog()
                } catch (
                    e: Exception
                ) {
                    Toast.makeText(this, e.message, Toast.LENGTH_SHORT).show()
                }
            }
            action("Sửa") {
                dialog.dismiss()
                accountEditor(account)
            }
            action("Xóa") {
                AlertDialog.Builder(this).setTitle("Xóa tài khoản đã lưu?")
                    .setMessage(account.caption).setPositiveButton("Xóa") { _, _ ->
                        try {
                            Accounts.remove(this, account.id)
                            dialog.dismiss()
                            showHistory()
                            accountDialog()
                        } catch (
                            e: Exception
                        ) {
                            Toast.makeText(this, e.message, Toast.LENGTH_SHORT).show()
                        }
                    }.setNegativeButton("Giữ lại", null).show()
            }
            body.addView(actions)
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dialog.dismiss()
            accountEditor(null)
        }
    }

    private fun accountEditor(account: Accounts.Summary?) {
        val body = Ui.stack(this).apply { setPadding(dp(22), dp(6), dp(22), 0) }
        body.addView(
            Ui.text(
                this,
                "Bật Kiểm tra UID và Tự mở game trong tác vụ. Khi bấm Chạy, chọn tài khoản muốn dùng; app kiểm tra UID và đăng nhập Garena nếu cần. Mật khẩu được mã hóa trong máy và không xuất vào ZIP.",
                12f,
                Ui.muted
            )
        )
        val label = Ui.field(this, "Tên gợi nhớ (tùy chọn)", account?.label ?: "")
        val uid = Ui.field(this, "UID (xem trong game: hồ sơ → UID)", account?.uid ?: "", true)
        val user = Ui.field(this, "Tài khoản Garena, email hoặc số điện thoại", account?.user ?: "")
        val password = Ui.field(this, "Mật khẩu", "").apply {
            inputType =
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        if (account?.ready == true) password.hint = "Mật khẩu (để trống để giữ mật khẩu cũ)"
        listOf(label, uid, user, password).forEach { body.addView(it) }
        if (account != null &&
            !account.ready
        ) {
            body.addView(
                Ui.text(this, "Tài khoản cũ vẫn còn UID; hãy nhập lại tên đăng nhập và mật khẩu để dùng tiếp.", 12f, Ui.warning)
            )
        }
        val dialog = AlertDialog.Builder(this).setTitle(if (account == null) "Thêm tài khoản" else "Sửa tài khoản")
            .setView(ScrollView(this).apply { addView(body) }).setPositiveButton("Lưu", null).setNegativeButton("Hủy", null).create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                Accounts.save(
                    this,
                    uid.text.toString().trim(),
                    user.text.toString(),
                    password.text.toString(),
                    account?.id,
                    label.text.toString()
                )
                dialog.dismiss()
                showHistory()
                accountDialog()
                Toast.makeText(this, "Đã lưu tài khoản", Toast.LENGTH_SHORT).show()
            } catch (
                e: Exception
            ) {
                password.error = e.message ?: "Không lưu được"
            }
        }
    }

    /** The way into the game step by step: each screenshot the run decided on, what it decided and where it tapped. */
    private fun entrySteps(dir: File) {
        val steps = try {
            File(dir, "steps.jsonl").readLines().filter { it.isNotBlank() }.map { JSONObject(it) }
        } catch (
            _: Exception
        ) {
            emptyList()
        }
        if (steps.isEmpty()) {
            message("Chưa có bước nào được lưu.")
            return
        }
        historyRoot = null
        val root = shell()
        val content = Ui.stack(this).apply { setPadding(dp(16), dp(6), dp(16), dp(12)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(
            Ui.text(this, "‹", 30f, Ui.accent).apply {
                setPadding(dp(4), 0, dp(14), 0)
                contentDescription = "Về danh sách"
                setOnClickListener { showHistory() }
            }
        )
        top.addView(Ui.text(this, "Các bước vào game", 19f, Ui.ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        val counter = Ui.text(this, "", 13f, Ui.muted, true)
        top.addView(counter)
        content.addView(top)
        val caption = Ui.text(this, "", 14f, Ui.ink).apply { setPadding(0, dp(4), 0, 0) }
        content.addView(caption)
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.shape(Ui.media, dp(14))
            clipToOutline = true
        }
        content.addView(image, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        val nav = LinearLayout(this)
        var pos = 0

        fun show(i: Int) {
            pos = i.coerceIn(0, steps.size - 1)
            val step = steps[pos]
            counter.text = "${pos + 1}/${steps.size}"
            val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(step.optLong("time")))
            caption.text = "Bước ${step.optInt("n")} · $time · ${step.optString("what")}"
            val file = step.optString("image").takeIf { it.isNotEmpty() && it != "null" }?.let { File(dir, it) }
            val bitmap = file?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.copy(Bitmap.Config.ARGB_8888, true) }
            if (bitmap != null && !step.isNull("x")) {
                // Where the run tapped: a red ring.
                val x = (step.optDouble("x") * bitmap.width).toFloat()
                val y = (step.optDouble("y") * bitmap.height).toFloat()
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.RED
                    style = Paint.Style.STROKE
                    strokeWidth = bitmap.width / 160f
                }
                Canvas(bitmap).apply {
                    drawCircle(x, y, bitmap.width / 40f, paint)
                    drawCircle(
                        x,
                        y,
                        bitmap.width / 300f,
                        paint.apply {
                            style =
                                Paint.Style.FILL
                        }
                    )
                }
            }
            if (bitmap != null) image.setImageBitmap(bitmap) else image.setImageDrawable(null)
            if (bitmap == null) caption.text = caption.text.toString() + "\n(Không lưu ảnh ở bước này)"
        }
        nav.addView(Ui.button(this, "‹ Bước trước") { show(pos - 1) }, LinearLayout.LayoutParams(0, dp(46), 1f))
        nav.addView(
            Ui.button(this, "Bước sau ›", true) {
                show(pos + 1)
            },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(10) }
        )
        content.addView(nav, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(content, LinearLayout.LayoutParams(-1, -1))
        show(0)
    }

    private class ActionIcon(val kind: String, val color: Int) : Drawable() {
        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = this@ActionIcon.color
                style = Paint.Style.STROKE
                strokeWidth = 1.8f
                strokeCap =
                    Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            when (kind) {
                "access" -> {
                    canvas.drawCircle(12f, 4f, 2f, p)
                    canvas.drawLine(4f, 9f, 20f, 9f, p)
                    canvas.drawLine(12f, 7f, 12f, 15f, p)
                    canvas.drawLine(12f, 15f, 7f, 22f, p)
                    canvas.drawLine(12f, 15f, 17f, 22f, p)
                }
                "account" -> {
                    canvas.drawCircle(12f, 8f, 4.5f, p)
                    val path = Path().apply {
                        moveTo(3f, 22f)
                        quadTo(3f, 14f, 12f, 14f)
                        quadTo(21f, 14f, 21f, 22f)
                    }
                    canvas.drawPath(path, p)
                }
                // Giao diện: a circle, its right half filled, light and dark side by side.
                "theme" -> {
                    canvas.drawCircle(12f, 12f, 9f, p)
                    p.style = Paint.Style.FILL
                    canvas.drawPath(
                        Path().apply {
                            arcTo(3f, 3f, 21f, 21f, -90f, 180f, true)
                            close()
                        },
                        p
                    )
                }
                "import" -> {
                    canvas.drawLine(12f, 2f, 12f, 15f, p)
                    canvas.drawLine(7f, 10f, 12f, 15f, p)
                    canvas.drawLine(17f, 10f, 12f, 15f, p)
                    val path = Path().apply {
                        moveTo(3f, 15f)
                        lineTo(3f, 21f)
                        lineTo(21f, 21f)
                        lineTo(21f, 15f)
                    }
                    canvas.drawPath(path, p)
                }
                else -> {
                    canvas.drawRoundRect(2f, 3f, 21f, 20f, 3f, 3f, p)
                    p.style = Paint.Style.FILL
                    canvas.drawRoundRect(11f, 11f, 23f, 23f, 3f, 3f, p)
                }
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(filter: ColorFilter?) {}

        @Deprecated("Deprecated API")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
