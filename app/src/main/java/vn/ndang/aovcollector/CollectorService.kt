package vn.ndang.aovcollector

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject
import vn.ndang.aovcollector.ChessWikiReader.NativeResult

class CollectorService : AccessibilityService() {
    companion object {
        var current: CollectorService? = null

        @Volatile var libraryBusy = false
        const val TAP_MS = 100L

        /** Looks, about 1.6 s apart, for a newly opened hero page to stop changing ([heroSettled]). */
        const val HERO_SETTLE_LOOKS = 8

        /** Touches to bring a new hero's page back from its opening animation ([heroSettled]). */
        const val HERO_INTRO_TAPS = 4

        /** Looks for the "Chi tiết" menu or the attributes after a tap, and taps again for the attributes. */
        const val HERO_PANEL_LOOKS = 2
        const val HERO_PANEL_TAPS = 2

        /** Time for the hidden panel's window change to reach input dispatch before touching the game. */
        const val SHIELD_MS = 150L
        const val GESTURE_RETRIES = 2

        /** How long a touch waits for a passing window of the phone's own to leave, looked at every step. */
        const val WINDOW_WAIT_MS = 30_000L
        const val WINDOW_WAIT_STEP_MS = 1_000L

        /**
         * The official game's package, which macros and the test fixtures name. A run drives [game]: this one, or the
         * test server when it is chosen in Cài đặt nhanh ([GameVariant]).
         */
        const val GAME = "com.garena.game.kgvn"

        /** The account chosen for the last run, offered first next time: a saved account's id or [Accounts.CURRENT]. */
        const val LAST_RUN_ACCOUNT = "lastRunAccount"

        /** Runs that take heroes one after another from the list: its first cards, or heroes by name. */
        val LISTED = setOf("all", "pick")

        /** Android accepts one accessibility screenshot per second; a little margin avoids a refused one. */
        const val SHOT_INTERVAL_MS = 1050L
        const val FAST_SHOT_INTERVAL_MS = 400L

        /** Screenshots saved in the background at once before the macro waits for the disk. */
        const val MAX_PENDING_SAVES = 2

        /** The time a form worked out for the task it made, "<timing hash>:<seconds>", until a run of it tells better. */
        const val FORM_ESTIMATE = "formEstimate"
        const val PICKER_TITLE = "Chọn việc"
        const val RUN_ACCOUNT_TITLE = "Tài khoản cho lượt"

        /** The task list's names, in [TaskIcons.builtInModes] order. */
        val TASK_NAMES = listOf(
            "Lấy thông tin tướng",
            "Trang phục tướng",
            "Thống kê tướng",
            "Chiến khu",
            "Cờ Liên Quân",
            "Đề cử Pro",
            "Trang bị",
            "Mã mời sự kiện"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    /** Reads Bách khoa screenshots apart from [io], so a look never waits behind PNG writes. */
    private val chessReads = Executors.newSingleThreadExecutor()

    /** Records Save Photo for the Pictures import, whose lock can be held while it copies files. */
    private val chessMarks = Executors.newSingleThreadExecutor()
    private var gestureDebug: GestureDebugOverlay? = null
    private var debugGeneration = 0
    internal val gestureDebugView: View? get() = gestureDebug?.overlayView
    private var debugCaptureHidden = false
    private val debugCaptureShield = CaptureOverlayShield {
        debugCaptureHidden = it
        gestureDebug?.shield(it)
        calibrationEditor?.shield(it)
    }

    private fun clearGestureDebug() {
        debugGeneration++
        gestureDebug?.clear()
    }

    internal fun updateGestureDebug() {
        clearGestureDebug()
        gestureDebug = if (uiPrefs.getBoolean(GestureDebugOverlay.PREFERENCE, false)) {
            GestureDebugOverlay(this, handler).also { it.shield(debugCaptureHidden) }
        } else {
            null
        }
    }

    private val calibrationStore by lazy { CalibrationStore(getSharedPreferences("gesture-calibration", MODE_PRIVATE)) }
    private var teaching = false
    private var teachingGesture = 0
    private var teachingDispatch = false
    private var teachingWaitStarted = 0L
    private var teachingWaitMs = 0L
    private var calibrationSession = 0
    private var teachingEntry = false
    private var teachingEntryGeneration = 0
    private var calibrationEditor: GestureCalibrationEditor? = null
    private var calibrationTesting = false
    private var gesturesInFlight = 0
    internal val calibrationView: View? get() = calibrationEditor?.view

    // Metadata-only snapshots. Shared only by the user's explicit copy action, never collection history.
    internal var calibrationAttemptDiagnostic: String = "not-attempted"
        private set
    internal var calibrationSafetyDiagnostic: String = "not-checked"
        private set
    internal var calibrationRefusal: CalibrationRefusal? = null
        private set
    private var calibrationSafetyReason = "not-checked"

    /**
     * AccessibilityService can keep a portrait currentWindowMetrics snapshot after the
     * actual display rotates into a full-screen landscape game (observed in API30 CI).
     * Use physical maximum metrics ONLY when the real accessibility window inventory
     * positively verifies that the focused game covers that entire display. Otherwise
     * retain the current window and let safety checks reject ambiguous geometry.
     */
    private fun gameWindowMetrics(): android.view.WindowMetrics {
        val current = wm.currentWindowMetrics
        val maximum = wm.maximumWindowMetrics
        if (current.bounds == maximum.bounds) return current
        val b = maximum.bounds
        val full = WindowArea(b.left, b.top, b.right, b.bottom)
        val verified = runCatching {
            foregroundWindows().any {
                it.application && it.packageName == game && it.focused && it.active && it.bounds == full
            }
        }.getOrDefault(false)
        return if (verified) maximum else current
    }

    internal fun calibrationProfile(): CalibrationProfile {
        val metrics = gameWindowMetrics()
        val b = metrics.bounds
        val i = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return CalibrationProfile(b.width(), b.height(), wm.defaultDisplay.rotation, i.left, i.top, i.right, i.bottom)
    }

    private fun calibrationGestures(action: CalibrationAction, points: List<CalibrationPoint>): List<GestureDescription> {
        val b = screen()

        fun path() = Path().apply {
            moveTo((points[0].x * (b.width() - 1)).toFloat(), (points[0].y * (b.height() - 1)).toFloat())
            if (points.size == 2) lineTo((points[1].x * (b.width() - 1)).toFloat(), (points[1].y * (b.height() - 1)).toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path(), 0, action.durationMs, action.holdMs > 0)
        val first = GestureDescription.Builder().addStroke(stroke).build()
        if (action.holdMs == 0L) return listOf(first)
        val end = points.last()
        val hold = stroke.continueStroke(
            Path().apply {
                moveTo((end.x * (b.width() - 1)).toFloat(), (end.y * (b.height() - 1)).toFloat())
            },
            0,
            action.holdMs,
            false
        )
        return listOf(first, GestureDescription.Builder().addStroke(hold).build())
    }

    private fun calibratedTouch(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, null, then)

    private fun calibratedTouch(action: CalibrationAction, target: GameScreens.Word?, then: (Boolean) -> Unit) {
        if (calibrationEditor != null || !running) return then(false)
        val points = calibrationStore.resolve(calibrationProfile(), action)
        if (points.isEmpty()) {
            note(GestureFailureText.note(action.label, "invalid-points", 0))
            return then(false)
        }
        touchGameTarget(calibrationGestures(action, points), points.size == 1, target, action.label, then, action = action)
    }

    private var restoreTeachingState: (() -> Unit)? = null

    /** Isolate the dry-run cursor, including the readers' in-memory resume caches. */
    private fun isolateTeachingState() {
        val oldMacro = macro
        val oldIndex = index
        val oldRun = runId
        val oldAccount = runAccountId
        val oldUid = runAccountUid
        val oldListRef = listRef
        val oldListTotal = listTotal
        val oldSweep = sweepState
        val oldRanking = rankingDone
        val oldBoard = boardNext
        val oldPlayers = boardPlayers
        val oldNames = boardNames.toMap()
        val oldSkill = skillForm
        val oldActive = activeMs
        val oldEntry = entryMs
        val oldStopped = stopped
        val oldFailure = failure
        val oldRetries = unsavedRetries
        restoreTeachingState = {
            macro = oldMacro
            index = oldIndex
            runId = oldRun
            runAccountId = oldAccount
            runAccountUid = oldUid
            listRef = oldListRef
            listTotal = oldListTotal
            sweepState = oldSweep
            rankingDone = oldRanking
            boardNext = oldBoard
            boardPlayers = oldPlayers
            boardNames.clear()
            boardNames.putAll(oldNames)
            skillForm = oldSkill
            activeMs = oldActive
            entryMs = oldEntry
            stopped = oldStopped
            failure = oldFailure
            unsavedRetries = oldRetries
        }
        listRef = null
        listTotal = null
        sweepState = null
        rankingDone = null
        boardNext = null
        boardPlayers = null
        boardNames.clear()
        skillForm = null
        activeMs = 0L
        entryMs = 0L
        stopped = false
        failure = null
        unsavedRetries = 0
    }

    /** Teaching runs the real callback chain, but keeps its cursor and captures out of run history. */
    internal fun showCalibration() {
        pause("Tạm dừng để chỉnh từng bước")
        if (busy || manualBusy || pendingSaves > 0 || afterRunChat != null || gesturesInFlight > 0 || libraryBusy) {
            status("Đợi thao tác hiện tại kết thúc rồi mở Chỉnh từng bước lại")
            return
        }
        val selected = selected() ?: return status("Chọn việc trước khi chỉnh từng bước")
        if (selected.steps.length() == 0) return
        isolateTeachingState()
        macro = selected
        index = 0
        runId = ""
        runAccountId = null
        runAccountUid = null
        listRef = null
        listTotal = null
        teaching = true
        teachingGesture = 0
        teachingWaitStarted = 0L
        teachingWaitMs = 0L
        teachingEntry = true
        val token = ++generation
        val entryToken = ++teachingEntryGeneration
        status("Đang vào sảnh; đến sảnh sẽ dừng trước thao tác tiếp theo. Bấm Dừng để hủy.")
        enterGame(true, { teaching && teachingEntry && token == generation }, calibrationOnly = true) { outcome ->
            if (!teaching || token != generation || entryToken != teachingEntryGeneration) return@enterGame
            teachingEntry = false
            captureShield.reset()
            when (outcome) {
                is GameEntry.Outcome.Ready -> {
                    setRunning(true)
                    next(token)
                }
                is GameEntry.Outcome.Failed -> endTeaching(outcome.reason)
            }
        }
        handler.postDelayed({
            if (teachingEntry && token == generation) endTeaching("Vào sảnh quá lâu. Mở game bằng tay rồi chỉnh từng bước.")
        }, GameEntry.LIMIT_MS + 5000)
    }

    private fun endTeaching(message: String) {
        if (!teaching) return
        generation++
        teachingEntryGeneration++
        calibrationSession++
        calibrationEditor?.close(notify = false)
        calibrationEditor = null
        cancelStep?.invoke()
        cancelStep = null
        setRunning(false)
        busy = false
        entering = false
        teachingEntry = false
        calibrationTesting = false
        teachingDispatch = false
        captureShield.reset()
        applyPanelVisibility()
        teaching = false
        restoreTeachingState?.invoke()
        restoreTeachingState = null
        status(message)
    }

    /** Hold the *actual* pending continuation, not a catalogue entry or a guessed next step. */
    private fun previewTeaching(
        action: CalibrationAction,
        result: (Boolean) -> Unit,
        fixtureDispatch: ((CalibrationAction, List<CalibrationPoint>, (Boolean) -> Unit) -> Unit)? = null,
        targetBounds: GameScreens.Word? = null,
        verifyFinal: ((List<CalibrationPoint>, (Boolean) -> Unit) -> Unit)? = null,
        onFailure: ((GestureFailure) -> Unit)? = null
    ) {
        if (!teaching || !running || calibrationEditor != null) return result(false)
        val token = generation
        val session = ++calibrationSession
        val profile = calibrationProfile()
        teachingWaitStarted = SystemClock.elapsedRealtime()
        val step = CalibrationStep(action.label, "Kéo điểm chạm hoặc hai đầu đường vuốt. Lưu để ưu tiên ở những lần chạy sau.", action)
        val editor = GestureCalibrationEditor(
            this, step, teachingGesture++, 0, calibrationStore.resolve(profile, action),
            navigate = {}, choose = {}, enterLobby = {}, scan = { it(null) },
            resolved = { calibrationStore.resolve(profile, it) },
            save = { base, points ->
                teaching && token == generation && profile == calibrationProfile() && calibrationStore.save(profile, base, points)
            },
            reset = { teaching && token == generation && profile == calibrationProfile() && calibrationStore.reset(profile, action.id) },
            test = { base, points, done ->
                calibrationRefusal = null
                val currentProfile = calibrationProfile()
                // Capture this attempt's window metadata even if a preceding profile/session check refuses it.
                // Do not leave a stale snapshot from a previous Run in the user-copyable report.
                calibrationSafetyReason = "not-checked"
                calibrationSafetyDiagnostic = "not-checked"
                val validPoints = CalibrationCodec.validPoints(points)
                val gestures = if (validPoints) calibrationGestures(base, points) else emptyList()
                val gameAllowed = fixtureDispatch != null || calibrationGameAllowed(gestures)
                val refusal = when {
                    !teaching -> "teaching-ended"
                    token != generation -> "generation-changed"
                    session != calibrationSession -> "session-changed"
                    profile != currentProfile -> "display-profile-changed"
                    gesturesInFlight > 0 -> "gesture-in-flight"
                    !validPoints -> "invalid-points"
                    base.id.startsWith("pro.v1.") && !ProGestureSafety.valid(base, points, targetBounds) -> "target-bounds-changed"
                    targetBounds != null &&
                        points.any {
                            it.x !in targetBounds.left..targetBounds.right || it.y !in targetBounds.top..targetBounds.bottom
                        } -> "target-bounds-changed"
                    !gameAllowed -> "window-safety-denied"
                    else -> null
                }
                calibrationAttemptDiagnostic = "result=${refusal ?: "accepted"}; expectedProfile=$profile; actualProfile=$currentProfile"
                if (refusal != null) {
                    val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
                    calibrationRefusal = CalibrationDiagnostics.refusal(
                        if (refusal == "window-safety-denied") calibrationSafetyReason else refusal,
                        "v$version; Android API ${android.os.Build.VERSION.SDK_INT}; $calibrationAttemptDiagnostic",
                        calibrationSafetyDiagnostic
                    )
                    done(false)
                } else {
                    val dispatchVerified = {
                        if (!teaching || token != generation || session != calibrationSession || profile != calibrationProfile()) {
                            done(false)
                        } else {
                            calibrationEditor?.close(notify = false)
                            calibrationEditor = null
                            teachingWaitMs += SystemClock.elapsedRealtime() - teachingWaitStarted
                            teachingWaitStarted = 0L
                            calibrationTesting = true
                            teachingDispatch = true
                            val completed: (Boolean) -> Unit = { ok ->
                                calibrationTesting = false
                                done(ok)
                                if (teaching && token == generation) result(ok)
                            }
                            if (fixtureDispatch != null) {
                                fixtureDispatch(base, points, completed)
                            } else {
                                touchGameTarget(gestures, points.size == 1, null, base.label, completed, onFailure = onFailure)
                            }
                            teachingDispatch = false
                            handler.postDelayed({
                                if (teaching &&
                                    token == generation &&
                                    session == calibrationSession &&
                                    calibrationTesting
                                ) {
                                    endTeaching("Android chưa hoàn tất thao tác; đã dừng chỉnh an toàn")
                                }
                            }, base.durationMs + base.holdMs + 5000)
                        }
                    }
                    if (verifyFinal == null) {
                        dispatchVerified()
                    } else {
                        verifyFinal(points) { verified ->
                            if (verified) {
                                dispatchVerified()
                            } else {
                                done(false)
                                if (teaching &&
                                    token == generation
                                ) {
                                    endTeaching("Đề cử đã thay đổi khi chỉnh; chưa bấm Dùng combo. Mở lại đúng danh sách rồi chỉnh tiếp.")
                                }
                            }
                        }
                    }
                }
            },
            closed = { endTeaching("Đã dừng chỉnh từng bước; các điểm đã lưu được giữ lại") },
            refusal = { calibrationRefusal },
            displayProfile = profile
        )
        calibrationEditor = editor
        editor.shield(debugCaptureHidden)
        if (!editor.show()) endTeaching("Không mở được bảng chỉnh từng bước")
        applyPanelVisibility()
    }

    /** Deterministic editor/cursor checks; no Android input is injected by this fixture. */
    internal fun beginTeachingFixture(actions: List<CalibrationAction>, onDispatch: (CalibrationAction, List<CalibrationPoint>) -> Unit) {
        beginTeachingFixture(actions) { action, points, done ->
            onDispatch(action, points)
            done(true)
        }
    }

    /** Device smoke checks install a synthetic GAME-package app and use the real safety/dispatch path. */
    internal fun beginTeachingDeviceFixture(actions: List<CalibrationAction>) {
        check(applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0)
        beginTeachingFixture(actions, null)
    }

    private fun beginTeachingFixture(
        actions: List<CalibrationAction>,
        dispatch: ((CalibrationAction, List<CalibrationPoint>, (Boolean) -> Unit) -> Unit)?
    ) {
        if (isWorking || libraryBusy) return
        isolateTeachingState()
        teaching = true
        teachingGesture = 0
        teachingWaitMs = 0L
        teachingWaitStarted = 0L
        val token = ++generation
        setRunning(true)

        fun step(at: Int) {
            if (!teaching || token != generation) return
            if (at >= actions.size) return endTeaching("Đã đi hết thao tác thử")
            previewTeaching(actions[at], { ok ->
                if (ok) handler.post { step(at + 1) } else endTeaching("Đã dừng thao tác thử")
            }, dispatch)
        }
        step(0)
    }

    private var panel: LinearLayout? = null
    private val panelTrash by lazy { PanelDragTrash(this, wm) }
    internal val panelTrashView: View? get() = panelTrash.view
    private val captureProgress by lazy {
        CaptureProgressPanel(this, { swallowed = true }, { exportCaptureHistory(it) }) {
            runId.ifBlank { manualRunId } to
                listOf(lastStatus, timingSummary()).filter { it.isNotBlank() }.joinToString("\n")
        }
    }
    internal val captureProgressView: View? get() = captureProgress.view
    internal val capturePreviewView: View? get() = captureProgress.previewView
    private var macro: Macro? = null
    private var index = 0
    private var running = false
    private var busy = false
    private var generation = 0
    private var runId = ""
    private var manualRunId = ""
    private var runAccountId: String? = null
    private var runAccountUid: String? = null
    private var manualBusy = false
    private var afterRunChat: AfterRunChat? = null
    private var stopped = false
    private var pendingSaves = 0
    private val saveWaiters = ArrayDeque<() -> Unit>()
    val isWorking: Boolean get() = gesturesInFlight > 0 ||
        teachingEntry ||
        calibrationEditor != null ||
        calibrationTesting ||
        running ||
        busy ||
        manualBusy ||
        pendingSaves > 0 ||
        afterRunChat != null

    fun prepareEdit(): Boolean {
        // Teaching owns a suspended runner, not a resumable normal collection pause.
        if (teaching) return false
        if (running) pause("Tạm dừng để quản lý dữ liệu")
        return gesturesInFlight == 0 &&
            !teachingEntry &&
            calibrationEditor == null &&
            !calibrationTesting &&
            !busy &&
            !manualBusy &&
            pendingSaves == 0 &&
            afterRunChat == null
    }

    // Collection time of the current run, pauses excluded.
    private var activeMs = 0L
    private var segmentStart = 0L

    private fun teachingWaitTotal() = teachingWaitMs +
        if (teachingWaitStarted > 0) SystemClock.elapsedRealtime() - teachingWaitStarted else 0L

    private fun elapsed() = activeMs + (if (segmentStart > 0) android.os.SystemClock.elapsedRealtime() - segmentStart else 0L)

    private fun setRunning(on: Boolean) {
        if (on ==
            running
        ) {
            return
        }
        if (on) {
            segmentStart = android.os.SystemClock.elapsedRealtime()
        } else {
            activeMs = elapsed()
            segmentStart = 0
        }
        // Counted again from the disk when the panel next asks.
        shotCount = null
        running = on
        (if (on) quietRun.start() else quietRun.stop())?.let(::note)
    }

    private val notificationGuard = NotificationGuard()
    private val quietRun by lazy { QuietRun(this) }
    private var notificationWaitNoted = false

    /** The main screen's "quiet while running" box changed: apply it to a run already going. */
    internal fun quietChanged() {
        if (running) (if (quietRun.wanted) quietRun.start() else quietRun.stop())?.let(::note)
    }

    /**
     * Waits while a fresh notification's banner may cover the game ([NotificationGuard]), then [then] true; false
     * when a banner stays up, with [failure] saying so.
     */
    private fun whenClear(then: (Boolean) -> Unit) {
        if (!notificationGuard.watching) return then(true)
        val display = wm.maximumWindowMetrics.bounds
        val banner = try {
            NotificationGuard.banner(foregroundWindows(), display.width(), display.height())
        } catch (_: Exception) {
            false
        }
        when (val decision = notificationGuard.decide(SystemClock.elapsedRealtime(), banner)) {
            NotificationGuard.Decision.Go -> then(true)
            NotificationGuard.Decision.Blocked -> {
                failure = "Thông báo hoặc cuộc gọi vẫn che game sau 30 giây; xử lý xong rồi bấm Tiếp tục"
                note(failure ?: "")
                then(false)
            }
            is NotificationGuard.Decision.Wait -> {
                if (!notificationWaitNoted) {
                    notificationWaitNoted = true
                    note("Có thông báo mới; chờ thông báo ẩn rồi mới chụp hoặc chạm")
                }
                handler.postDelayed({ whenClear(then) }, decision.ms)
            }
        }
    }

    private var failure: String? = null

    /** Hero count read from the list's "owned/total" counter; null until the first list screenshot. */
    private var listTotal: Int? = null

    private fun clock(ms: Long): String {
        val t =
            ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    private fun eventInviteProgress(): JSONObject? = try {
        if (runId.isBlank()) {
            null
        } else {
            JSONObject(File(filesDir, "captures/$runId/event-invite-progress.json").readText())
        }
    } catch (_: Exception) {
        null
    }

    /** Progress line such as "Tướng 23/129 · 25:12 · còn ~1:30:00", with collection time excluding pauses. */
    private fun progress(m: Macro): String {
        if (m.json.optString("collectionMode") == "event-invite") {
            val state = eventInviteProgress()
            val finished = state?.optInt("next", 0) ?: 0
            val total = m.json.optInt("accountCount", 0)
            return "Mã mời · $finished/$total tài khoản · ${state?.optInt("gifts",0) ?: 0} quà · " +
                "${EventInviteLedger.ticketSummary(state)} · ${clock(elapsed())}"
        }
        // Heroes by name go as the list does, one block of steps a hero.
        val all = m.json.optString("collectionMode") in LISTED
        val heroes = m.json.optInt("heroCount", 1)
        // Steps before the first hero: the opening wait, and the way into the game when the run starts there.
        val lead = if (m.json.optBoolean("openGame")) 2 else 1
        val perHero = if (all) ((m.steps.length() - lead) / heroes).coerceAtLeast(1) else m.steps.length()
        val target = if (!all) {
            1
        } else if (m.json.optString("collectionMode") == "pick") {
            heroes
        } else {
            minOf(heroes, listTotal ?: heroes)
        }
        val total = if (all) lead + target * perHero else m.steps.length()
        val done = index.coerceIn(0, total)
        if (m.json.optString("collectionMode") == "ranking") return "Thống kê tướng · ${clock(elapsed())}" + left(m)
        if (m.json.optString("collectionMode") == "board") return "Chiến khu · ${clock(elapsed())}" + left(m)
        if (m.json.optString("collectionMode") == "pro-builds") return "Đề cử Pro · ${photosTaken(m)} ảnh · ${clock(elapsed())}"
        if (m.json.optString("collectionMode") == "chess") return "Cờ Liên Quân · ${photosTaken(m)} ảnh · ${clock(elapsed())}"
        if (m.json.optString("collectionMode") == "items") return "Trang bị · ${photosTaken(m)} ảnh · ${clock(elapsed())}"
        val head = if (all) {
            "Tướng ${minOf(
                target,
                (index - lead).coerceAtLeast(0) / perHero + 1
            )}/${if (listTotal == null && heroes >= BuiltInMacros.ALL) "?" else target}"
        } else {
            "${(0 until index.coerceAtMost(m.steps.length())).sumOf { m.photos(it) }}/${m.photoTotal}${if (m.photosVary) "+" else ""} ảnh"
        }
        val t = elapsed()
        val eta = left(m).ifEmpty { if (done >= 20 && t > 60_000) " · còn ~" + clock(t * (total - done) / done) else "" }
        return "$head · ${clock(t)}$eta"
    }

    /**
     * " · còn ~…" from the times of earlier runs that went through without a pause ([RunTimes]), blended with this
     * run's own pace as it goes; empty when there is nothing to go by.
     */

    /** Where the pace of the time left was last taken: run and unit, blocks done, seconds spent then. */
    private var paceMark: Triple<String, Int, Double>? = null

    private fun left(m: Macro): String {
        val mode = m.json.optString("collectionMode")
        val opening = m.json.optBoolean("openGame")
        val entered = !opening || index > 0
        val spent = (elapsed() - (if (entered) entryMs else elapsed())) / 1000.0
        // The way into the game, while it is still to come or going on.
        val entry = if (entered) 0.0 else maxOf(0.0, (RunTimes.get(uiPrefs, RunTimes.ENTRY) ?: 60.0) - elapsed() / 1000.0)

        // The seconds spent when the count of blocks done last moved, kept per run and unit.
        fun paced(unit: String, left: Int, done: Int, kept: Double?): Double? {
            val mark = paceMark?.takeIf { it.first == "$runId/$unit" && it.second == done }
                ?: Triple("$runId/$unit", done, spent).also { paceMark = it }
            return RunTimes.countdown(left, done, mark.third, spent, kept)
        }
        val rest = when (mode) {
            "all", "pick" -> {
                val heroes = m.json.optInt("heroCount", 1)
                val lead = if (opening) 2 else 1
                val perHero = ((m.steps.length() - lead) / heroes).coerceAtLeast(1)
                val target = if (mode == "pick") heroes else minOf(heroes, listTotal ?: if (heroes >= BuiltInMacros.ALL) 130 else heroes)
                val doneHeroes = ((index - lead).coerceAtLeast(0) / perHero).coerceAtMost(target)
                paced("hero", target - doneHeroes, doneHeroes, RunTimes.get(uiPrefs, heroKey(m)))
            }
            "single" -> RunTimes.get(uiPrefs, heroKey(m))?.let { maxOf(0.0, it - elapsed() / 1000.0) }
            "board" -> {
                // Every hero, about 130.
                val heroes = 130
                val doneHeroes = boardNext?.takeIf { it.first.startsWith("$runId/") }?.second ?: 0
                paced("board", heroes - doneHeroes, doneHeroes, RunTimes.get(uiPrefs, boardKey(m)))
            }
            "ranking" -> {
                val tables = BuiltInMacros.rankCombos(m.json).size
                val doneTables = rankingDone?.takeIf { it.first.startsWith("$runId/") }?.second?.size ?: 0
                paced("table", tables - doneTables, doneTables, RunTimes.get(uiPrefs, RunTimes.TABLE))
            }
            else -> null
        } ?: return ""
        return " · còn ~" + clock(((rest + entry) * 1000).toLong())
    }

    private fun boardKey(m: Macro) = boardKey(BuiltInMacros.boardWants(m.json), BuiltInMacros.boardPlayers(m.json))

    /** Kept times of Chiến khu runs are per hero, for the same tabs and depths, with or without opening the players. */
    private fun boardKey(wanted: List<BoardScreens.Want>, players: Boolean) =
        "time:board:" + wanted.joinToString(",") { "${it.tab.slug}${it.top}" } + if (players) ":nguoi-choi" else ""

    private fun heroKey(m: Macro) = RunTimes.hero(
        m.json.optString("collectionMode") in LISTED,
        m.json.optBoolean("fast"),
        m.json.optBoolean("detailOnly"),
        m.json.optBoolean("directSkills"),
        m.json.optBoolean("skins")
    )

    private fun timingSummary(): String {
        val m = selected() ?: return ""
        val estimate = RunTimes.get(uiPrefs, RunTimes.task(m.timingHash)) ?: return "Ước lượng: cần một lượt hoàn tất trước"
        val matching = prefs.getString("hash", "") == m.hash
        if (matching && (stopped || index >= m.steps.length())) return ""
        val spent = if (matching) elapsed() / 1000.0 else 0.0
        val learned = "theo ${RunTimes.taskSamples(uiPrefs,m.timingHash).size} lượt gần đây"
        return when {
            spent <= 0 -> "Ước tính thu thập ~${clock((estimate * 1000).toLong())} · $learned"
            spent < estimate -> "Đã chạy ${clock((spent * 1000).toLong())} · còn ~${clock(((estimate - spent) * 1000).toLong())} · $learned"
            else -> "Đã chạy ${clock((spent * 1000).toLong())} · lâu hơn các lượt trước"
        }
    }

    /** Time the way into the game took in this run, from its start; part of no hero. */
    private var entryMs = 0L

    /**
     * Keeps how long a run that went from start to end without a pause took ([RunTimes]), for the estimates of
     * the next ones. [heroes] is the number of heroes collected by a list run.
     */
    private fun recordTimes(m: Macro, heroes: Int) {
        if (!prefs.getBoolean("clean", false)) return
        RunTimes.recordTask(uiPrefs, m.timingHash, elapsed() / 1000.0)
        val spent = (elapsed() - entryMs) / 1000.0
        when (m.json.optString("collectionMode")) {
            "all", "pick" -> if (heroes > 0) RunTimes.record(uiPrefs, heroKey(m), spent / heroes)
            "single" -> RunTimes.record(uiPrefs, heroKey(m), spent)
            "ranking" -> RunTimes.record(uiPrefs, RunTimes.TABLE, spent / BuiltInMacros.rankCombos(m.json).size)
            "board" -> boardNext?.takeIf { it.first.startsWith("$runId/") && it.second > 0 }?.let {
                RunTimes.record(
                    uiPrefs,
                    boardKey(m),
                    spent / it.second
                )
            }
        }
        note("Lượt chạy trọn không tạm dừng: đã lưu thời gian để ước tính lần sau")
    }

    /**
     * Android 14 briefly reports the owner of a shielded accessibility overlay as null
     * between hiding it and removing its window. Identify ONLY our actual attached
     * window IDs, measured while the View is visible and owned by this process.
     * Unknown IDs, changed bounds, focused windows and expired records stay foreign.
     */
    private val verifiedOwnOverlayIds = HashMap<Int, Pair<WindowArea, Long>>()

    private fun rememberOwnOverlay(view: View?) {
        if (view == null || !view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) return
        val node = try {
            view.createAccessibilityNodeInfo()
        } catch (_: Exception) {
            null
        }
        val id = try {
            node?.windowId ?: -1
        } finally {
            node?.recycle()
        }
        if (id < 0) return
        val position = IntArray(2)
        view.getLocationOnScreen(position)
        val area = WindowArea(position[0], position[1], position[0] + view.width, position[1] + view.height)
        verifiedOwnOverlayIds[id] = area to SystemClock.uptimeMillis()
    }

    private fun foregroundWindows(): List<ForegroundWindow> {
        rememberOwnOverlay(calibrationEditor?.view)
        rememberOwnOverlay(panel)
        val now = SystemClock.uptimeMillis()
        verifiedOwnOverlayIds.entries.removeAll { now - it.value.second > 10_000L }
        return windows.orEmpty().map { window ->
            val node = window.root
            val reported = try {
                node?.packageName?.toString()
            } finally {
                node?.recycle()
            }
            val bounds = android.graphics.Rect().also(window::getBoundsInScreen)
            val area = WindowArea(bounds.left, bounds.top, bounds.right, bounds.bottom)
            if (reported == packageName &&
                window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                !window.isFocused &&
                !window.isActive
            ) {
                verifiedOwnOverlayIds[window.id] = area to now
            }
            val ownId = verifiedOwnOverlayIds[window.id]
            val isOwnRootlessOverlay = reported == null &&
                window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                !window.isFocused &&
                !window.isActive &&
                ownId != null &&
                ownId.first == area &&
                now - ownId.second in 0L..10_000L
            ForegroundWindow(
                if (isOwnRootlessOverlay) packageName else reported,
                window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION,
                window.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
                window.isFocused,
                window.isActive,
                area
            )
        }
    }

    /** The focused underlying window, not a layer-high floating game or our own active overlay. */
    internal fun foreground(): String? = try {
        val reported = foregroundWindows()
        if (reported.isEmpty()) {
            rootInActiveWindow?.packageName?.toString()
        } else {
            WindowForegroundSafety.packageInFront(
                reported,
                packageName
            )
        }
    } catch (_: Exception) {
        null
    }

    /** Calibration uses full-display coordinates, so fail closed for unknown or multi-window targets. */
    private fun calibrationGameAllowed(gestures: List<GestureDescription>): Boolean = try {
        val metrics = gameWindowMetrics()
        val b = metrics.bounds
        val i = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val usable = WindowArea(b.left + i.left, b.top + i.top, b.right - i.right, b.bottom - i.bottom)
        val reported = foregroundWindows()
        val strokes = gestures.flatMap { gesture ->
            (0 until gesture.strokeCount).map { stroke ->
                val area = android.graphics.RectF()
                gesture.getStroke(stroke).path.computeBounds(area, true)
                StrokeArea(area.left.toDouble(), area.top.toDouble(), area.right.toDouble(), area.bottom.toDouble())
            }
        }
        val check = WindowForegroundSafety.inspectGameWindow(
            reported,
            packageName,
            game,
            usable,
            WindowArea(b.left, b.top, b.right, b.bottom),
            strokes
        )
        val reason = check.reason
        calibrationSafetyReason = reason
        val maximum = runCatching { wm.maximumWindowMetrics.bounds.toString() }.getOrDefault("unavailable")
        calibrationSafetyDiagnostic = "reason=$reason; display=$b; maximumDisplay=$maximum; " +
            "insets=(${i.left},${i.top},${i.right},${i.bottom}); usable=$usable; strokeCount=${strokes.size}; " +
            "strokes=${strokes.take(8)}; " +
            CalibrationDiagnostics.windows(reported, packageName, game)
        check.target != null
    } catch (error: Exception) {
        calibrationSafetyReason = "window-query-exception=${error.javaClass.simpleName}"
        calibrationSafetyDiagnostic = calibrationSafetyReason
        false
    }

    private fun appName(p: String) = when (p) {
        packageName -> "AOV Collector"
        else -> GameVariant.values().firstOrNull { it.packageName == p }?.appName ?: p
    }

    private fun gameName() = if (variant == GameVariant.OFFICIAL) "Liên Quân" else variant.appName

    /** Appends to the run's events.txt, so pauses and failures can be explained after the run. */
    private fun note(text: String) {
        if (teaching || runId.isEmpty()) return
        try {
            File(filesDir, "captures/$runId").apply { mkdirs() }.resolve("events.txt").appendText(
                SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date()) + " · bước ${index + 1} · $text\n"
            )
        } catch (_: Exception) {}
    }

    private val prefs by lazy { getSharedPreferences("collector", MODE_PRIVATE) }
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }

    override fun onServiceConnected() {
        current = this
        // Killed during a run: its Do Not Disturb must not outlive it.
        quietRun.stop()
        if (!screenOffWatched) {
            try {
                val filter = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(screenOff, filter)
                }
                screenOffWatched = true
            } catch (e: Exception) {
                CrashLog.record(this, "Không theo dõi được lúc tắt màn hình", e)
            }
        }
        updateGestureDebug()
        CrashLog.install(this)
        upgradeBuiltIn()
        try {
            val m = readMacro()
            macro = m
            if (prefs.getString("hash", "") ==
                m.hash
            ) {
                index = prefs.getInt("step", 0)
                runId = prefs.getString("run", "") ?: ""
                stopped = prefs.getBoolean("stopped", false)
                activeMs =
                    prefs.getLong("activeMs", 0L)
                entryMs = prefs.getLong("entryMs", 0L)
            }
            if (m.json.optString("collectionMode").isBlank()) MacroStore.archive(this, m.raw)
        } catch (
            _: Exception
        ) {}
        // A run that was still marked running means the previous process died mid-step.
        if (prefs.getBoolean("running", false)) {
            CrashLog.record(this, "Dịch vụ bị dừng đột ngột khi đang chạy bước ${index + 1} (lượt $runId)", null)
            note("Dịch vụ bị dừng đột ngột (máy tắt app hoặc app lỗi)")
            prefs.edit().putBoolean("clean", false).commit()
            prefs.edit().putBoolean("running", false).commit()
            save()
            lastStatus =
                "Lượt trước bị gián đoạn ở bước ${index + 1}. Mở đúng màn hình rồi bấm Tiếp tục."
        }
        GamePhotoSync.request(this)
        io.execute {
            try {
                CaptureHistory.recover(this)
            } catch (
                e: Exception
            ) {
                CrashLog.record(this, "Chưa khôi phục được nhật ký ảnh", e)
            }
        }
        AfterRun.recover(this)
        if (uiPrefs.getBoolean("panel", false)) handler.post { if (current === this && panel == null) showPanel() }
    }

    fun cancelAfterRunChat(run: String) {
        if (afterRunChat?.run == run) afterRunChat?.cancel()
    }

    fun startAfterRunChat(run: String) {
        if (isWorking) return
        hidePanel()
        val runner = AfterRunChat(this, run) {
            afterRunChat = null
            lastStatus = AfterRun.state(this, run)?.optString("message").orEmpty()
            refreshPanel()
            AfterRun.resume(this)
        }
        afterRunChat = runner
        runner.start()
    }

    /**
     * The power button pressed during a run: paused at once, before a tap lands on the lock screen or a look fails part
     * way through a hero. Tiếp tục then goes on from the run's saved place ([unfinished]).
     */
    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && running) {
                pause("Màn hình đã tắt nên tạm dừng. Mở lại game ở chỗ đó rồi bấm Tiếp tục để chạy tiếp")
            }
        }
    }
    private var screenOffWatched = false

    private val awayCheck = Runnable {
        val p = foreground()
        if (running &&
            !entering &&
            p != null &&
            p != game &&
            (teaching || p != packageName)
        ) {
            pause("Đã rời game (đang mở ${appName(p)}) — tạm dừng")
        }
    }

    /** While the run opens the game itself ([GameEntry]), another app in front is expected. */
    private var entering = false

    /** Steps that start outside the game or on its web pages, where another app in front is expected. */
    private fun entryStep(m: Macro, i: Int) =
        i < m.steps.length() && m.steps.getJSONObject(i).optString("type") in setOf("enter", "ranking", "board", "chess")

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val posted = event.parcelableData as? android.app.Notification
            // A toast has no Notification; ongoing ones (music, downloads, our own progress) do not pop up.
            if (posted != null &&
                event.packageName?.toString() != packageName &&
                posted.flags and android.app.Notification.FLAG_ONGOING_EVENT == 0 &&
                (!quietRun.active || posted.category == android.app.Notification.CATEGORY_CALL)
            ) {
                notificationGuard.posted(SystemClock.elapsedRealtime())
                notificationWaitNoted = false
            }
        }
        if (event?.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED &&
            event.packageName?.toString() == AfterRunProtocol.DRIVE
        ) {
            val notification = event.parcelableData as? android.app.Notification
            if (notification == null || notification.flags and android.app.Notification.FLAG_ONGOING_EVENT == 0) {
                AfterRun.driveNotification(
                    this,
                    AfterRunProtocol.DRIVE,
                    event.text.joinToString("\n") + "\n" + AfterRun.notificationText(notification),
                    notification?.`when` ?: 0L
                )
            }
        }
        if (running && event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val p = event.packageName?.toString()
            // Notifications, keyboards and game boosters report window changes too; only pause if another app stays in front.
            if (p != null && p != game && (teaching || p != packageName)) {
                if (teaching && !teachingEntry) {
                    val front = foreground()
                    if (front != null && front != game) {
                        endTeaching("Đã rời game; thao tác đang chỉnh đã hủy. Mở lại Chỉnh từng bước khi trở về game.")
                        return
                    }
                }
                handler.removeCallbacks(awayCheck)
                handler.postDelayed(awayCheck, 1500)
            }
        }
    }

    override fun onInterrupt() {
        pause("Dịch vụ bị ngắt")
    }

    override fun onDestroy() {
        if (teaching) endTeaching("Đã đóng chế độ chỉnh")
        teachingEntry = false
        teachingEntryGeneration++
        calibrationEditor?.close()
        clearGestureDebug()
        gestureDebug = null
        afterRunChat?.cancel()
        afterRunChat = null
        if (running) {
            setRunning(false)
            save()
        }
        quietRun.stop()
        if (screenOffWatched) {
            screenOffWatched = false
            try {
                unregisterReceiver(screenOff)
            } catch (_: Exception) {}
        }
        generation++
        captureShield.reset()
        handler.removeCallbacksAndMessages(null)
        hidePanel()
        captureProgress.destroy()
        current =
            null
        io.shutdown()
        super.onDestroy()
    }

    private var compact = false
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelUi: FloatingPanel? = null
    private var bubble: RingBubble? = null
    private var lastStatus = "Sẵn sàng"
    private var activeDialog: AlertDialog? = null
    private var sideSheet: SideSheet? = null

    /** The last photo of the run, for the panel while it goes: what it shows and a small copy of it. */
    private class Shot(val run: String, val title: String, val step: String, val thumb: Bitmap?, val hero: Int? = null)

    private var lastShot: Shot? = null

    /** Photos of a run so far, by run: counted on disk once, then one more for each photo saved. */
    private var shotCount: Pair<String, Int>? = null
    private val uiPrefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }

    /** The Liên Quân build runs drive, chosen between runs ([FloatingQuickSettings.entryEditable]), so a run keeps its own. */
    private val variant: GameVariant get() = GameVariant.chosen(uiPrefs)
    private val game: String get() = variant.packageName

    private fun dp(n: Int) = Ui.dp(this, n)

    private var selectionCache: Macro? = null
    private var selectionStamp = 0L

    private fun selected(): Macro? = try {
        val file = MacroStore.current(this)
        val stamp = file.lastModified() + file.length()
        if (selectionCache == null || selectionStamp != stamp) {
            selectionCache = readMacro()
            selectionStamp = stamp
        }
        selectionCache
    } catch (e: Exception) {
        null
    }

    fun showPanel() {
        compact = false
        rebuildPanel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (teaching && !teachingEntry) endTeaching("Màn hình đã thay đổi; mở lại Chỉnh từng bước để dùng đúng cấu hình màn hình")
        calibrationEditor?.close()
        clearGestureDebug()
        if (panel != null) rebuildPanel()
        captureProgress.rotate()
    }

    private var shielded = false
    private val captureShield = CaptureOverlayShield { shield(it) }
    private var swallowed = false

    /** Taps that hit the hidden panel and were resent; read by the UI smoke check. */
    internal var swallowedTaps = 0
    private var unsavedRetries = 0
    internal val panelView: View? get() = panel

    /** While the macro touches the game, the panel is hidden and untouchable; an invisible view still gets touches until the window update lands. */
    private fun shield(on: Boolean) {
        if (on == shielded) return
        shielded = on
        applyPanelVisibility()
    }

    /** While editing, only the compact teaching controls are visible, never two competing panels. */
    private fun applyPanelVisibility() {
        val hidden = shielded || calibrationEditor != null
        if (hidden) panelTrash.hide()
        captureProgress.shield(hidden)
        sideSheet?.shield(hidden)
        val params = panelParams
        if (params !=
            null
        ) {
            params.flags =
                if (hidden) {
                    params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    params.flags and
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
        }
        val view = panel ?: return
        view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        if (params != null &&
            view.isAttachedToWindow
        ) {
            try {
                wm.updateViewLayout(view, params)
            } catch (e: Exception) {
                CrashLog.record(this, "Không cập nhật được bảng nổi", e)
            }
        }
    }

    private fun detach(view: View) {
        try {
            wm.removeView(view)
        } catch (e: Exception) {
            CrashLog.record(this, "Không gỡ được bảng nổi", e)
        }
    }

    private fun rebuildPanel() {
        panelTrash.hide()
        // Discard obsolete icon-only preference from previous versions.
        if (uiPrefs.contains("panelShowLabels")) uiPrefs.edit().remove("panelShowLabels").apply()
        panel?.let { detach(it) }
        panel = null
        panelUi = null
        bubble = null
        // The folded button has no box beside it.
        if (compact) sideSheet?.close()
        val layout = object : LinearLayout(this) {
            // A tap that still reaches the hidden panel must not press its buttons; the macro retries it.
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (!shielded && calibrationEditor == null) return super.dispatchTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_DOWN) swallowed = true
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            if (compact) {
                val padding = dp(PanelOverlayGeometry.COMPACT_PADDING_DP)
                setPadding(padding, padding, padding, padding)
            }
            background = Ui.shape(
                Color.rgb(15, 16, 19),
                dp(if (compact) PanelOverlayGeometry.COMPACT_SIZE_DP / 2 else 16),
                Color.argb(26, 255, 255, 255)
            )
        }
        val params = panelParams ?: WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            format = android.graphics.PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(60)
        }
        // The panel leaves Android Home/Recents, the keyboard and outside touches to the game and the box beside it.
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        )
        val availableWidth = maxOf(1, bounds.width() - insets.left - insets.right)
        val availableHeight = maxOf(1, bounds.height() - insets.top - insets.bottom)
        val compactSize = PanelOverlayGeometry.compactSize(
            dp(PanelOverlayGeometry.HANDLE_SIZE_DP),
            dp(PanelOverlayGeometry.COMPACT_PADDING_DP)
        )
        params.width = minOf(if (compact) compactSize else dp(PanelOverlayGeometry.PANEL_WIDTH_DP), availableWidth)
        params.height = WindowManager.LayoutParams.WRAP_CONTENT
        params.x = params.x.coerceIn(0, maxOf(0, availableWidth - params.width))
        params.y =
            params.y.coerceIn(0, maxOf(0, bounds.height() - dp(if (compact) 60 else 260)))
        panelParams = params

        fun drag(v: View, onTap: (() -> Unit)? = null) {
            // Accessibility clicks take the same path as a non-drag touch.
            if (onTap != null) v.setOnClickListener { onTap() }
            var x = 0f
            var y = 0f
            var sx = 0
            var sy = 0
            var moved = false
            val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
            v.setOnTouchListener { _, e ->
                if (panel !== layout || !layout.isAttachedToWindow || shielded || calibrationEditor != null) {
                    panelTrash.hide()
                    return@setOnTouchListener true
                }
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        x = e.rawX
                        y = e.rawY
                        sx = params.x
                        sy = params.y
                        moved = false
                        panelTrash.hide()
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!moved && kotlin.math.hypot(e.rawX - x, e.rawY - y) > touchSlop) {
                            moved = true
                            panelTrash.show()
                        }
                        if (!moved) return@setOnTouchListener true
                        panelTrash.move(e.rawX, e.rawY)
                        params.x = (sx + (e.rawX - x).toInt()).coerceIn(0, maxOf(0, availableWidth - params.width))
                        params.y = (sy + (e.rawY - y).toInt()).coerceIn(0, maxOf(0, availableHeight - layout.height))
                        if (layout.isAttachedToWindow) wm.updateViewLayout(layout, params)
                        // The box keeps beside the panel, on whichever side has room.
                        sideSheet?.place()
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val close = moved && panelTrash.contains(e.rawX, e.rawY)
                        panelTrash.hide()
                        if (close && panel === layout && layout.isAttachedToWindow) {
                            pause("Đã tạm dừng")
                            hidePanel()
                        } else if (!moved) {
                            v.performClick()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        panelTrash.hide()
                        true
                    }
                    else -> false
                }
            }
        }

        if (compact) {
            val ring = RingBubble(this)
            bubble = ring
            layout.addView(ring, LinearLayout.LayoutParams(-1, dp(PanelOverlayGeometry.HANDLE_SIZE_DP)))
            drag(ring) {
                compact = false
                rebuildPanel()
            }
        } else {
            val ui = FloatingPanel.create(
                this,
                object : FloatingPanel.Actions {
                    private fun live(action: () -> Unit) {
                        if (panel === layout && layout.isAttachedToWindow) action()
                    }

                    override fun choose() = live { showTaskPicker() }

                    override fun photos() = live {
                        sideSheet?.close()
                        captureProgress.toggle()
                    }

                    override fun settings() = live { toggleSettings() }

                    override fun collapse() = live {
                        compact = true
                        rebuildPanel()
                    }

                    override fun primary() = live { primaryAction() }

                    override fun stop() = live { this@CollectorService.stop() }

                    override fun capture() = live { manualCapture() }

                    override fun viewPhotos() = live {
                        sideSheet?.close()
                        if (captureProgress.view == null) captureProgress.toggle()
                    }
                }
            )
            panelUi = ui
            layout.addView(ui.view)
            drag(ui.grip)
        }
        if (shielded || calibrationEditor != null) layout.visibility = View.INVISIBLE
        // A box under or over the panel (phone held upright) follows the panel's height as its lines come and go.
        layout.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) sideSheet?.place() }
        try {
            wm.addView(layout, params)
        } catch (e: Exception) {
            CrashLog.record(this, "Không mở được bảng nổi", e)
            return
        }
        panel = layout
        applyPanelVisibility()
        uiPrefs.edit().putBoolean("panel", true).apply()
        layout.post {
            if (panel === layout &&
                layout.isAttachedToWindow
            ) {
                val maxY = maxOf(0, availableHeight - layout.height)
                if (params.y >
                    maxY
                ) {
                    params.y = maxY
                    wm.updateViewLayout(layout, params)
                }
            }
        }
        refreshPanel()
        sideSheet?.place()
    }

    /** The panel's main button: Chạy, Tạm dừng, Tiếp tục, or a new run once one ended. */
    private fun primaryAction() {
        when {
            teaching -> status("Đang chỉnh từng bước: bấm Chạy bước / Tiếp hoặc Dừng")
            running -> pause("Đã tạm dừng")
            busy || manualBusy -> status("Đang hoàn tất thao tác hiện tại…")
            ended() -> stoppedEarly()?.let(::askReopen) ?: run {
                reset()
                status("Lượt mới sẵn sàng")
            }
            else -> {
                sideSheet?.close()
                start()
            }
        }
    }

    private fun ended(): Boolean {
        val m = selected() ?: return false
        return prefs.getString("hash", "") == m.hash && (prefs.getBoolean("stopped", false) || prefs.getInt("step", 0) >= m.steps.length())
    }

    /**
     * A run of [m] begun and not ended, cut part way (Tạm dừng, the screen turned off, the phone restarted): Chạy goes
     * on with it where it was. Also at its first step, which is all of a Đề cử Pro, Cờ, Chiến khu or Thống kê run: the
     * readers keep their own place inside it.
     */
    private fun unfinished(m: Macro?): Boolean = m != null &&
        prefs.getString("hash", "") == m.hash &&
        !prefs.getString("run", "").isNullOrEmpty() &&
        !prefs.getBoolean("stopped", false) &&
        prefs.getInt("step", 0) < m.steps.length()

    private var panelTicking = false
    private val panelTick = Runnable {
        panelTicking = false
        if (running) refreshPanel()
    }

    private fun refreshPanel() {
        val ui = panelUi
        val ring = bubble
        if (ui == null && ring == null) return
        val s = panelState(selected())
        ui?.bind(s)
        refreshSettings()
        // The clock and the time left move every second while a run goes and the panel is open.
        if (running && ui != null && !panelTicking) {
            panelTicking = true
            handler.postDelayed(panelTick, 1000L - elapsed() % 1000L)
        }
        if (ring != null) {
            val going = s.phase == PanelState.Phase.RUNNING || s.phase == PanelState.Phase.BUSY
            ring.progress = if (going) s.percent ?: -1 else null
            ring.text = if (going && s.percent != null) "${s.percent}%" else "AOV"
            ring.stateDescription = if (running) "Đang chạy" else "Bảng thu gọn"
        }
    }

    /** What the panel shows now: the run's phase and its few facts ([PanelState]). */
    private fun panelState(m: Macro?): PanelState {
        val canChoose = !isWorking && !libraryBusy
        if (m == null) return PanelState(PanelState.Phase.READY, canChoose = canChoose)
        val mode = if (m.json.optBoolean("skins")) "skins" else m.json.optString("collectionMode")
        val matching = prefs.getString("hash", "") == m.hash
        val step = if (matching) prefs.getInt("step", 0) else 0
        val complete = matching && step >= m.steps.length()
        val phase = when {
            running -> PanelState.Phase.RUNNING
            busy || manualBusy || teaching || teachingEntry -> PanelState.Phase.BUSY
            ended() -> if (complete) PanelState.Phase.DONE else PanelState.Phase.STOPPED
            step > 0 || unfinished(m) -> PanelState.Phase.PAUSED
            else -> PanelState.Phase.READY
        }
        val base = PanelState(
            phase,
            mode,
            MacroStore.title(m),
            MacroStore.brief(m),
            canStart = !teaching && (running || (!busy && !manualBusy)),
            canStop = canStop(),
            canChoose = canChoose
        )
        if (phase == PanelState.Phase.READY) {
            // Earlier runs of the same task that went through, else what the form worked out when it was chosen.
            val kept = RunTimes.get(uiPrefs, RunTimes.task(m.timingHash))
            val guessed = uiPrefs.getString(FORM_ESTIMATE, null)
                ?.takeIf { it.substringBefore(':') == m.timingHash }
                ?.substringAfter(':')?.toDoubleOrNull()
            return base.copy(estimate = (kept ?: guessed)?.let { "Khoảng " + Format.duration(it.toLong()) })
        }
        val at = if (macro?.hash == m.hash && runId.isNotEmpty()) index else step
        val (count, percent) = runCount(m, at, phase)
        val shot = lastShot?.takeIf { it.run == runId && runId.isNotEmpty() }
        // On to the next hero before its first photo: its number, not the name and photo of the hero before.
        val hero = heroNumber(m, at, phase == PanelState.Phase.RUNNING || phase == PanelState.Phase.BUSY)
        val fresh = shot?.takeUnless { hero != null && it.hero != null && it.hero != hero }
        return base.copy(
            now = fresh?.title?.ifEmpty { null } ?: hero?.takeIf { shot != null }?.let { "Tướng $it" },
            step = fresh?.step?.ifEmpty { null },
            thumb = fresh?.thumb,
            reason = lastStatus.takeIf { phase == PanelState.Phase.PAUSED },
            count = count,
            percent = percent,
            elapsed = if (runId.isNotEmpty() || matching) clock(elapsed()) else null,
            left = if (phase == PanelState.Phase.RUNNING) left(m).removePrefix(" · còn ~").ifEmpty { null } else null,
            photos = photoCount(m)
        )
    }

    /** How far a run is, in its own unit ("23 / 129 tướng"), and the share done; null where the end is not known. */

    /**
     * The hero a run down the hero list is on, from 1, at the step [at]. Running, [at] is the step going now; paused,
     * it is the step to go next, so the hero is the one of the last step done: the same hero before and after Tạm dừng.
     * Null for other tasks.
     */
    private fun heroNumber(m: Macro, at: Int, going: Boolean): Int? {
        val mode = m.json.optString("collectionMode")
        if (mode != "all" && mode != "pick") return null
        val heroes = m.json.optInt("heroCount", 1)
        val lead = if (m.json.optBoolean("openGame")) 2 else 1
        val perHero = ((m.steps.length() - lead) / heroes).coerceAtLeast(1)
        val last = if (going) at else (at - 1).coerceAtLeast(lead)
        return (last - lead).coerceAtLeast(0) / perHero + 1
    }

    private fun runCount(m: Macro, at: Int, phase: PanelState.Phase): Pair<String?, Int?> {
        val mode = m.json.optString("collectionMode")
        val ended = phase == PanelState.Phase.DONE || phase == PanelState.Phase.STOPPED
        return when (mode) {
            "all", "pick" -> {
                if (ended) {
                    // Each hero taken has a folder of its own.
                    val heroes = File(filesDir, "captures/$runId").listFiles()?.count { it.isDirectory } ?: 0
                    return "$heroes tướng" to null
                }
                val heroes = m.json.optInt("heroCount", 1)
                val lead = if (m.json.optBoolean("openGame")) 2 else 1
                val perHero = ((m.steps.length() - lead) / heroes).coerceAtLeast(1)
                val known = mode == "pick" || listTotal != null || heroes < BuiltInMacros.ALL
                val target = if (mode == "pick") heroes else minOf(heroes, listTotal ?: heroes)
                val done = ((at - lead).coerceAtLeast(0) / perHero).coerceAtMost(target)
                val going = phase == PanelState.Phase.RUNNING || phase == PanelState.Phase.BUSY
                val current = minOf(target, heroNumber(m, at, going) ?: 1)
                if (known) "$current / $target tướng" to done * 100 / maxOf(1, target) else "Tướng $current" to null
            }
            "single" -> null to at * 100 / maxOf(1, m.steps.length())
            "event-invite" -> {
                val total = m.json.optInt("accountCount", 1).coerceAtLeast(1)
                val next = eventInviteProgress()?.optInt("next", 0) ?: 0
                "$next / $total tài khoản" to next * 100 / total
            }
            "ranking" -> {
                val tables = BuiltInMacros.rankCombos(m.json).size
                val done = rankingDone?.takeIf { it.first.startsWith("$runId/") }?.second?.size ?: if (ended) tables else 0
                "$done / $tables bảng" to done * 100 / maxOf(1, tables)
            }
            "board" -> {
                val done = boardNext?.takeIf { it.first.startsWith("$runId/") }?.second ?: 0
                (if (done > 0) "$done tướng" else null) to null
            }
            else -> null to null
        }
    }

    /** Photos of the run, counted on disk once and then one more for each photo saved. */
    private fun photoCount(m: Macro): Int? {
        if (runId.isEmpty()) return null
        val cached = shotCount?.takeIf { it.first == runId }
        if (cached != null) return cached.second
        val n = photosTaken(m)
        shotCount = runId to n
        return n
    }

    /** The settings in the box beside the panel; the gear closes them again. */
    private fun toggleSettings() {
        val box = sheet
        if (box.isOpen && box.depth == 1 && box.page?.title == FloatingQuickSettings.TITLE) {
            box.close()
            return
        }
        captureProgress.close()
        box.open(settingsPage())
    }

    /** Whether the settings shown in the box could change the way into the game; null when they are not shown. */
    private var settingsEditable: Boolean? = null

    private fun settingsEditableNow() = FloatingQuickSettings.entryEditable(isWorking, canStop(), teaching, libraryBusy)

    /** The settings in the box made again when a run began or ended under them, so what is locked shows as locked. */
    private fun refreshSettings() {
        val box = sideSheet ?: return
        if (!box.isOpen || box.page?.title != FloatingQuickSettings.TITLE) {
            settingsEditable = null
            return
        }
        if (settingsEditable != settingsEditableNow()) box.replace(settingsPage())
    }

    private fun settingsPage(): SideSheet.Page {
        fun editable() = settingsEditableNow()
        settingsEditable = editable()
        return FloatingQuickSettings.page(
            this,
            FloatingQuickSettings.Values(
                variant,
                uiPrefs.getBoolean("smartGameEntry", true),
                uiPrefs.getBoolean("traceEntry", true),
                uiPrefs.getBoolean(GestureDebugOverlay.PREFERENCE, false),
                Accounts.list(this).size,
                editable()
            ),
            object : FloatingQuickSettings.Actions {
                override fun variant(chosen: GameVariant): Boolean {
                    if (!editable()) {
                        status("Dừng hoặc hoàn tất lượt trước khi đổi bản game")
                        return false
                    }
                    uiPrefs.edit().putString(GameVariant.PREFERENCE, chosen.name).apply()
                    status("Bản game: ${chosen.label}")
                    return true
                }

                override fun smartLobby(on: Boolean): Boolean {
                    if (!editable()) {
                        status("Dừng hoặc hoàn tất lượt trước khi đổi cách vào game")
                        return false
                    }
                    uiPrefs.edit().putBoolean("smartGameEntry", on).apply()
                    return true
                }

                override fun traceEntry(on: Boolean) {
                    // One switch for every task's photos of the way into the game.
                    uiPrefs.edit().putBoolean("traceEntry", on).putBoolean("chessTraceEntry", on).apply()
                }

                override fun gestureDebug(on: Boolean) {
                    uiPrefs.edit().putBoolean(GestureDebugOverlay.PREFERENCE, on).apply()
                    updateGestureDebug()
                }

                override fun accounts() {
                    if (!editable()) {
                        status("Dừng hoặc hoàn tất lượt trước khi quản lý tài khoản")
                        return
                    }
                    sideSheet?.close()
                    manageAccounts()
                }

                override fun calibrate() {
                    sideSheet?.close()
                    showCalibration()
                }

                override fun openApp() {
                    if (isWorking) pause("Đã tạm dừng")
                    hidePanel()
                    startActivity(
                        Intent(this@CollectorService, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                }

                override fun closePanel() {
                    if (isWorking) pause("Đã tạm dừng")
                    hidePanel()
                }
            }
        )
    }

    /** This service in the look chosen in "Giao diện", for the views and dialogs it shows over the game. */
    private fun themed(): android.content.Context {
        Ui.use(this)
        return ContextThemeWrapper(this, Ui.windowTheme(this))
    }

    private fun display(dialog: AlertDialog) {
        activeDialog?.dismiss()
        activeDialog = dialog
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setOnDismissListener {
            activeDialog = null
            refreshPanel()
        }
        dialog.show()
    }

    private fun manageAccounts() {
        hidePanel()
        startActivity(
            Intent(this, MainActivity::class.java).putExtra(Accounts.OPEN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
    }

    /**
     * The account for a new run, in the box beside the panel: the one the game is on now (no UID check, no logout),
     * or a saved one (its UID is checked; a wrong one is logged out). The last choice comes first.
     */
    private fun chooseRunAccount() = Ui.overGame {
        val all = if (variant.savedAccounts) Accounts.list(this) else emptyList()
        val ids = listOf(Accounts.CURRENT) + all.map { it.id }
        val captions = listOf("Đang vào game · không kiểm tra") + all.map { it.caption }
        val last = uiPrefs.getString(LAST_RUN_ACCOUNT, null)
        val first = ids.indexOf(last).takeIf { it >= 0 } ?: (ids.indexOf(Accounts.selectedId(this)).takeIf { it >= 0 } ?: 0)
        val body = Ui.stack(this)
        val group = RadioGroup(this)
        captions.forEachIndexed { i, caption ->
            group.addView(
                RadioButton(this).apply {
                    id = View.generateViewId()
                    text = caption
                    textSize = 14f
                    setTextColor(Ui.ink)
                    buttonTintList = android.content.res.ColorStateList.valueOf(Ui.ink)
                    minHeight = dp(48)
                    isChecked = i == first
                }
            )
        }
        body.addView(group)
        Accounts.problem(this)?.let { body.addView(Ui.text(this, it, 12f, Ui.muted)) }
        body.addView(Ui.divider(this).apply { (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(8), 0, dp(4)) })
        body.addView(
            Ui.navRow(this, "Quản lý tài khoản", if (all.isEmpty()) null else all.size.toString(), R.drawable.ic_panel_account) {
                sideSheet?.close()
                manageAccounts()
            }
        )

        fun run() {
            val i = (0 until group.childCount).indexOfFirst { (group.getChildAt(it) as RadioButton).isChecked }.coerceAtLeast(0)
            val id = ids[i]
            if (id != Accounts.CURRENT && Accounts.load(this, id) == null) {
                status("Tài khoản này cần nhập lại thông tin: Quản lý tài khoản → Sửa")
                return
            }
            uiPrefs.edit().putString(LAST_RUN_ACCOUNT, id).apply()
            sideSheet?.close()
            handler.post { startWithAccount(id) }
        }
        captureProgress.close()
        sheet.open(SideSheet.Page(RUN_ACCOUNT_TITLE, body, "Chạy", onPrimary = { run() }))
    }

    /** The box beside the panel; made on first use, hidden like the panel while the macro touches the game. */
    private val sheet: SideSheet
        get() = sideSheet ?: SideSheet(
            this,
            {
                val shown = panel
                panelParams?.takeIf { shown != null && !compact }?.let {
                    // Before its first layout the panel's height is not known: about the height of a ready panel.
                    val h = shown?.height?.takeIf { it > 0 } ?: dp(260)
                    android.graphics.Rect(it.x, it.y, it.x + it.width, it.y + h)
                }
            },
            {
                val shown = panel?.takeIf { it.isAttachedToWindow && !compact }
                val p = panelParams
                if (shown == null || p == null) {
                    null
                } else {
                    IntArray(2).also { shown.getLocationOnScreen(it) }[1] - p.y
                }
            },
            { swallowed = true }
        ) { refreshPanel() }.also {
            sideSheet = it
            it.shield(shielded || calibrationEditor != null)
        }

    /** The foot line of a form: what the run will take; [problem] in the danger colour. */
    private fun footLine() = Ui.text(this, "", 12f, Ui.muted).apply {
        maxLines = 2
        setPadding(0, 0, 0, 0)
        setLineSpacing(dp(1).toFloat(), 1f)
    }

    private fun foot(line: TextView, text: String, problem: Boolean = false) {
        line.text = text
        line.setTextColor(if (problem) Ui.danger else Ui.muted)
    }

    /** "~1 giờ 5 phút · 2,1 GB", with a word when the phone has not the room. */
    private fun cost(seconds: Double, bytes: Long): Pair<String, Boolean> {
        val short = bytes > filesDir.usableSpace - 30L * 1024 * 1024
        return "~${Format.duration(seconds.toLong())} · ${Format.size(bytes)}" + (if (short) " · thiếu chỗ" else "") to short
    }

    /** A row of choices that wraps ([FlowRow]) under a small heading. */
    private fun choices(body: LinearLayout, heading: String?): FlowRow {
        if (heading != null) body.addView(Ui.section(this, heading))
        val row = FlowRow(this)
        body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        return row
    }

    private fun toggleRow(body: LinearLayout, label: String, on: Boolean, change: (Boolean) -> Unit) =
        Ui.toggle(this, label, on, change).also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }

    /** Takes the task made by a form: a new run of it is ready, the box closes. [seconds] is the form's estimate. */
    private fun choose(raw: String, seconds: Double?): Boolean {
        if (!selectMacro(raw)) return false
        if (seconds != null) uiPrefs.edit().putString(FORM_ESTIMATE, Macro(raw).timingHash + ":" + seconds).apply()
        sideSheet?.close()
        return true
    }

    /**
     * "Chọn việc" in the box beside the panel: each task opens its form there, ‹ comes back here. No search: the list
     * is short. The gear and this list share the box; choosing again closes it.
     */
    fun showTaskPicker() {
        if (libraryBusy) {
            status("Đang lưu dữ liệu; vui lòng chờ")
            return
        }
        if (isWorking) {
            status("Tạm dừng trước khi đổi việc")
            return
        }
        if (panel == null || compact) showPanel()
        val box = sheet
        if (box.isOpen && box.depth == 1 && box.page?.title == PICKER_TITLE) {
            box.close()
            return
        }
        captureProgress.close()
        box.open(pickerPage())
    }

    private fun pickerPage(): SideSheet.Page = Ui.overGame {
        val saved = MacroStore.saved(this).mapNotNull {
            try {
                Macro(it.readText())
            } catch (_: Exception) {
                null
            }
        }
        val current = selected()?.let { if (it.json.optBoolean("skins")) "skins" else it.json.optString("collectionMode") }
        val body = Ui.stack(this)
        TaskIcons.builtInModes.forEachIndexed { i, mode ->
            val on = mode == current || (mode == "all" && current in setOf("single", "pick"))
            body.addView(
                Ui.navRow(this, TASK_NAMES[i], if (on) "●" else null, TaskIcons.drawable(mode)) {
                    handler.post {
                        when (mode) {
                            "all" -> sheet.push(heroPage())
                            "skins" -> sheet.push(heroPage(skins = true))
                            "ranking" -> sheet.push(rankingPage())
                            "board" -> sheet.push(boardPage())
                            "chess" -> sheet.push(chessPage())
                            "pro-builds" -> sheet.push(proPage())
                            "items" -> sheet.push(itemsPage())
                            "event-invite" -> sheet.push(
                                EventInviteDialog(this@CollectorService, sheet) { raw ->
                                    choose(raw, null)
                                }.page()
                            )
                        }
                    }
                }
            )
        }
        if (saved.isNotEmpty()) body.addView(Ui.section(this, "Đã nhập"))
        saved.forEach { m ->
            body.addView(
                Ui.navRow(this, m.name, null, R.drawable.ic_task_macro) {
                    handler.post { choose(m.raw, null) }
                }
            )
        }
        SideSheet.Page(PICKER_TITLE, body)
    }

    /**
     * "Lấy thông tin tướng": every hero down the All-heroes list, the heroes chosen (names pasted, or ticked among
     * those kept from earlier runs, found on the list by [HeroSearch]), or the hero page open now. With [skins],
     * "Trang phục tướng": the same heroes, each skin photographed on the hero's "Tr.phục" tab ([SkinReader]).
     */
    private fun heroPage(skins: Boolean = false): SideSheet.Page = Ui.overGame {
        val c = this

        // Choices kept apart from "Lấy thông tin tướng", which has its own.
        fun key(name: String) = if (skins) "skins.$name" else name
        val body = Ui.stack(c)
        val summary = footLine()
        var refresh: () -> Unit = {}
        val ways = listOf("all", "chosen", "open")
        // The way chosen last time; before the list's two ways were one, kept as the mode's number.
        val savedWay = uiPrefs.getString(key("heroWay"), null) ?: when (uiPrefs.getInt(key("heroMode"), 0)) {
            1 -> "all"
            2 -> "open"
            else -> "chosen"
        }
        var way = ways.indexOf(savedWay).coerceAtLeast(0)
        val chosenBox = Ui.stack(c)
        val openBox = Ui.stack(c)
        body.addView(
            Ui.segmented(c, listOf("Tất cả", "Chọn tướng", "Đang mở"), way) {
                way = it
                chosenBox.visibility = if (way == 1) View.VISIBLE else View.GONE
                openBox.visibility = if (way == 2) View.VISIBLE else View.GONE
                refresh()
            },
            LinearLayout.LayoutParams(-1, -2)
        )

        // The heroes chosen: names pasted as plain text ([HeroList]), and ticks on the names kept from earlier runs.
        val pasted = Ui.field(c, "Violet, Murad, Lữ Bố", uiPrefs.getString(key("pastedNames"), "").orEmpty()).apply {
            setSingleLine(false)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 6
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        chosenBox.addView(pasted)
        val chips = FlowRow(c)
        chosenBox.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val savedSlot = Ui.stack(c)
        chosenBox.addView(savedSlot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        body.addView(chosenBox)
        var known = emptyList<HeroIndex.Entry>()
        val ticked = LinkedHashSet(uiPrefs.getString("pickNames", "").orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() })

        fun fromText() = HeroList.parse(pasted.text.toString(), HeroIndex.names(known))

        fun same(a: String, b: String) = HeroFinder.same(HeroNames.slug(a), HeroNames.slug(b))

        /** The heroes a run of chosen heroes would take: those pasted, then those ticked. */
        fun picked(): List<String> = (fromText() + ticked).fold(ArrayList()) { kept, name ->
            if (kept.none { same(it, name) }) kept += name
            kept
        }

        // The hero page open now.
        val single = Ui.field(c, "Tên tướng · trống thì tự đọc").apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) }
        }
        openBox.addView(single)
        body.addView(openBox)

        // Skill options; the skin step keeps its own pace and takes none of them.
        val options = Ui.stack(c).apply { setPadding(0, dp(8), 0, 0) }
        val fast = toggleRow(options, "Chạy nhanh", !skins && uiPrefs.getBoolean("fast", false)) { refresh() }
        val detailOnly = toggleRow(options, "Chỉ ảnh Chi tiết", !skins && uiPrefs.getBoolean("detailOnly", false)) { refresh() }
        val directSkills =
            toggleRow(options, "Chuyển thẳng giữa các chiêu", !skins && uiPrefs.getBoolean("directSkills", false)) { refresh() }
        if (!skins) body.addView(options)

        fun nameChip(name: String, unsure: Boolean, remove: (() -> Unit)?) = Ui.text(
            c,
            (if (unsure) "? " else "") + name + (if (remove != null) "  ×" else ""),
            13f,
            if (unsure) Ui.muted else Ui.ink
        ).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            includeFontPadding = false
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(15).toFloat()
                if (unsure) {
                    setStroke(dp(1), Ui.muted, dp(3).toFloat(), dp(3).toFloat())
                } else {
                    setColor(Ui.pale)
                }
            }
            contentDescription = if (unsure) "$name, chưa gặp ở lượt trước" else name
            if (remove != null) setOnClickListener { remove() }
        }

        /** The kept names to tick, and a name typed that is none of them to add as it is. */
        fun savedPage(): SideSheet.Page = Ui.overGame {
            val page = Ui.stack(c)
            val search = Ui.field(c, "Gõ tên tướng")
            page.addView(search)
            val list = Ui.stack(c)
            page.addView(list)

            fun fill() = Ui.overGame {
                list.removeAllViews()
                val q = search.text.toString().trim().take(40)
                val slug = HeroNames.slug(q).takeIf { q.isNotEmpty() }
                val all = (HeroIndex.names(known) + ticked).distinctBy { HeroNames.slug(it) }
                val shown = all.filter { slug == null || HeroNames.slug(it).contains(slug) || HeroFinder.same(HeroNames.slug(it), slug) }
                if (slug != null && q.count { it.isLetter() } >= 2 && all.none { HeroNames.slug(it) == slug }) {
                    list.addView(
                        Ui.button(c, "Thêm tướng: $q") {
                            ticked.add(q)
                            search.setText("")
                        }
                    )
                }
                if (all.isEmpty() && slug == null) list.addView(Ui.text(c, "Chưa có tên đã lưu", 13f, Ui.muted))
                // Ticked names first, then the others, at most 60 at once: typing narrows them.
                for (n in shown.sortedBy { if (it in ticked) 0 else 1 }.take(60)) {
                    list.addView(
                        Ui.checkRow(c, n, n in ticked) { on ->
                            if (on) ticked.add(n) else ticked.remove(n)
                        }
                    )
                }
            }
            search.addTextChangedListener(Ui.afterText { fill() })
            SideSheet.Page("Tên đã lưu", page, input = true, onShow = { fill() })
        }

        fun renderNames() = Ui.overGame {
            chips.removeAllViews()
            // One chip a hero, as the run takes them: a name spelt two ways ("Supenman", "Superman") is one hero.
            val kept = HeroIndex.names(known).map { HeroNames.slug(it) }

            fun met(name: String) = HeroNames.slug(name) in kept
            // A spelling met in earlier runs wins over a typo of it.
            val read = fromText().fold(ArrayList<String>()) { shown, name ->
                val at = shown.indexOfFirst { same(it, name) }
                if (at < 0) {
                    shown += name
                } else if (!met(shown[at]) && met(name)) {
                    shown[at] = name
                }
                shown
            }
            for (n in read) {
                val fresh = kept.isNotEmpty() && kept.none { HeroFinder.same(it, HeroNames.slug(n)) }
                chips.addView(nameChip(n, fresh, null))
            }
            // Ticked names too: one chip a hero, also between two spellings both kept from earlier runs.
            val tickedShown = ticked.fold(ArrayList<String>()) { shown, t ->
                if ((read + shown).none { same(it, t) }) shown += t
                shown
            }
            for (n in tickedShown) {
                chips.addView(
                    nameChip(n, false) {
                        ticked.removeAll { same(it, n) }
                        refresh()
                    }
                )
            }
            chips.visibility = if (chips.childCount > 0) View.VISIBLE else View.GONE
            savedSlot.removeAllViews()
            val count = (HeroIndex.names(known) + ticked).distinctBy { HeroNames.slug(it) }.size
            savedSlot.addView(Ui.navRow(c, "Tên đã lưu", count.takeIf { it > 0 }?.toString()) { sheet.push(savedPage()) })
        }
        val shot = averageShot()
        val total = uiPrefs.getInt("heroTotal", 0).takeIf { it > 0 }

        /** Time and room for the whole run, in the foot; null when no hero is chosen. */
        fun estimate(): Double? {
            val batch = way != 2
            val asked = when (way) {
                0 -> BuiltInMacros.ALL
                1 -> picked().size
                else -> 1
            }
            if (asked == 0) {
                foot(summary, "Chưa chọn tướng", true)
                return null
            }
            val heroes = if (asked >= BuiltInMacros.ALL) total ?: 130 else asked
            val photos = heroes * (
                if (skins) {
                    SkinReader.TYPICAL
                } else if (detailOnly.isChecked) {
                    6
                } else {
                    10
                }
                )
            // Times of earlier runs that went through without a pause, else the steps' own; the way in about a minute.
            val kept = RunTimes.get(uiPrefs, RunTimes.hero(batch, fast.isChecked, detailOnly.isChecked, directSkills.isChecked, skins))
            val entry = if (batch) RunTimes.get(uiPrefs, RunTimes.ENTRY) ?: 60.0 else 0.0
            // Finding a hero by name reads the cards' names: a few seconds more than tapping a card.
            val each = kept ?: (
                BuiltInMacros.secondsPerHero(batch, fast.isChecked, detailOnly.isChecked, directSkills.isChecked, skins) +
                    if (way == 1) 1.5 else 0.0
                )
            val seconds = heroes * each + entry
            val (line, short) = cost(seconds, photos * shot)
            val who = if (way == 0 && total == null) "~$heroes" else "$heroes"
            foot(summary, "$who tướng · $photos ảnh\n$line", short)
            return seconds
        }
        refresh = {
            renderNames()
            estimate()
        }
        pasted.addTextChangedListener(Ui.afterText { refresh() })
        chosenBox.visibility = if (way == 1) View.VISIBLE else View.GONE
        openBox.visibility = if (way == 2) View.VISIBLE else View.GONE
        // The names kept, rebuilt from the saved runs the first time.
        io.execute {
            val entries = HeroIndex.loadOrRebuild(filesDir, File(filesDir, "captures"))
            handler.post {
                known = entries
                refresh()
            }
        }

        fun pick() {
            try {
                uiPrefs.edit().putString(key("heroWay"), ways[way]).apply()
                if (!skins) {
                    uiPrefs.edit().putBoolean("fast", fast.isChecked).putBoolean("detailOnly", detailOnly.isChecked)
                        .putBoolean("directSkills", directSkills.isChecked).apply()
                }
                // A run down the list always goes in by itself and checks the account ([GameEntryPolicy]).
                val trace = uiPrefs.getBoolean("traceEntry", true)
                val raw = when (way) {
                    0 -> BuiltInMacros.create(
                        "Danh sách tướng", BuiltInMacros.ALL, true, fast.isChecked, detailOnly.isChecked,
                        directSkills.isChecked, true, true, trace, skins
                    )
                    1 -> {
                        val heroes = picked()
                        if (heroes.isEmpty()) {
                            pasted.error = "Dán hoặc chọn ít nhất một tướng"
                            return
                        }
                        if (heroes.size > BuiltInMacros.ALL) {
                            pasted.error = "Tối đa ${BuiltInMacros.ALL} tướng một lượt"
                            return
                        }
                        uiPrefs.edit().putString("pickNames", ticked.joinToString("\n"))
                            .putString(key("pastedNames"), pasted.text.toString()).apply()
                        BuiltInMacros.named(heroes, fast.isChecked, detailOnly.isChecked, directSkills.isChecked, true, true, trace, skins)
                    }
                    else -> BuiltInMacros.create(
                        single.text.toString(),
                        1,
                        false,
                        fast.isChecked,
                        detailOnly.isChecked,
                        directSkills.isChecked,
                        skins = skins
                    )
                }
                choose(raw, estimate())
            } catch (e: Exception) {
                status(e.message ?: "Không tạo được tác vụ")
            }
        }
        SideSheet.Page(
            if (skins) TASK_NAMES[1] else TASK_NAMES[0],
            body,
            "Chọn",
            summary,
            input = true,
            onPrimary = { pick() },
            onShow = { refresh() }
        )
    }

    /** The hero statistics: the chosen tables of "Bảng Phân Bậc Tướng", for the chosen kinds of match ([RankingReader]). */
    private fun rankingPage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(this)
        val summary = footLine()
        var refresh: () -> Unit = {}
        // Both tables and all three kinds of match unless chosen otherwise last time.
        val saved = uiPrefs.getString("rankCombos", null)?.split(',')?.toSet()
        val tableRow = choices(body, "Bảng")
        val tables = RankScreens.Table.values().associateWith { t ->
            Ui.choice(this, t.label, saved == null || saved.any { it.startsWith(t.slug) }) { refresh() }.also { tableRow.addView(it) }
        }
        val modeRow = choices(body, "Chế độ")
        val modes = RankScreens.Mode.values().associateWith { m ->
            val label = when (m) {
                RankScreens.Mode.ALL -> "Đấu hạng"
                RankScreens.Mode.FIVE -> "Đấu 5v5"
                RankScreens.Mode.ELITE -> "Tinh Anh trở lên"
            }
            Ui.choice(this, label, saved == null || saved.any { it.endsWith(m.slug) }) { refresh() }.also { modeRow.addView(it) }
        }

        fun chosen() = RankScreens.COMBOS.filter { tables.getValue(it.table).isChecked && modes.getValue(it.mode).isChecked }

        fun estimate(): Double? {
            val n = chosen().size
            if (n == 0) {
                foot(summary, "Chưa chọn bảng", true)
                return null
            }
            // A list of about 28 screens, some 4 seconds each, unless earlier clean runs tell better.
            val kept = RunTimes.get(uiPrefs, RunTimes.TABLE)
            val seconds = n * (kept ?: (28 * 4.0)) + (RunTimes.get(uiPrefs, RunTimes.ENTRY) ?: 60.0)
            val photos = n * 28
            val (line, short) = cost(seconds, photos * 900_000L)
            foot(summary, "$n bảng · $photos ảnh\n$line", short)
            return seconds
        }
        refresh = { estimate() }
        refresh()

        fun pick() {
            val combos = chosen().map { it.slug }
            if (combos.isEmpty()) {
                status("Chọn ít nhất một bảng và một chế độ")
                return
            }
            uiPrefs.edit().putString("rankCombos", combos.joinToString(",")).apply()
            choose(BuiltInMacros.ranking(true, true, uiPrefs.getBoolean("traceEntry", true), combos), estimate())
        }
        SideSheet.Page(TASK_NAMES[2], body, "Chọn", summary, onPrimary = { pick() })
    }

    /**
     * The shop's items, "Trang bị" ([ItemReader]): which tabs, whether a long text is dragged for the rest, whether
     * "Chi tiết đồ" of each item is opened.
     */
    private fun itemsPage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(this)
        val summary = footLine()
        var refresh: () -> Unit = {}
        // Every tab unless chosen otherwise last time.
        val saved = uiPrefs.getString("itemTabs", null)?.split(',')?.toSet()
        val row = choices(body, "Tab")
        val tabs = ItemScreens.TABS.map { t ->
            Ui.choice(this, t.label, saved == null || t.slug in saved) { refresh() }.also { row.addView(it) }
        }

        fun chosen() = ItemScreens.TABS.filterIndexed { i, _ -> tabs[i].isChecked }.map { it.slug }
        body.addView(Ui.section(this, "Mỗi món"))
        val text = toggleRow(body, "Kéo hết mô tả dài", uiPrefs.getBoolean("itemText", true)) { refresh() }
        val details = toggleRow(body, "Mở Chi tiết đồ", uiPrefs.getBoolean("itemDetails", true)) { refresh() }

        fun estimate(): Double? {
            val n = chosen().size
            if (n == 0) {
                foot(summary, "Chưa chọn tab", true)
                return null
            }
            val options = ItemReader.Options(text.isChecked, details.isChecked)
            val items = ItemReader.TYPICAL * n / ItemScreens.TABS.size
            val seconds = items * ItemReader.seconds(options) + (RunTimes.get(uiPrefs, RunTimes.ENTRY) ?: 60.0) + 20
            val photos = ItemReader.photos(n, options)
            val (line, short) = cost(seconds, photos * 900_000L)
            foot(summary, "~$items món · $photos ảnh\n$line", short)
            return seconds
        }
        refresh = { estimate() }
        refresh()

        fun pick() {
            val slugs = chosen()
            if (slugs.isEmpty()) {
                status("Chọn ít nhất một tab")
                return
            }
            uiPrefs.edit().putBoolean("itemText", text.isChecked).putBoolean("itemDetails", details.isChecked)
                .putString("itemTabs", slugs.joinToString(",")).apply()
            choose(
                BuiltInMacros.items(true, true, uiPrefs.getBoolean("traceEntry", true), slugs, text.isChecked, details.isChecked),
                estimate()
            )
        }
        SideSheet.Page(TASK_NAMES[6], body, "Chọn", summary, onPrimary = { pick() })
    }

    /** The players' ranking of each hero, "Chiến khu" ([BoardReader]): which tabs, how many top players, opened or not. */
    private fun boardPage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(this)
        val summary = footLine()
        var refresh: () -> Unit = {}
        // The country's top three and "Số 1 máy chủ" unless chosen otherwise last time; the others when chosen.
        val saved =
            uiPrefs.getString("boardWants", null)?.split(',')?.map { it.substringBefore(':') }?.toSet()
                ?: BoardScreens.DEFAULT.map { it.tab.slug }.toSet()
        val order =
            listOf(
                BoardScreens.Tab.COUNTRY,
                BoardScreens.Tab.TOP,
                BoardScreens.Tab.SERVER,
                BoardScreens.Tab.PROVINCE,
                BoardScreens.Tab.AREA
            )
        val row = choices(body, "Bảng")
        val tabs = order.associateWith { t ->
            val label = when (t) {
                BoardScreens.Tab.COUNTRY -> "Quốc gia"
                BoardScreens.Tab.TOP -> "Số 1 máy chủ"
                BoardScreens.Tab.SERVER -> "Toàn máy chủ"
                BoardScreens.Tab.PROVINCE -> "Tỉnh"
                BoardScreens.Tab.AREA -> "Miền"
            }
            Ui.choice(this, label, t.slug in saved) { refresh() }.also { row.addView(it) }
        }
        // How far down each list: the usual depths, and the one used last time if another.
        body.addView(Ui.section(this, "Mỗi bảng"))
        val last = uiPrefs.getInt("boardTop", 3).coerceIn(1, BoardScreens.ALL)
        val depths = (listOf(3, 10, BoardScreens.ALL) + last).distinct().sorted()
        var top = last
        body.addView(
            Ui.segmented(this, depths.map { if (it >= BoardScreens.ALL) "Hết" else "Top $it" }, depths.indexOf(last)) {
                top = depths[it]
                refresh()
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
        )
        val people = toggleRow(body, "Mở từng người chơi", uiPrefs.getBoolean("boardPlayers", true)) { refresh() }.apply {
            contentDescription = "Mở từng người trong top: chụp hồ sơ, sao chép tên và UID"
        }

        fun chosen() = order.filter { tabs.getValue(it).isChecked }.map {
            BoardScreens.Want(it, if (it == BoardScreens.Tab.TOP) 1 else top)
        }

        fun estimate(): Double? {
            // Every hero, about 130.
            val heroes = 130
            val wanted = chosen()
            if (wanted.isEmpty()) {
                foot(summary, "Chưa chọn bảng", true)
                return null
            }
            // A hero: about 8 s to choose it, then 3 s a tab and 3.5 s a screen; a whole list about 12 screens.
            // A player opened: about 14 s for the card, the page, the picture and the way back; a whole list about 30.
            val pages = wanted.sumOf { if (it.pages >= BoardScreens.ALL) 12 else it.pages }
            val opened = if (people.isChecked) {
                wanted.filter { it.tab != BoardScreens.Tab.TOP }.sumOf { if (it.top >= BoardScreens.ALL) 30 else it.top }
            } else {
                0
            }
            val kept = RunTimes.get(uiPrefs, boardKey(wanted, people.isChecked))
            val seconds = heroes * (kept ?: (8.0 + wanted.size * 3.0 + pages * 3.5 + opened * 14.0)) +
                (RunTimes.get(uiPrefs, RunTimes.ENTRY) ?: 60.0)
            val photos = heroes * (pages + opened * 2)
            val (line, short) = cost(seconds, photos * averageShot())
            foot(summary, "~$heroes tướng · $photos ảnh\n$line", short)
            return seconds
        }
        refresh = { estimate() }
        refresh()

        fun pick() {
            val wanted = chosen()
            if (wanted.isEmpty()) {
                status("Chọn ít nhất một bảng")
                return
            }
            uiPrefs.edit().putInt("boardTop", top).putString("boardWants", wanted.joinToString(",") { "${it.tab.slug}:${it.top}" })
                .putBoolean("boardPlayers", people.isChecked).apply()
            choose(
                BuiltInMacros.board(true, true, uiPrefs.getBoolean("traceEntry", true), BuiltInMacros.ALL, wanted, people.isChecked),
                estimate()
            )
        }
        SideSheet.Page(TASK_NAMES[3], body, "Chọn", summary, onPrimary = { pick() })
    }

    /**
     * Cờ Liên Quân: the left categories and the right tabs chosen one by one; opening the details of each piece, sign
     * or item are their own choices, none of the tabs forced on.
     */
    private fun chessPage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(this)
        val summary = footLine()
        var refresh: () -> Unit = {}
        val saved = uiPrefs.getString("chessTopics", "")?.split(',')?.toSet().orEmpty()
        val checks = linkedMapOf<String, CheckBox>()
        val quick = LinearLayout(this)
        quick.addView(
            Ui.button(this, "Chọn hết") { checks.values.forEach { it.isChecked = true } }.apply { textSize = 13f },
            LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) }
        )
        quick.addView(
            Ui.button(this, "Bỏ hết") { checks.values.forEach { it.isChecked = false } }.apply { textSize = 13f },
            LinearLayout.LayoutParams(0, dp(36), 1f)
        )
        body.addView(quick)
        val rows = HashMap<String, FlowRow>()
        for (topic in ChessWiki.TOPICS) {
            val row = rows.getOrPut(topic.section) { choices(body, topic.side) }
            checks[topic.key] = Ui.choice(this, topic.label, topic.key in saved) { refresh() }.also { row.addView(it) }
        }
        body.addView(Ui.section(this, "Cách chụp"))
        lateinit var fast: android.widget.Switch
        val quickCapture = toggleRow(body, "Chụp nhanh", uiPrefs.getBoolean("chessQuick", true)) { on ->
            fast.visibility = if (on) View.GONE else View.VISIBLE
        }.apply { contentDescription = "Chụp nhanh: chỉ đọc điểm ảnh, đặt tên theo số thứ tự" }
        fast = toggleRow(body, "Chạy nhanh", uiPrefs.getBoolean("chessFast", true)) {}
        fast.visibility = if (quickCapture.isChecked) View.GONE else View.VISIBLE
        val heroDetails = toggleRow(body, "Mở từng quân cờ", uiPrefs.getBoolean("chessHeroDetails", false)) {}
        val synergyDetails = toggleRow(body, "Mở từng phe, nghề", uiPrefs.getBoolean("chessSynergyDetails", false)) {}
        val equipmentDetails = toggleRow(body, "Mở từng trang bị", uiPrefs.getBoolean("chessEquipmentDetails", false)) {}
        // Photos the game saves itself (Save Photo → Sure) into Pictures, copied and sorted after each.
        val source = GamePhotoImport.hasSource(this)
        val nativeRow = choices(body, "Ảnh gốc của game")
        val savedNative = uiPrefs.getString("chessNativeGroups", "").orEmpty().split(',').toSet()
        val nativeChecks = linkedMapOf<String, CheckBox>()
        GamePhotoImport.GROUPS.filter { it.key != "chua-phan-loai" }.forEach { group ->
            nativeChecks[group.key] = Ui.choice(this, group.title, source && group.key in savedNative) { refresh() }.apply {
                isEnabled = source
                alpha = if (source) 1f else .45f
            }.also { nativeRow.addView(it) }
        }
        if (!source) body.addView(Ui.text(this, "Chọn Pictures trong app trước", 12f, Ui.muted))

        fun count() {
            val topics = checks.values.count { it.isChecked }
            val native = nativeChecks.values.count { it.isChecked }
            if (topics + native == 0) {
                foot(summary, "Chưa chọn mục", true)
            } else {
                foot(summary, "$topics mục" + if (native > 0) " · $native nhóm ảnh gốc" else "")
            }
        }
        refresh = { count() }
        refresh()

        fun pick() {
            val native = nativeChecks.filterValues { it.isChecked }.keys.toSet()
            if (native.isNotEmpty() && !GamePhotoImport.hasSource(this)) {
                status("Chọn Pictures trong app trước khi tải ảnh gốc")
                return
            }
            val selected = checks.filterValues { it.isChecked }.keys.toSet() + ChessWiki.topicsForNative(native)
            if (selected.isEmpty()) {
                status("Chọn ít nhất một mục Bách khoa hoặc nhóm ảnh gốc")
                return
            }
            val trace = uiPrefs.getBoolean("chessTraceEntry", uiPrefs.getBoolean("traceEntry", true))
            val options = ChessWiki.Options(
                selected, true, true, trace, heroDetails.isChecked, synergyDetails.isChecked, equipmentDetails.isChecked, native,
                fast.isChecked, quick = quickCapture.isChecked
            )
            uiPrefs.edit().putString("chessTopics", selected.joinToString(","))
                .putString("chessNativeGroups", native.joinToString(","))
                .putBoolean("chessHeroDetails", heroDetails.isChecked)
                .putBoolean("chessFast", fast.isChecked).putBoolean("chessQuick", quickCapture.isChecked)
                .putBoolean("chessSynergyDetails", synergyDetails.isChecked).putBoolean("chessEquipmentDetails", equipmentDetails.isChecked)
                .apply()
            choose(BuiltInMacros.chess(options), null)
        }
        SideSheet.Page(TASK_NAMES[4], body, "Chọn", summary, onPrimary = { pick() })
    }

    /** Đề cử Pro for every hero ([ProSimpleReader]): how many combos to apply and photograph each. */
    private fun proPage(): SideSheet.Page = Ui.overGame {
        val body = Ui.stack(this)
        body.addView(Ui.section(this, "Combo mỗi tướng").apply { setPadding(0, dp(2), 0, dp(6)) })
        val last = uiPrefs.getInt("proCombos", ProSimpleReader.MAX).coerceIn(1, BuiltInMacros.ALL)
        val counts = (listOf(1, 3, 5, BuiltInMacros.ALL) + last).distinct().sorted()
        var combos = last
        body.addView(
            Ui.segmented(
                this,
                counts.map {
                    if (it >=
                        BuiltInMacros.ALL
                    ) {
                        "Tất cả"
                    } else {
                        "$it"
                    }
                },
                counts.indexOf(last)
            ) { combos = counts[it] },
            LinearLayout.LayoutParams(-1, -2)
        )
        SideSheet.Page(
            TASK_NAMES[5],
            body,
            "Chọn",
            onPrimary = {
                uiPrefs.edit().putInt("proCombos", combos).apply()
                choose(BuiltInMacros.proBuilds(combos = combos), null)
            }
        )
    }

    /**
     * Separate event-invite task adapter. One macro step covers every selected Garena account.
     * Its private progress lives in the run folder; credentials and invite code stay in
     * Android Keystore-backed private preferences and never enter the exported ZIP.
     */
    private fun eventInvite(step: JSONObject, isActive: () -> Boolean, finish: (String?) -> Unit) {
        val refs = step.getJSONArray("accountKeys")
        val keys = (0 until refs.length()).map { refs.getString(it) }
        val fingerprint = step.getString("codeFingerprint")
        val invite = EventInviteAccounts.loadCode(this, fingerprint)
            ?: return finish("Mã mời đã đổi hoặc không đọc được. Chọn lại tác vụ để dùng mã mới.")
        if (!EventInviteAccounts.validateSelection(this, keys)) {
            return finish("Tài khoản sự kiện đã bị sửa/xóa hoặc mất khóa mã hóa. Chọn lại tác vụ và kiểm tra mật khẩu.")
        }
        val activeRun = runId
        val directory = File(filesDir, "captures/$activeRun").apply { mkdirs() }
        val journalFile = File(directory, "event-invite-progress.json")

        val adapter = object : EventInviteRunner.Screen {
            override val alive get() = isActive() && runId == activeRun

            override fun loadLedger(): JSONObject? = if (journalFile.isFile) {
                // A corrupted existing ledger must fail closed; do not overwrite it with "new".
                try {
                    JSONObject(journalFile.readText())
                } catch (_: Exception) {
                    JSONObject().put("schema", -1)
                }
            } else {
                null
            }

            override fun saveLedger(journal: JSONObject): Boolean = try {
                if (!alive) {
                    false
                } else {
                    val temp = File(directory, "event-invite-progress.json.part")
                    temp.writeText(journal.toString(2))
                    val saved = temp.moveOnto(journalFile)
                    if (!saved) temp.delete()
                    saved
                }
            } catch (e: Exception) {
                CrashLog.record(this@CollectorService, "Không lưu được tiến độ sự kiện", e)
                false
            }

            override fun login(key: String, then: (Boolean, String?) -> Unit) {
                val credential = EventInviteAccounts.load(this@CollectorService, key)
                if (credential == null || !alive) {
                    then(false, "Không đọc được tài khoản Garena sự kiện; kiểm tra danh sách riêng.")
                    return
                }
                entering = true
                enterGame(toLobby = true, alive = isActive, eventAccount = credential) { outcome ->
                    if (!alive) return@enterGame
                    entering = false
                    when (outcome) {
                        is GameEntry.Outcome.Ready -> {
                            note("Đã đăng nhập Garena bằng danh sách sự kiện, không cần UID")
                            then(true, null)
                        }
                        is GameEntry.Outcome.Failed -> then(false, outcome.reason)
                    }
                }
            }

            override fun look(then: (EventInviteRunner.Look?) -> Unit) {
                if (!alive || foreground() != game) {
                    then(null)
                    return
                }
                grab { bitmap ->
                    if (bitmap == null || !alive || foreground() != game) {
                        bitmap?.recycle()
                        then(null)
                        return@grab
                    }
                    val hierarchy = screenWords()
                    try {
                        io.execute {
                            val scene = try {
                                val pixels = GameScreens.read(bitmap.width, bitmap.height) { y, row ->
                                    bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
                                }
                                val words = hierarchy + GameText.words(bitmap)
                                val first = EventInviteScreens.classify(words, pixels.kind == GameScreens.Kind.LOBBY)
                                if (first.kind == EventInviteScreens.Kind.REWARD) {
                                    val receiptWords = words + GameText.eventInviteReward(bitmap)
                                    first.copy(words = receiptWords, tickets = EventInviteScreens.rewardTickets(receiptWords))
                                } else if (first.kind != EventInviteScreens.Kind.INVITE) {
                                    first
                                } else {
                                    // Full-screen OCR is half-sized and the 0/1 label is tiny.
                                    // Re-read ONLY the quota band from this SAME verified modal,
                                    // at native resolution with a colour-aware contrast fallback.
                                    val focused = GameText.eventInviteQuota(bitmap)
                                    val textQuota = EventInviteScreens.quota(focused)
                                    val firstQuota = if (first.used != null && first.dailyLimit != null) {
                                        first.used to first.dailyLimit
                                    } else {
                                        null
                                    }
                                    // ML Kit can read "Hôm nay đã nhập / mã" yet omit BOTH
                                    // magenta/orange numbers. In that exact case, the small
                                    // colour shapes provide an independent 0/1 vs 1/1 reading.
                                    // Never enable pixel matching on an unidentified page or
                                    // when the daily-quota caption itself is not visible.
                                    val hasCaption = (words + focused).any { word ->
                                        EventInviteScreens.isQuotaWord(word) &&
                                            (word.plain.contains("homnay") || word.plain.contains("danhap"))
                                    }
                                    val byPixels = if (hasCaption) {
                                        EventInviteQuotaPixels.read(bitmap.width, bitmap.height) { x, y ->
                                            bitmap.getPixel(x, y)
                                        }?.let { it.used to it.dailyLimit }
                                    } else {
                                        null
                                    }
                                    val observations = listOfNotNull(firstQuota, textQuota, byPixels).distinct()
                                    val detectedQuota = observations.singleOrNull()
                                    val verified = if (focused.isNotEmpty()) {
                                        EventInviteScreens.classify(
                                            words.filterNot(EventInviteScreens::isQuotaWord) + focused
                                        )
                                    } else {
                                        first
                                    }
                                    // Conflicting, incomplete, or absent evidence is UNKNOWN;
                                    // never submit a code or skip an account by guessing.
                                    verified.copy(
                                        used = detectedQuota?.first,
                                        dailyLimit = detectedQuota?.second
                                    )
                                }
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được popup sự kiện", e)
                                null
                            }
                            handler.post {
                                val detected = scene
                                if (!alive || detected == null || foreground() != game) {
                                    bitmap.recycle()
                                    then(null)
                                } else {
                                    then(object : EventInviteRunner.Look {
                                        override val scene: EventInviteScreens.Scene = detected
                                        private var released = false

                                        override fun done(keep: String?) {
                                            if (released) return
                                            released = true
                                            if (keep != null &&
                                                scene.kind !in setOf(EventInviteScreens.Kind.INVITE, EventInviteScreens.Kind.UNKNOWN)
                                            ) {
                                                store(bitmap, activeRun, "event-diagnostic-$keep") {}
                                            } else {
                                                bitmap.recycle()
                                            }
                                        }

                                        override fun keep(name: String, then: (Boolean) -> Unit) {
                                            if (released || !alive) return then(false)
                                            released = true
                                            readerStore(bitmap, activeRun, false, isActive, name, then)
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        bitmap.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                if (!alive || foreground() != game) return then(false)
                touchGame(tapAt(x, y), true, then)
            }

            /**
             * The code into a game field through the keyboard: [open] taps the field, the input adapter clears and
             * fills the keyboard's editor and presses its OK, then [matches] must find the code back in the game.
             */
            fun typeInto(code: String, open: ((Boolean) -> Unit) -> Unit, matches: (Bitmap) -> Boolean, then: (Boolean, String?) -> Unit) {
                if (!alive || foreground() != game || !EventInviteAccounts.validCode(code)) {
                    return then(false, "Chưa xác minh được màn hình game trước khi mở bàn phím nhập mã")
                }

                // The native editor may belong to Unity or the selected IME.
                // The input adapter verifies both owners while this watcher is suspended.
                entering = true
                val input = EventInviteImeInput(
                    service = this@CollectorService,
                    handler = handler,
                    gamePackage = game,
                    code = code,
                    active = { alive },
                    open = open,
                    holdInputShield = {
                        val lease = captureShield.acquire()
                        val release: () -> Unit = { captureShield.release(lease) }
                        release
                    },
                    prepareInput = { action ->
                        val lease = captureShield.acquire()
                        handler.postDelayed({
                            try {
                                if (alive && captureShield.contains(lease)) action()
                            } finally {
                                captureShield.release(lease)
                            }
                        }, 240L)
                    },
                    visualOk = { cb ->
                        // Some OEM IMEs draw OK on a Canvas without an accessible button.
                        // OCR only its right-hand action region. The plaintext code in the
                        // left editor is never recorded or passed to OCR here.
                        grab(anyApp = true) { bitmap ->
                            if (bitmap == null || !alive) {
                                bitmap?.recycle()
                                cb(null)
                                return@grab
                            }
                            try {
                                io.execute {
                                    val point = try {
                                        GameText.eventInviteKeyboardOk(bitmap)
                                    } catch (e: Exception) {
                                        CrashLog.record(this@CollectorService, "Không nhận diện được nút OK bàn phím", e)
                                        null
                                    } finally {
                                        bitmap.recycle()
                                    }
                                    handler.post { cb(if (alive) point else null) }
                                }
                            } catch (_: Exception) {
                                bitmap.recycle()
                                cb(null)
                            }
                        }
                    },
                    verifyGameCode = { cb ->
                        if (!alive || foreground() != game) {
                            cb(false)
                        } else {
                            grab { bitmap ->
                                if (bitmap == null || !alive) {
                                    bitmap?.recycle()
                                    cb(false)
                                    return@grab
                                }
                                try {
                                    io.execute {
                                        val matched = try {
                                            matches(bitmap)
                                        } catch (e: Exception) {
                                            CrashLog.record(this@CollectorService, "Không kiểm chứng được mã trong game", e)
                                            false
                                        } finally {
                                            bitmap.recycle()
                                        }
                                        handler.post { cb(alive && matched && foreground() == game) }
                                    }
                                } catch (_: Exception) {
                                    bitmap.recycle()
                                    cb(false)
                                }
                            }
                        }
                    },
                    finish = { ok, reason ->
                        entering = false
                        if (alive) {
                            then(ok, reason)
                        }
                    }
                )
                input.start()
            }

            /** Thập kỷ chung sức: the field of its "Hỗ trợ bạn bè" popup, and the code read back in it. */
            override fun typeInviteCode(code: String, then: (Boolean, String?) -> Unit) = typeInto(
                code,
                { cb -> touchGame(tapAt(.506, .464), true, cb) },
                { bitmap ->
                    val pixels = GameScreens.read(bitmap.width, bitmap.height) { y, row ->
                        bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
                    }
                    EventInviteScreens.classify(GameText.words(bitmap), pixels.kind == GameScreens.Kind.LOBBY).kind ==
                        EventInviteScreens.Kind.INVITE &&
                        GameText.eventInviteEnteredCode(bitmap, code)
                },
                then
            )

            /** An event page's own box: tapped where its hint was read, the code read back in its strip. */
            override fun typeCode(
                code: String,
                target: EventCodeRecipe.Target,
                page: (List<GameScreens.Word>) -> Boolean,
                then: (Boolean, String?) -> Unit
            ) = typeInto(
                code,
                { cb -> touchGame(tapAt(target.tap.first, target.tap.second), true, cb) },
                { bitmap -> page(GameText.words(bitmap)) && GameText.eventCodeInBox(bitmap, code, target.strip) },
                then
            )

            override fun drag(x: Double, from: Double, to: Double, then: (Boolean) -> Unit) {
                touchGame(this@CollectorService.drag(x, from, to, 700, 400), false, then)
            }

            override fun capture(name: String, then: (Boolean) -> Unit) {
                if (!alive) return then(false)
                this@CollectorService.capture(name, activeRun, wait = true, done = then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed({ if (alive) then() }, ms)
            }

            override fun say(message: String) {
                if (alive) {
                    lastStatus = message
                    refreshPanel()
                    note(message)
                }
            }
        }

        EventInviteRunner(keys, invite, fingerprint, adapter, BuiltInMacros.eventRecipe(step), finish).start()
    }

    /** Pro readers never bypass the existing foreground, path, cancellation, or screenshot shields. */
    private fun proBuilds(step: JSONObject, alive: () -> Boolean, finish: (String?) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val host = object : ProCollectionSession.Host {
            override val dryRun = dryRun
            override val root = File(filesDir, "captures/$adapterRun")

            override fun post(ms: Long, then: () -> Unit) {
                handler.postDelayed({ if (alive()) then() }, ms)
            }

            override fun report(text: String) {
                if (alive()) {
                    lastStatus = text
                    refreshPanel()
                }
            }

            override fun error(error: Exception) {
                CrashLog.record(this@CollectorService, "Không ghi được tiến độ Pro", error)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun store(bitmap: Bitmap, name: String, then: (Boolean) -> Unit) =
                readerStore(bitmap, adapterRun, dryRun, alive, name, then)

            override fun read(then: (Bitmap, List<GameScreens.Word>) -> Unit) = proRead(GameText::proWords, then)

            override fun readArcana(then: (Bitmap, List<GameScreens.Word>) -> Unit) = proRead(GameText::proArcanaWords, then)

            private fun proRead(ocr: (Bitmap) -> List<GameScreens.Word>, then: (Bitmap, List<GameScreens.Word>) -> Unit) {
                if (!alive()) return
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    finish("Không đủ dung lượng để thu thập Pro")
                    return
                }
                grab(anyApp = false) { bitmap ->
                    if (bitmap == null) {
                        if (alive()) finish("Không chụp được màn hình Pro")
                        return@grab
                    }
                    try {
                        io.execute {
                            val words = try {
                                ocr(bitmap).filter { it.bottom < .97 }
                            } catch (_: Exception) {
                                null
                            }
                            handler.post {
                                if (!alive()) {
                                    bitmap.recycle()
                                } else if (words == null) {
                                    bitmap.recycle()
                                    finish("Không đọc được màn hình Pro")
                                } else {
                                    then(bitmap, words)
                                }
                            }
                        }
                    } catch (_: Exception) {
                        bitmap.recycle()
                        if (alive()) finish("Không thể đọc ảnh Pro lúc này")
                    }
                }
            }

            override fun touch(
                action: CalibrationAction,
                target: GameScreens.Word?,
                verify: (
                    (List<CalibrationPoint>, (Boolean) -> Unit) -> Unit
                )?,
                then: (Boolean) -> Unit
            ) {
                if (!alive()) return
                val profile = calibrationProfile()
                val resolved = calibrationStore.resolve(profile, action)
                ProGestureAttempt(action, resolved, profile, target, teaching, alive, { note(it) }, { finish(it) }).run(
                    verify,
                    dispatch = { onFailure, completed ->
                        touchGameTarget(
                            calibrationGestures(action, resolved),
                            resolved.size == 1,
                            target,
                            action.label,
                            completed,
                            action = action,
                            retryAllowed = false,
                            verifyFinal = verify,
                            onFailure = onFailure
                        )
                    },
                    then = then
                )
            }
        }
        ProCollectionSession(host, alive, finish).start(step)
    }

    private fun chess(alive: () -> Boolean, finish: (ChessWikiReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        val ledger = File(filesDir, "captures/" + runId + "/chess-progress.json")
        val progressState = try {
            if (dryRun) JSONObject() else JSONObject(ledger.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        val doneIds = progressState.optJSONArray("finished").let { array ->
            (0 until (array?.length() ?: 0)).map { ChessWiki.heroIdentity(array!!.getString(it)) }.toMutableSet()
        }
        val detailPages = progressState.optJSONObject("detailPages") ?: JSONObject()

        fun persistProgress(): Boolean = if (dryRun) {
            true
        } else {
            try {
                ledger.parentFile?.mkdirs()
                val part = File(ledger.parentFile, ledger.name + ".part")
                part.writeText(
                    progressState.put("finished", org.json.JSONArray(doneIds.sorted()))
                        .put("detailPages", detailPages).toString()
                )
                require(part.moveOnto(ledger)) { "Không thay được file tiến độ" }
                true
            } catch (e: Exception) {
                CrashLog.record(this@CollectorService, "Không ghi được tiến độ Bách khoa", e)
                false
            }
        }
        val options = BuiltInMacros.chessOptions(readMacro().json)
        val timing = ChessWiki.Timing(options.fast)

        // A background save that failed stops the fast capture at its next image.
        var quickSaveFailed = false
        val screen = object : ChessWikiReader.Screen {
            override val alive get() = alive()
            override val completedHeroes get() = doneIds.count { it.startsWith("item:tat-ca-quan-co:hero-") }
            override val completedHeroSlots get() = ChessWiki.heroSlots(doneIds)

            override fun look(words: Boolean, then: (ChessWikiReader.Look?) -> Unit) {
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    note("Không đủ dung lượng trống")
                    return then(null)
                }
                grab(anyApp = true) { b ->
                    if (b == null) return@grab then(null)
                    val nodes = if (words) screenWords() else emptyList()
                    val rows = { y: Int, row: IntArray -> b.getPixels(row, 0, b.width, 0, y, b.width, 1) }
                    try {
                        chessReads.execute {
                            var itemTitle: String? = null
                            var facts: ChessFacts? = null
                            val data: Triple<List<GameScreens.Word>, IntArray, Boolean>? = try {
                                val modal = ChessWiki.modal(b)
                                val readWords = if (words) nodes + GameText.words(b) else nodes
                                if (words && modal && (options.equipmentDetails || options.synergyDetails)) {
                                    itemTitle = ChessPopupTitle.select(readWords) { ChessPopupTitle.whiteHeading(b, it) }
                                        ?: GameText.chessItemTitle(b)
                                }
                                if (options.quick) facts = ChessFacts.read(b.width, b.height, modal, rows)
                                Triple(readWords, ChessWiki.signature(b, modal), modal)
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn hình Bách khoa", e)
                                null
                            }
                            handler.post {
                                if (!alive()) {
                                    b.recycle()
                                    then(null)
                                } else if (data == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    val quick = facts
                                    then(object : ChessWikiReader.Look {
                                        override val words = data.first
                                        override val itemTitle = itemTitle
                                        override val signature = data.second
                                        override val modal = data.third
                                        override val height = b.height
                                        override val blankBelow = quick?.blankBelow ?: false
                                        override val drawerArt = quick?.drawerArt ?: true
                                        override val skillArt = quick?.skillArt ?: true
                                        override val saveDialog = quick?.saveDialog
                                        override val closeButton by lazy {
                                            GameScreens.closeButton(b.width, b.height) { yy, row ->
                                                b.getPixels(row, 0, b.width, 0, yy, b.width, 1)
                                            }
                                        }
                                        override val heroProfile by lazy {
                                            if (!modal && (quick?.heroGrid ?: ChessWiki.heroListVisible(this.words))) {
                                                HeroGrid.profile(b, ChessWiki.HERO_LAYOUT)
                                            } else {
                                                floatArrayOf()
                                            }
                                        }

                                        override fun hasHeroCard(x: Double, y: Double) = HeroGrid.hasCard(b.width, b.height, x, y) {
                                                yy,
                                                row
                                            ->
                                            b.getPixels(row, 0, b.width, 0, yy, b.width, 1)
                                        }

                                        override fun tiles(topic: ChessWiki.Topic) = ChessWiki.tiles(topic, b, this.words)

                                        override fun nativeTiles(topic: ChessWiki.Topic) = ChessWiki.nativeTiles(topic, b, this.words)

                                        override fun skillIcons() = ChessWiki.skillTiles(b)

                                        override fun nativeIconSignature(x: Double, y: Double) = NativePhotoReceipt.signature(b, x, y)

                                        override fun keep(name: String, then: (Boolean) -> Unit) {
                                            readerStore(b, adapterRun, dryRun, alive, stamp + "-" + name, then)
                                        }

                                        override fun loadingTiles() = ChessPixels.loadingTiles(b.width, b.height, rows)

                                        override val heroCardsBelow get() = ChessPixels.heroCardsBelow(b.width, b.height, rows)

                                        override fun blessingIcons() = ChessPixels.blessingIcons(b.width, b.height, rows).map { (x, y) ->
                                            ChessWiki.Tile(x, y, ChessPixels.blessingArt(b.width, b.height, x, y, rows))
                                        }

                                        override fun blessingProfile() = ChessPixels.blessingProfile(b.width, b.height, rows)

                                        override fun keepQuick(name: String, then: (Boolean) -> Unit) {
                                            if (quickSaveFailed || dryRun || !alive()) {
                                                b.recycle()
                                                return then(dryRun && alive() && !quickSaveFailed)
                                            }
                                            pendingSaves++
                                            store(b, adapterRun, stamp + "-" + name, replace = true) { ok ->
                                                pendingSaves--
                                                if (!ok) {
                                                    quickSaveFailed = true
                                                    note("Không lưu được ảnh $name")
                                                }
                                                saveWaiters.removeFirstOrNull()?.invoke()
                                                refreshPanel()
                                            }
                                            if (pendingSaves <=
                                                MAX_PENDING_SAVES
                                            ) {
                                                then(true)
                                            } else {
                                                saveWaiters.addLast { then(!quickSaveFailed) }
                                            }
                                        }

                                        override fun discard() {
                                            b.recycle()
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun readHeroTitle(then: (String?) -> Unit) {
                grab(anyApp = true) { shot ->
                    if (shot == null) return@grab then(null)
                    try {
                        io.execute {
                            val title = try {
                                GameText.chessHeroTitle(shot)
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Lỗi đọc riêng tiêu đề tướng Cờ Liên Quân", e)
                                null
                            }
                            shot.recycle()
                            handler.post { then(title) }
                        }
                    } catch (e: Exception) {
                        shot.recycle()
                        then(null)
                    }
                }
            }

            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun dragHeroList(d: Double, fling: Boolean, then: (Boolean) -> Unit) {
                val start = if (d > 0) .92 else .24
                val distance = kotlin.math.abs(d).coerceAtMost(.70)
                val end = if (d > 0) start - distance else start + distance
                calibratedTouch(
                    CalibrationAction(
                        "chess.v1.herolist." + (if (d > 0) "down" else "up") + (if (fling) ".fling" else ""),
                        "Cờ: kéo danh sách quân cờ",
                        listOf(CalibrationPoint(.76, start), CalibrationPoint(.76, end)),
                        relative = true,
                        durationMs = if (fling) 160 else 700,
                        holdMs = if (fling) 0 else 450
                    ),
                    then
                )
            }

            override fun swipe(x: Double, y: Double, toX: Double, toY: Double, then: (Boolean) -> Unit) {
                if (kotlin.math.abs(x - toX) < .003) {
                    touchGame(drag(x, y, toY, timing.move, timing.hold), false, then)
                } else {
                    val b = screen()
                    val path = Path().apply {
                        moveTo((x * (b.width() - 1)).toFloat(), (y * (b.height() - 1)).toFloat())
                        lineTo((toX * (b.width() - 1)).toFloat(), (toY * (b.height() - 1)).toFloat())
                    }
                    val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, timing.move)).build()
                    touchGame(gesture, false, then)
                }
            }

            /**
             * "Save Photo" is a game dialog, NOT our screenshot capture. Never tap Sure without
             * recognizing Save Photo, Sure and Cancel together from a fresh screenshot.
             */
            override fun nativeSave(
                group: String,
                item: String,
                x: Double,
                y: Double,
                preserveDetail: Boolean,
                aliases: Set<String>,
                reference: NativeSaveEvidence.Reference?,
                then: (NativeResult) -> Unit
            ) {
                if (!alive()) return
                if (dryRun) return then(NativeResult.SAVED) // No native Save Photo or gallery writes while teaching.
                val saveRunId = runId
                val earlyReady = NativeSaveReadiness.enabled(group, preserveDetail, options.fast)
                val receiptEnabled = group == "chieu-quan-co" && preserveDetail && reference != null
                var nativeAttempt: GamePhotoSession.Attempt? = null
                var recoveredAbsent = false
                var pendingReceipt = false

                fun currentRun() = alive() && runId == saveRunId

                fun startNativeSave(recovered: Boolean = false, reconcileOnly: Boolean = false) {
                    if (!currentRun()) return
                    val point = Path().apply {
                        val b = screen()
                        moveTo((x * (b.width() - 1)).toFloat(), (y * (b.height() - 1)).toFloat())
                    }
                    val hold = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(point, 0, 850L)).build()
                    // Keep the overlay hidden during the fast gesture/confirmation burst,
                    // but do not make Stop/Pause untouchable during long Pictures/OCR work.
                    // Each grab()/touchGame() has its own short shield, so it remains safe
                    // to release this outer lease if the transaction takes over 8 seconds.
                    val transaction = captureShield.acquire()
                    val watchdog = NativeSaveWatchdog(SystemClock::uptimeMillis)
                    var outerShieldReleased = false
                    var ended = false
                    var timeout: Runnable? = null
                    var resolving = false
                    var lastScene = NativeSaveEvidence.Scene.UNKNOWN
                    var lastReferenceUnchanged = false
                    var lastIconUnchanged = false
                    var lastTitle: String? = null
                    val dispatchGuard = NativeSaveDispatchGuard {
                        val attempt = nativeAttempt
                        if (attempt != null) {
                            try {
                                io.execute {
                                    val reset = try {
                                        GamePhotoSession.cancelBeforeDispatch(this@CollectorService, saveRunId, attempt.id)
                                        true
                                    } catch (e: Exception) {
                                        CrashLog.record(this@CollectorService, "Undispatched native attempt reset failed", e)
                                        false
                                    }
                                    handler.post {
                                        note("Native save ended before long-press; journalReset=$reset")
                                    }
                                }
                            } catch (_: Exception) {
                                note("Undispatched native attempt reset unavailable; journal retained")
                            }
                        }
                    }

                    fun finishNative(result: NativeResult, reason: String? = null) {
                        if (ended) return
                        if (result == NativeResult.FAILED && reason != null) {
                            note("Native Save Photo failed: $reason")
                        }
                        if (result == NativeResult.UNTOUCHED && reason != null) {
                            note("Native Save Photo not attempted: $reason")
                        }
                        ended = true
                        dispatchGuard.close()
                        timeout?.let { handler.removeCallbacks(it) }
                        captureShield.release(transaction)
                        // The reader's normal failure handler pauses with its full name/step,
                        // AFTER this callback; do not forcibly pause before releasing shields.
                        if (currentRun()) handler.postDelayed({ if (currentRun()) then(result) }, 400L)
                    }

                    fun active(): Boolean {
                        if (ended) return false
                        if (!currentRun() || (!outerShieldReleased && !captureShield.contains(transaction))) {
                            finishNative(NativeResult.FAILED)
                            return false
                        }
                        return true
                    }

                    // Poll only the watchdog clock. Scheduling a timer never counts as progress.
                    // Slow OCR/Pictures work may take >15 seconds but has a bounded idle and
                    // absolute limit; if either expires, no long-press or Sure is retried.
                    fun watch() {
                        if (!active()) return
                        val expired = watchdog.expired()
                        if (expired != null) {
                            finishNative(NativeResult.FAILED, watchdog.explain(expired))
                            return
                        }
                        if (!outerShieldReleased && watchdog.elapsedMs > 8_000L) {
                            outerShieldReleased = true
                            captureShield.release(transaction)
                            say("Cờ: đang kiểm tra ảnh gốc; nút Dừng/Tiếp tục vẫn dùng được")
                        }
                        handler.postDelayed(timeout!!, 1_500L)
                    }
                    timeout = Runnable { watch() }
                    handler.postDelayed(timeout!!, 1_500L)

                    fun later(ms: Long, action: () -> Unit) {
                        handler.postDelayed({ if (active()) action() }, ms)
                    }

                    fun tapNative(x: Double, y: Double, done: (Boolean) -> Unit) {
                        if (active()) {
                            touchGame(tapAt(x, y), true) {
                                if (active()) {
                                    if (it) watchdog.advanced(NativeSaveWatchdog.Stage.SURE_PRESSED)
                                    done(it)
                                }
                            }
                        }
                    }

                    fun readPrompt(done: (Pair<List<GameScreens.Word>, NativeSaveEvidence.Scene>?) -> Unit) {
                        if (!active()) return
                        grab(anyApp = true) { image ->
                            if (!active()) {
                                image?.recycle()
                                return@grab
                            }
                            if (image == null) return@grab done(null)
                            var referenceUnchanged = false
                            var iconUnchanged = false
                            var titleRead: String? = null
                            try {
                                io.execute {
                                    val evidence = try {
                                        val words = GameText.words(image)
                                        val plain = GameScreens.plain(words.joinToString(" ") { it.text })
                                        val modal = ChessWiki.modal(image)
                                        referenceUnchanged = reference?.let {
                                            !ChessWiki.changed(it.detailSignature, ChessWiki.signature(image, true))
                                        } ?: false
                                        iconUnchanged = NativePhotoReceipt.sameIcon(
                                            reference?.iconSignature,
                                            NativePhotoReceipt.signature(image, x, y)
                                        )
                                        var detailVerified = false
                                        if (modal && !NativeSaveEvidence.hasPromptText(plain)) {
                                            val expected = item.substringBefore("-skill-")
                                            val title = ChessWiki.modalHeroTitle(words, if (preserveDetail) expected else null)
                                            titleRead = title
                                            detailVerified = title != null &&
                                                (
                                                    !preserveDetail ||
                                                        ChessWiki.sameHeroTitle(title, expected)
                                                    )
                                            if (preserveDetail && !detailVerified) {
                                                val precise = GameText.chessHeroTitle(image)
                                                val visibleTitle = precise ?: title
                                                titleRead = visibleTitle
                                                detailVerified = NativeSaveEvidence.preservedDetail(
                                                    expected,
                                                    visibleTitle,
                                                    reference?.detailSignature,
                                                    ChessWiki.signature(image, true)
                                                )
                                            }
                                        }
                                        words to NativeSaveEvidence.scene(plain, modal, detailVerified)
                                    } catch (e: Throwable) {
                                        CrashLog.record(this@CollectorService, "Không đọc được Save Photo", e)
                                        null
                                    } finally {
                                        image.recycle()
                                    }
                                    handler.post {
                                        if (active()) {
                                            watchdog.advanced(NativeSaveWatchdog.Stage.PROMPT_READ)
                                            lastScene = evidence?.second ?: NativeSaveEvidence.Scene.UNKNOWN
                                            lastReferenceUnchanged = referenceUnchanged
                                            lastIconUnchanged = iconUnchanged
                                            lastTitle = titleRead
                                            done(evidence)
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                image.recycle()
                                done(null)
                            }
                        }
                    }

                    fun deferReceipt(reason: String) {
                        val attempt = nativeAttempt ?: return finishNative(NativeResult.FAILED, reason)
                        // A durable pending file does not authorize navigation on an unknown screen.
                        readPrompt { evidence ->
                            if (evidence?.second != NativeSaveEvidence.Scene.DETAIL) {
                                finishNative(NativeResult.FAILED, "receipt unresolved; current detail not verified")
                                return@readPrompt
                            }
                            try {
                                io.execute {
                                    val deferred = try {
                                        if (GamePhotoSession.deferAttempt(this@CollectorService, saveRunId, attempt.id, reason, ::active)) {
                                            NativeResult.DEFERRED
                                        } else if (GamePhotoSession.reconcileAttempt(this@CollectorService, saveRunId, attempt.id).status ==
                                            GamePhotoSession.ReceiptStatus.RECEIPT
                                        ) {
                                            // Background reconciliation may have won the race after the last foreground read.
                                            NativeResult.SAVED
                                        } else {
                                            NativeResult.FAILED
                                        }
                                    } catch (e: Exception) {
                                        CrashLog.record(this@CollectorService, "Không giữ được ảnh chờ đối chiếu", e)
                                        NativeResult.FAILED
                                    }
                                    handler.post {
                                        if (!active()) return@post
                                        if (deferred == NativeResult.SAVED) {
                                            GamePhotoSync.request(this@CollectorService)
                                            finishNative(NativeResult.SAVED)
                                        } else if (deferred == NativeResult.DEFERRED) {
                                            GamePhotoSync.request(this@CollectorService)
                                            note(
                                                "Ảnh gốc chờ đối chiếu: $item; chưa tính là đã xác minh, không lưu lại; tiếp tục thu thập."
                                            )
                                            finishNative(NativeResult.DEFERRED)
                                        } else {
                                            finishNative(
                                                NativeResult.FAILED,
                                                "cannot durably defer native save; journal/storage needs attention"
                                            )
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                                finishNative(NativeResult.FAILED, "deferred receipt dispatch unavailable")
                            }
                        }
                    }

                    fun complete(result: NativeResult, reason: String? = null) {
                        val attempt = nativeAttempt
                        if (attempt == null) return finishNative(result, reason)
                        if (!active() || resolving) return
                        resolving = true
                        watchdog.advanced(NativeSaveWatchdog.Stage.INDEXING_PICTURES)

                        // Storage evidence is independent of OCR. Never repeat a gesture to obtain it.
                        var receiptReads = 0
                        NativeReceiptPolling.read<GamePhotoSession.ReceiptResult>(
                            now = SystemClock::uptimeMillis,
                            active = ::active,
                            later = ::later,
                            timeoutMs = 12_000L,
                            intervalMs = 1_500L,
                            maxReads = 3,
                            read = { done ->
                                try {
                                    io.execute {
                                        val receipt = GamePhotoSession.reconcileAttempt(this@CollectorService, saveRunId, attempt.id)
                                        handler.post {
                                            if (active()) {
                                                watchdog.advanced(NativeSaveWatchdog.Stage.INDEXING_PICTURES)
                                                receiptReads++
                                                done(receipt)
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    done(
                                        GamePhotoSession.ReceiptResult(
                                            GamePhotoSession.ReceiptStatus.UNCERTAIN,
                                            reason = "receipt dispatch failed: ${e.javaClass.simpleName}"
                                        )
                                    )
                                }
                            },
                            settled = {
                                it.status == GamePhotoSession.ReceiptStatus.RECEIPT ||
                                    result == NativeResult.ABSENT &&
                                    receiptReads >= 3 &&
                                    it.absenceSafe
                            },
                            then = { receipt ->
                                if (receipt?.status == GamePhotoSession.ReceiptStatus.RECEIPT) {
                                    GamePhotoSync.request(this@CollectorService)
                                    note("Đã xác minh ảnh gốc trong Pictures: " + item + "; không tải lại.")
                                    // A saved file does not authorize gestures on an unknown screen.
                                    readPrompt { evidence ->
                                        finishNative(
                                            if (evidence?.second ==
                                                NativeSaveEvidence.Scene.DETAIL
                                            ) {
                                                NativeResult.SAVED
                                            } else {
                                                NativeResult.FAILED
                                            },
                                            "image saved; current detail screen not verified"
                                        )
                                    }
                                } else if (result == NativeResult.ABSENT &&
                                    lastScene == NativeSaveEvidence.Scene.DETAIL &&
                                    receipt?.absenceSafe == true
                                ) {
                                    try {
                                        io.execute {
                                            val closed = try {
                                                GamePhotoSession.finishAttempt(this@CollectorService, saveRunId, attempt.id, false)
                                                true
                                            } catch (_: Exception) {
                                                false
                                            }
                                            handler.post {
                                                if (active()) finishNative(if (closed) result else NativeResult.FAILED, reason)
                                            }
                                        }
                                    } catch (_: Exception) {
                                        finishNative(NativeResult.FAILED, reason)
                                    }
                                } else {
                                    deferReceipt(
                                        listOfNotNull(reason, receipt?.reason ?: "no verified Pictures receipt").joinToString("; ")
                                    )
                                }
                            }
                        )
                    }

                    fun settledPrompt(
                        phase: String,
                        waitMs: Long,
                        ready: (Pair<List<GameScreens.Word>, NativeSaveEvidence.Scene>) -> Boolean,
                        done: (List<GameScreens.Word>, NativeSaveEvidence.Scene) -> Unit
                    ) {
                        NativeSaveReadiness.read(
                            earlyReady,
                            waitMs,
                            SystemClock::uptimeMillis,
                            ::active,
                            ::later,
                            ::readPrompt,
                            ready
                        ) { evidence ->
                            fun deliver(value: Pair<List<GameScreens.Word>, NativeSaveEvidence.Scene>?) {
                                if (value == null) {
                                    complete(NativeResult.FAILED, "$phase: screenshot/OCR unavailable")
                                } else {
                                    if (!ready(value)) note("Native Save Photo $phase: unresolved scene=${value.second}")
                                    done(value.first, value.second)
                                }
                            }
                            if (preserveDetail) {
                                NativeSaveReadiness.verify(evidence, ::active, ::later, ::readPrompt, ready, ::deliver)
                            } else {
                                deliver(evidence)
                            }
                        }
                    }

                    fun holdIcon() {
                        if (!active() || !dispatchGuard.dispatch()) return
                        watchdog.advanced(NativeSaveWatchdog.Stage.LONG_PRESS)
                        touchGame(hold, false) { pushed ->
                            if (!active()) return@touchGame
                            if (!pushed) return@touchGame complete(NativeResult.FAILED, "long-press rejected")
                            watchdog.advanced(NativeSaveWatchdog.Stage.PROMPT_READ)
                            settledPrompt("after long-press", 1000, {
                                ChessWiki.nativeConfirm(it.first) != null || preserveDetail && it.second == NativeSaveEvidence.Scene.DETAIL
                            }) { words, scene ->
                                val answer = ChessWiki.nativeConfirm(words)
                                val cancel = ChessWiki.nativeCancel(words)
                                if (answer == null) {
                                    when {
                                        cancel != null -> {
                                            note("Save Photo thiếu nút Sure: bấm CANCEL, không tải nhầm.")
                                            tapNative(cancel.first, cancel.second) { complete(NativeResult.FAILED) }
                                        }
                                        scene == NativeSaveEvidence.Scene.DETAIL && preserveDetail ->
                                            complete(NativeResult.ABSENT)
                                        scene == NativeSaveEvidence.Scene.DETAIL -> {
                                            // This portrait long-press opened a detail drawer instead of Save Photo.
                                            // Do not call it absent until the close is verified on a fresh page scan.
                                            tapNative(.902, .082) { closed ->
                                                if (!closed) {
                                                    complete(NativeResult.FAILED)
                                                } else {
                                                    later(timing.close) {
                                                        readPrompt { evidence ->
                                                            complete(
                                                                if (evidence?.second == NativeSaveEvidence.Scene.PAGE) {
                                                                    NativeResult.ABSENT
                                                                } else {
                                                                    NativeResult.FAILED
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        scene == NativeSaveEvidence.Scene.PAGE && !preserveDetail ->
                                            complete(NativeResult.ABSENT)
                                        else -> complete(NativeResult.FAILED, "after long-press: scene=$scene, no verified Sure")
                                    }
                                } else {
                                    fun confirmOnce(point: Pair<Double, Double> = answer) {
                                        tapNative(point.first, point.second) { pressed ->
                                            if (!pressed) return@tapNative complete(NativeResult.FAILED, "Sure tap rejected")
                                            watchdog.advanced(NativeSaveWatchdog.Stage.SURE_PRESSED)
                                            settledPrompt("after Sure", 1150, {
                                                it.second ==
                                                    if (preserveDetail) NativeSaveEvidence.Scene.DETAIL else NativeSaveEvidence.Scene.PAGE
                                            }) { confirmWords, afterSave ->
                                                if (afterSave == NativeSaveEvidence.Scene.PROMPT) {
                                                    val cancelPrompt = ChessWiki.nativeCancel(confirmWords)
                                                    if (cancelPrompt != null) {
                                                        note("Save Photo vẫn mở sau Sure; đóng CANCEL và bỏ qua.")
                                                        tapNative(cancelPrompt.first, cancelPrompt.second) { complete(NativeResult.FAILED) }
                                                    } else {
                                                        complete(NativeResult.FAILED)
                                                    }
                                                } else if (afterSave == NativeSaveEvidence.Scene.UNKNOWN ||
                                                    (preserveDetail && afterSave != NativeSaveEvidence.Scene.DETAIL)
                                                ) {
                                                    complete(
                                                        NativeResult.FAILED,
                                                        "after Sure: expected preserved detail=$preserveDetail, scene=$afterSave"
                                                    )
                                                } else {
                                                    try {
                                                        io.execute {
                                                            val marked = try {
                                                                val attempt = nativeAttempt
                                                                if (attempt == null) {
                                                                    GamePhotoSession.mark(
                                                                        this@CollectorService,
                                                                        saveRunId,
                                                                        group,
                                                                        item,
                                                                        aliases
                                                                    )
                                                                    GamePhotoSync.request(this@CollectorService)
                                                                }
                                                                // Skill success is committed by exact receipt reconciliation below.
                                                                true
                                                            } catch (e: Throwable) {
                                                                CrashLog.record(this@CollectorService, "Không ghi được ảnh gốc đã lưu", e)
                                                                false
                                                            }
                                                            handler.post {
                                                                if (active()) {
                                                                    watchdog.advanced(NativeSaveWatchdog.Stage.VERIFYING_GAME)
                                                                    complete(
                                                                        if (marked) NativeResult.SAVED else NativeResult.FAILED,
                                                                        if (marked) null else "save mark write failed"
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    } catch (e: Exception) {
                                                        complete(NativeResult.FAILED)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    val attempt = nativeAttempt
                                    if (attempt == null) {
                                        confirmOnce()
                                    } else {
                                        try {
                                            io.execute {
                                                val failure = try {
                                                    GamePhotoSession.confirmIntent(this@CollectorService, saveRunId, attempt.id)
                                                    null
                                                } catch (e: Exception) {
                                                    CrashLog.record(this@CollectorService, "Native confirmation journal failed", e)
                                                    e.javaClass.simpleName
                                                }
                                                handler.post {
                                                    if (active()) {
                                                        if (failure == null) {
                                                            readPrompt { fresh ->
                                                                val button = fresh?.first?.let(ChessWiki::nativeConfirm)
                                                                val cancelButton = fresh?.first?.let(ChessWiki::nativeCancel)
                                                                if (fresh?.second == NativeSaveEvidence.Scene.PROMPT &&
                                                                    button != null &&
                                                                    cancelButton != null
                                                                ) {
                                                                    confirmOnce(button)
                                                                } else {
                                                                    complete(
                                                                        NativeResult.FAILED,
                                                                        "Save Photo changed while preparing confirmation; no Sure tap dispatched"
                                                                    )
                                                                }
                                                            }
                                                        } else {
                                                            complete(NativeResult.FAILED, "confirmation journal write failed: $failure")
                                                        }
                                                    }
                                                }
                                            }
                                        } catch (e: Exception) {
                                            complete(NativeResult.FAILED, "confirmation journal dispatch failed: ${e.javaClass.simpleName}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (reconcileOnly) {
                        complete(NativeResult.FAILED, "resuming pending receipt; no new Save Photo gesture")
                    } else if (receiptEnabled) {
                        fun stableDetail(done: (Pair<List<GameScreens.Word>, NativeSaveEvidence.Scene>?) -> Unit) {
                            if (recovered) return readPrompt(done)
                            var stable = 0
                            var latest: Pair<List<GameScreens.Word>, NativeSaveEvidence.Scene>? = null
                            note("Waiting for stable loaded native icon before long-press")
                            NativeReceiptPolling.read<Boolean>(
                                now = SystemClock::uptimeMillis,
                                active = ::active,
                                later = ::later,
                                intervalMs = 750L,
                                maxReads = 40,
                                read = { completeRead ->
                                    readPrompt { evidence ->
                                        latest = evidence
                                        val ready = evidence?.second == NativeSaveEvidence.Scene.DETAIL &&
                                            lastReferenceUnchanged &&
                                            lastIconUnchanged
                                        stable = if (ready) stable + 1 else 0
                                        completeRead(stable >= 3)
                                    }
                                },
                                settled = { it }
                            ) { ready ->
                                if (ready == true) {
                                    done(latest)
                                } else {
                                    finishNative(
                                        NativeResult.UNTOUCHED,
                                        "native icon readiness timed out; no long-press dispatched " +
                                            "(scene=$lastScene, title=$lastTitle, detail=$lastReferenceUnchanged, icon=$lastIconUnchanged)"
                                    )
                                }
                            }
                        }
                        stableDetail readPrompt@{ evidence ->
                            if (evidence?.second == NativeSaveEvidence.Scene.DETAIL && (recovered || lastReferenceUnchanged)) {
                                if (recovered) {
                                    GamePhotoSync.request(this@CollectorService)
                                    finishNative(if (recoveredAbsent) NativeResult.ABSENT else NativeResult.SAVED)
                                } else {
                                    if (reference?.iconSignature.isNullOrBlank()) {
                                        finishNative(
                                            NativeResult.UNTOUCHED,
                                            "native icon signature unavailable; no Save Photo gesture dispatched"
                                        )
                                        return@readPrompt
                                    }
                                    val attempt = nativeAttempt
                                    try {
                                        io.execute {
                                            val armed = try {
                                                if (attempt !=
                                                    null
                                                ) {
                                                    GamePhotoSession.startAttempt(this@CollectorService, saveRunId, attempt.id)
                                                }
                                                true
                                            } catch (_: Exception) {
                                                false
                                            }
                                            handler.post {
                                                if (armed) dispatchGuard.armed()
                                                if (active()) {
                                                    if (armed) {
                                                        readPrompt { fresh ->
                                                            if (fresh?.second == NativeSaveEvidence.Scene.DETAIL &&
                                                                lastReferenceUnchanged &&
                                                                lastIconUnchanged
                                                            ) {
                                                                watchdog.advanced(NativeSaveWatchdog.Stage.LONG_PRESS)
                                                                holdIcon()
                                                            } else {
                                                                finishNative(
                                                                    NativeResult.UNTOUCHED,
                                                                    "native icon moved or changed after journal; no long-press dispatched"
                                                                )
                                                            }
                                                        }
                                                    } else {
                                                        finishNative(
                                                            NativeResult.UNTOUCHED,
                                                            "attempt journal write failed"
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } catch (_: Exception) {
                                        finishNative(NativeResult.UNTOUCHED, "attempt dispatch unavailable")
                                    }
                                }
                            } else {
                                // A recovered receipt came from an earlier gesture; only a fresh attempt is untouched.
                                finishNative(
                                    if (recovered) NativeResult.FAILED else NativeResult.UNTOUCHED,
                                    "before long-press: expected detail not verified (scene=${evidence?.second}, title=$lastTitle)"
                                )
                            }
                        }
                    } else {
                        holdIcon()
                    }
                }
                // importNew can hold GamePhotoSession's lock while copying Pictures. Never wait
                // for that lock on the UI thread, and keep Stop/Pause visible during this lookup.
                try {
                    io.execute {
                        val saved = try {
                            if (GamePhotoSession.hasMark(this@CollectorService, saveRunId, group, item, aliases)) {
                                true
                            } else if (receiptEnabled) {
                                val attempt = GamePhotoSession.prepareAttempt(
                                    this@CollectorService,
                                    saveRunId,
                                    group,
                                    item,
                                    aliases,
                                    reference?.iconSignature,
                                    reference?.operationKey
                                )
                                nativeAttempt = attempt
                                when (attempt.status) {
                                    GamePhotoSession.ReceiptStatus.NONE -> false
                                    GamePhotoSession.ReceiptStatus.RECEIPT -> if (attempt.matchesRequested) true else null
                                    GamePhotoSession.ReceiptStatus.UNCERTAIN, GamePhotoSession.ReceiptStatus.ABSENT,
                                    GamePhotoSession.ReceiptStatus.DEFERRED -> {
                                        val receipt = GamePhotoSession.reconcileAttempt(this@CollectorService, saveRunId, attempt.id)
                                        when {
                                            !attempt.matchesRequested -> null
                                            receipt.status == GamePhotoSession.ReceiptStatus.RECEIPT -> true
                                            receipt.status == GamePhotoSession.ReceiptStatus.ABSENT -> {
                                                recoveredAbsent = true
                                                true
                                            }
                                            else -> {
                                                pendingReceipt = true
                                                null
                                            }
                                        }
                                    }
                                }
                            } else {
                                false
                            }
                        } catch (
                            e: Exception
                        ) {
                            CrashLog.record(this@CollectorService, "Không đọc được tiến độ ảnh gốc", e)
                            null
                        }
                        handler.post {
                            if (!currentRun()) return@post
                            when (saved) {
                                true -> if (receiptEnabled) startNativeSave(recovered = true) else then(NativeResult.SAVED)
                                false -> startNativeSave()
                                null -> {
                                    if (pendingReceipt) {
                                        startNativeSave(reconcileOnly = true)
                                    } else {
                                        note("Lần lưu trước chưa xác minh được trong Pictures; không nhấn giữ lại để tránh ảnh trùng.")
                                        then(NativeResult.FAILED)
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    CrashLog.record(this@CollectorService, "Không đọc được tiến độ ảnh gốc", e)
                    if (currentRun()) then(NativeResult.FAILED)
                }
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun seen(id: String) = id in doneIds

            override fun finished(id: String) {
                val replaced = if (id.startsWith("hero-slot-v2:")) {
                    val prefix = id.substringBeforeLast(':') + ":"
                    doneIds.removeAll { it != id && it.startsWith(prefix) }
                } else {
                    false
                }
                if (!doneIds.add(id) && !replaced) return
                persistProgress()
            }

            override fun detailSignature(id: String): IntArray? = detailPages.optJSONArray(id)?.let { values ->
                IntArray(values.length()) { values.optInt(it) }
            }

            override fun finishDetail(id: String, signature: IntArray): Boolean {
                val old = detailPages.optJSONArray(id)
                val added = doneIds.add(id)
                detailPages.put(id, org.json.JSONArray(signature.toList()))
                if (persistProgress()) return true
                if (added) doneIds.remove(id)
                if (old == null) detailPages.remove(id) else detailPages.put(id, old)
                return false
            }

            override fun note(message: String) {
                if (alive()) this@CollectorService.note(message)
            }

            override fun say(message: String) {
                if (alive()) {
                    lastStatus = message
                    refreshPanel()
                }
            }

            override fun longPress(x: Double, y: Double, then: (Boolean) -> Unit) {
                // No Save Photo while teaching: nothing may reach Pictures.
                if (dryRun) return then(true)
                val b = screen()
                val point = Path().apply { moveTo((x * (b.width() - 1)).toFloat(), (y * (b.height() - 1)).toFloat()) }
                touchGame(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(point, 0, 850L)).build(), false, then)
            }

            override fun markNative(group: String, item: String) {
                if (dryRun) return
                val run = runId
                val at = System.currentTimeMillis()
                try {
                    chessMarks.execute {
                        try {
                            GamePhotoSession.mark(this@CollectorService, run, group, item, time = at)
                            GamePhotoSync.request(this@CollectorService)
                        } catch (e: Exception) {
                            CrashLog.record(this@CollectorService, "Không ghi được ảnh gốc đã lưu", e)
                        }
                    }
                } catch (e: Exception) {
                    CrashLog.record(this@CollectorService, "Không ghi được ảnh gốc đã lưu", e)
                }
            }

            override fun flush(then: () -> Unit) = afterSaves(then)
        }
        if (dryRun || options.nativeGroups.isEmpty()) {
            ChessWikiReader(screen, options, finish).start()
        } else {
            try {
                io.execute {
                    val baseline = try {
                        GamePhotoSession.begin(this@CollectorService, runId)
                    } catch (
                        e: Throwable
                    ) {
                        CrashLog.record(this@CollectorService, "Không đếm được ảnh Pictures trước lượt", e)
                        -1
                    }
                    handler.post {
                        if (!alive()) return@post
                        if (baseline < 0) {
                            finish(
                                ChessWikiReader.Outcome.Failed(
                                    "Không đọc được Pictures. Về app → Nhập file → Ảnh gốc trong Pictures, cấp quyền rồi thử lại."
                                )
                            )
                        } else {
                            note("Ảnh Pictures trước lượt: " + baseline + " · nhóm ảnh gốc: " + options.nativeGroups.joinToString(","))
                            ChessWikiReader(screen, options, finish).start()
                        }
                    }
                }
            } catch (e: Exception) {
                finish(ChessWikiReader.Outcome.Failed("Không khởi tạo được kiểm tra ảnh Pictures: " + e.message))
            }
        }
    }

    /** Mean size of the screenshots saved on this phone, which depends on its screen and the game's art; 1.5 MB before any. */
    private fun averageShot(): Long {
        val sizes = File(filesDir, "captures").walkTopDown().filter {
            it.isFile && it.extension == "png"
        }.take(300).map { it.length() }.toList()
        return if (sizes.size >= 5) sizes.average().toLong() else 1_500_000L
    }

    private fun savedPicker() {
        val entries = MacroStore.saved(this).mapNotNull { f ->
            try {
                Macro(f.readText())
            } catch (e: Exception) {
                null
            }
        }
        if (entries.isEmpty()) {
            status("Chưa có việc nào. Nhập file trong Cài đặt của app.")
            return
        }
        display(
            AlertDialog.Builder(themed()).setTitle("Macro đã nhập").setItems(
                entries.map {
                    it.name
                }.toTypedArray()
            ) { _, i -> selectMacro(entries[i].raw) }.setNegativeButton("Hủy", null).create()
        )
    }

    fun selectMacro(raw: String): Boolean {
        if (libraryBusy) {
            status("Đang lưu dữ liệu; vui lòng chờ")
            return false
        }
        if (isWorking) {
            status("Chờ thao tác hiện tại hoàn tất")
            return false
        }
        try {
            val m = Macro(raw)
            // The task of a run cut part way, chosen again from the list: that run goes on, it is not ended for a new
            // one. A Đề cử Pro run chosen again after the screen went off started over at its first hero.
            if (unfinished(m)) {
                MacroStore.current(this).writeText(raw)
                selectionCache = null
                status(
                    "Lượt ${MacroStore.title(m)} đang dở: bấm Tiếp tục để chạy tiếp từ chỗ đã dừng. " +
                        "Muốn làm lại từ đầu: Tùy chọn → Tạo lượt mới."
                )
                return true
            }
            val previous = macro
            if (runId.isNotBlank() && previous != null && index < previous.steps.length()) {
                stopped = true
                save()
            }
            reset()
            MacroStore.current(this).writeText(raw)
            selectionCache = null
            status(MacroStore.instruction(m))
            return true
        } catch (e: Exception) {
            status(e.message ?: "Không mở được tác vụ")
            return false
        }
    }

    private fun showOptions() {
        if (isWorking) {
            status("Tạm dừng trước khi mở tùy chọn")
            return
        }
        display(
            AlertDialog.Builder(themed()).setTitle("Tùy chọn")
                .setItems(arrayOf("Tạo lượt mới với tác vụ này", "Bỏ một thao tác…", "Cách dùng các nút", "Đóng bảng nổi")) { _, which ->
                    handler.post {
                        when (which) {
                            0 -> reset()
                            1 -> skipDialog()
                            2 -> display(
                                AlertDialog.Builder(themed()).setTitle("Điều khiển")
                                    .setMessage(
                                        "Tạm dừng: nghỉ ngay. Bước vào game hay lấy chiêu đang dở sẽ làm lại từ đầu bước đó khi Tiếp tục; thao tác ngắn khác chạy nốt rồi nghỉ.\n\nKết thúc: giữ ảnh và đóng lượt. Chọn Tạo lượt mới để chạy lại.\n\nDấu −: thu gọn bảng, tác vụ vẫn chạy. Chạm nút AOV để mở lại.\n\nBỏ một thao tác là tùy chọn nâng cao, không phải bỏ cả tướng."
                                    ).setPositiveButton("Đã hiểu", null).create()
                            )
                            3 -> {
                                pause("Đã đóng bảng")
                                hidePanel()
                            }
                        }
                    }
                }.setNegativeButton("Đóng", null).create()
        )
    }

    private fun skipDialog() {
        val m = macro
        if (isWorking || stopped || m == null || index >= m.steps.length()) {
            status("Chỉ dùng khi đang tạm dừng một lượt")
            return
        }
        display(
            AlertDialog.Builder(themed()).setTitle("Bỏ thao tác ${index + 1}?")
                .setMessage("Chỉ bỏ một lần chạm, chờ hoặc chụp. Dùng khi bạn đã thực hiện thao tác này bằng tay.")
                .setPositiveButton("Bỏ thao tác") { _, _ ->
                    if (!isWorking && !stopped) {
                        index++
                        save()
                        status("Đã bỏ thao tác. Bấm Tiếp tục.")
                    }
                }
                .setNegativeButton("Hủy", null).create()
        )
    }

    private fun hidePanel() {
        panelTrash.hide()
        calibrationEditor?.close()
        captureProgress.close()
        sideSheet?.close()
        activeDialog?.dismiss()
        panel?.let { detach(it) }
        panel = null
        panelUi = null
        bubble = null
        uiPrefs.edit().putBoolean("panel", false).apply()
    }

    private fun status(s: String) {
        lastStatus = s
        refreshPanel()
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    private fun ready(m: Macro): Boolean {
        val p = foreground()
        if (p != null && p != game) {
            pause("Hãy mở ${gameName()} trước (đang mở ${appName(p)})")
            return false
        }
        val landscape = screen().let { it.width() > it.height() }
        if (landscape != (m.orientation == "landscape")) {
            pause("Xoay ngang điện thoại để tiếp tục")
            return false
        }
        return true
    }

    private fun readMacro() = Macro(File(filesDir, "macro.json").readText())

    private var smartGameEntry = true

    /** Legacy per-macro false flags no longer bypass the common configured-account gate. */
    private fun gameEntryChecksAccount(m: Macro): Boolean = GameEntryPolicy.requiresAccount(m)

    fun start() = startWithAccount(null)

    private fun startWithAccount(pickedAccount: String?) {
        if (teaching) return status("Đang chỉnh từng bước: bấm Chạy bước / Tiếp hoặc Dừng")
        if (teachingEntry) return status("Đang vào sảnh để chỉnh từng bước; bấm Dừng nếu muốn hủy")
        if (calibrationTesting || gesturesInFlight > 0) return status("Đợi thao tác thử xong rồi chạy")
        calibrationEditor?.close()
        if (afterRunChat != null) {
            status("Đang gửi câu lệnh sau lượt trong ChatGPT")
            return
        }
        if (libraryBusy) {
            status("Đang lưu dữ liệu; vui lòng chờ")
            return
        }
        if (running || busy || manualBusy || activeDialog != null) return
        upgradeBuiltIn()
        try {
            val m = readMacro()
            GameVariant.refusal(variant, m.json.optString("collectionMode"), m.json.optBoolean("skins"))?.let {
                status(it)
                return
            }
            val same = prefs.getString("hash", "") == m.hash
            val at = if (same) prefs.getInt("step", 0) else 0
            val existing = same && !prefs.getString("run", "").isNullOrBlank()
            val checking = gameEntryChecksAccount(m)
            if (same && prefs.getBoolean("stopped", false)) {
                status("Lượt đã kết thúc. Bấm Tạo lượt mới.")
                return
            }
            if (at >= m.steps.length()) {
                status("Đã hoàn tất. Bấm Tạo lượt mới.")
                return
            }
            val pinned = if (existing) prefs.getString("accountId", null) ?: pickedAccount else pickedAccount
            var selectedUid: String? = null
            if (checking) {
                if (existing && pinned == null && at > 0) {
                    // A run from before the account was kept: a new one checks the right UID; the old photos stay.
                    Ui.overGame {
                        val body = Ui.stack(this)
                        body.addView(Ui.text(this, "Lượt cũ chưa ghi tài khoản. Tạo lượt mới để kiểm tra UID; ảnh cũ vẫn giữ.", 14f))
                        sheet.open(
                            SideSheet.Page(
                                "Lượt mới",
                                body,
                                "Tạo lượt mới",
                                onPrimary = {
                                    sideSheet?.close()
                                    reset()
                                    handler.post { start() }
                                }
                            )
                        )
                    }
                    return
                }
                if (pinned == null) {
                    chooseRunAccount()
                    return
                }
                if (pinned != Accounts.CURRENT && !variant.savedAccounts) {
                    status("Bản ${variant.label} chỉ chạy với tài khoản đang vào game. Bấm Dừng → Tạo lượt mới.")
                    return
                }
                if (pinned != Accounts.CURRENT) {
                    val account = Accounts.load(this, pinned)
                    if (account ==
                        null
                    ) {
                        status("Tài khoản của lượt đã bị xóa hoặc cần nhập lại mật khẩu. Vào Quản lý tài khoản để sửa.")
                        return
                    }
                    val oldUid = if (existing) prefs.getString("accountUid", null) else null
                    if (oldUid != null &&
                        oldUid != account.uid
                    ) {
                        status("UID tài khoản của lượt đã thay đổi. Bấm Dừng → Tạo lượt mới để chọn lại.")
                        return
                    }
                    selectedUid = account.uid
                }
            }
            macro = m
            stopped = prefs.getString("hash", "") == m.hash && prefs.getBoolean("stopped", false)
            if (stopped) {
                status("Lượt đã kết thúc. Bấm Tạo lượt mới.")
                return
            }
            if (prefs.getString("hash", "") ==
                m.hash
            ) {
                index = prefs.getInt("step", 0)
                runId = prefs.getString("run", "") ?: ""
                entryMs = prefs.getLong("entryMs", 0L)
            } else {
                index =
                    0
                runId = ""
            }
            if (index >= m.steps.length()) {
                status("Đã hoàn tất. Bấm Tạo lượt mới.")
                return
            }
            runAccountId = if (checking) pinned else null
            runAccountUid = selectedUid
            if (runId.isEmpty()) {
                val mode = m.json.optString("collectionMode", "custom")
                val prefix = StorageNames.runPrefix(mode, m.json.optString("heroName", ""))
                runId = "$prefix-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
                listRef = null
                listTotal = null
                // Kept times come only from runs that go through without a pause.
                entryMs = 0L
                prefs.edit().putBoolean("clean", true).putLong("entryMs", 0L).commit()
            }
            if (prefs.getString("hash", "") == m.hash) activeMs = prefs.getLong("activeMs", 0L) else activeMs = 0L
            setRunning(true)
            generation++
            save()
            // Each going of the run is a part the history can save on its own.
            if (!teaching && runId.isNotEmpty()) {
                try {
                    RunSessions.record(File(filesDir, "captures/$runId"), System.currentTimeMillis())
                } catch (e: Exception) {
                    CrashLog.record(this, "Không ghi được lần chạy vào run.json", e)
                }
            }
            note(
                (if (index == 0) "Bắt đầu lượt" else "Tiếp tục") + when (variant) {
                    GameVariant.OFFICIAL -> ""
                    GameVariant.TEST -> " · máy chủ thử nghiệm"
                    else -> " · " + variant.label
                }
            )
            smartGameEntry = uiPrefs.getBoolean("smartGameEntry", true)
            if (m.json.optString("collectionMode") == "event-invite") {
                // EventInviteRunner owns the entire UID-free logout/login lifecycle and
                // its own durable account cursor. The normal UID-based preflight must NOT run.
                handler.post { next(generation) }
            } else {
                preflight(generation)
            }
        } catch (e: Exception) {
            pause("Lỗi macro: ${e.message}")
        }
    }

    /** Shared start/resume lifecycle. No macro step runs until this gate succeeds. */
    private fun preflight(token: Int) {
        val m = macro ?: return
        val destination = GameEntryPolicy.destination(m, index)
        val beganAt = elapsed()
        busy = true
        entering = true
        var finished = false
        cancelStep = {
            finished = true
            busy = false
            entering = false
            captureShield.reset()
        }
        handler.postDelayed({
            if (!finished && token == generation && running) pause("Kiểm tra vào game quá thời gian; giữ nguyên tiến trình để thử lại.")
        }, GameEntry.LIMIT_MS + 30_000)
        enterGame(
            destination != GameEntryPolicy.Destination.LIST,
            { !finished && running && token == generation },
            preserveScreen = destination == GameEntryPolicy.Destination.CURRENT,
            resumeFromLobby = GameEntryPolicy.resumesFromLobby(m, index)
        ) { outcome ->
            if (finished || !running || token != generation) return@enterGame
            finished = true
            busy = false
            entering = false
            cancelStep = null
            captureShield.reset()
            when (outcome) {
                is GameEntry.Outcome.Failed -> pause(outcome.reason)
                is GameEntry.Outcome.Ready -> {
                    entryMs = if (index == 0) elapsed() else entryMs + (elapsed() - beganAt)
                    prefs.edit().putLong("entryMs", entryMs).apply()
                    if (index == 0 && prefs.getBoolean("clean", false)) {
                        RunTimes.record(uiPrefs, RunTimes.ENTRY, entryMs / 1000.0)
                    }
                    // Existing explicit enter steps are fulfilled by the common gate, exactly once.
                    if (index == 0 && m.steps.getJSONObject(0).optString("type") == "enter") index++
                    save()
                    handler.post { next(token) }
                }
            }
        }
    }

    fun reset() {
        if (teaching) return status("Đang chỉnh từng bước: Dừng trước khi tạo lượt mới")
        if (busy ||
            manualBusy
        ) {
            status("Chờ bước hiện tại xong")
            return
        }
        setRunning(false)
        activeMs = 0L
        listTotal = null
        generation++
        stopped =
            false
        index = 0
        runId = ""
        manualRunId = ""
        captureProgress.resetSession()
        runAccountId = null
        runAccountUid = null
        macro = null
        listRef =
            null
        prefs.edit().clear().commit()
        upgradeBuiltIn()
        status("Sẵn sàng lượt mới")
    }

    private fun exportCaptureHistory(entries: List<CaptureHistory.Entry>) {
        if (libraryBusy ||
            FileJob.running ||
            GamePhotoSync.busy ||
            afterRunChat != null
        ) {
            status("Đang xử lý dữ liệu; chờ xong rồi xuất ảnh")
            return
        }
        if (running) pause("Tạm dừng để xuất ảnh đã chọn")
        val token = generation

        fun open(attempt: Int) {
            if (token != generation || running) return
            if (busy || manualBusy || pendingSaves > 0) {
                if (attempt < 30) {
                    handler.postDelayed({ open(attempt + 1) }, 200)
                } else {
                    status("Thao tác chụp chưa xong; ảnh đã chọn được giữ lại")
                }
                return
            }
            try {
                val intent = CaptureActions.exportIntent(this, entries)
                hidePanel()
                startActivity(intent)
            } catch (e: Exception) {
                status(e.message ?: "Không xuất được ảnh đã chọn")
            }
        }
        open(0)
    }

    /**
     * A built-in macro selected before an app update keeps its old steps in macro.json. Regenerate it with the
     * same settings unless a run of it is still unfinished, so a new run always uses the current steps.
     */
    private fun upgradeBuiltIn() {
        if (!MacroStore.current(this).exists()) return // nothing selected yet on a fresh install
        try {
            val m = readMacro()
            val mode = m.json.optString("collectionMode")
            if (mode !in setOf("single", "all", "pick", "ranking", "board", "chess", "pro-builds", "items", "event-invite") ||
                m.json.optInt("builtinVersion", 1) == BuiltInMacros.VERSION
            ) {
                return
            }
            // A run begun keeps its steps, also one still at its first and only step (Đề cử Pro, Cờ, Chiến khu…):
            // new steps have a new hash, and the run would start over.
            if (unfinished(m)) return
            if (mode == "event-invite") {
                val stepData = m.steps.getJSONObject(0)
                val jsonKeys = stepData.getJSONArray("accountKeys")
                val keys = (0 until jsonKeys.length()).map { jsonKeys.getString(it) }
                MacroStore.current(this).writeText(
                    BuiltInMacros.eventInvite(keys, stepData.getString("codeFingerprint"), BuiltInMacros.eventRecipe(stepData))
                )
            } else if (mode == "pro-builds") {
                MacroStore.current(this).writeText(BuiltInMacros.proBuilds(combos = BuiltInMacros.proCombos(m.json)))
            } else if (mode == "chess") {
                MacroStore.current(this).writeText(BuiltInMacros.chess(BuiltInMacros.chessOptions(m.json)))
            } else if (mode == "items") {
                val options = BuiltInMacros.itemOptions(m.json)
                MacroStore.current(this).writeText(
                    BuiltInMacros.items(
                        m.json.optBoolean("openGame"),
                        m.json.optBoolean("checkAccount"),
                        m.json.optBoolean("traceEntry", true),
                        BuiltInMacros.itemTabs(m.json).map { ItemScreens.TABS[it].slug },
                        options.text,
                        options.details
                    )
                )
            } else if (mode ==
                "board"
            ) {
                MacroStore.current(this).writeText(
                    BuiltInMacros.board(
                        m.json.optBoolean("openGame"),
                        m.json.optBoolean("checkAccount"),
                        m.json.optBoolean("traceEntry", true),
                        m.json.optInt("heroCount", BuiltInMacros.ALL),
                        BuiltInMacros.boardWants(m.json),
                        BuiltInMacros.boardPlayers(m.json)
                    )
                )
            } else if (mode ==
                "pick"
            ) {
                MacroStore.current(this).writeText(
                    BuiltInMacros.named(
                        BuiltInMacros.heroNames(m.json),
                        fast = m.json.optBoolean("fast"),
                        detailOnly = m.json.optBoolean("detailOnly"),
                        directSkills = m.json.optBoolean("directSkills"),
                        openGame = m.json.optBoolean("openGame"),
                        checkAccount = m.json.optBoolean("checkAccount"),
                        traceEntry = m.json.optBoolean("traceEntry", true),
                        skins = m.json.optBoolean("skins")
                    )
                )
            } else if (mode ==
                "ranking"
            ) {
                MacroStore.current(this).writeText(
                    BuiltInMacros.ranking(
                        m.json.optBoolean("openGame"),
                        m.json.optBoolean("checkAccount"),
                        m.json.optBoolean("traceEntry", true),
                        BuiltInMacros.rankCombos(m.json).map {
                            it.slug
                        }
                    )
                )
            } else {
                MacroStore.current(this).writeText(
                    BuiltInMacros.create(
                        m.json.optString("heroName", ""), m.json.optInt("heroCount", 1),
                        mode == "all",
                        m.json.optBoolean(
                            "fast"
                        ),
                        m.json.optBoolean(
                            "detailOnly"
                        ),
                        m.json.optBoolean(
                            "directSkills"
                        ),
                        m.json.optBoolean("openGame"), m.json.optBoolean("checkAccount"), m.json.optBoolean("traceEntry", true),
                        skins = m.json.optBoolean("skins")
                    )
                )
            }
            selectionCache = null
        } catch (e: Exception) {
            CrashLog.record(this, "Không nâng cấp được macro", e)
        }
    }

    /**
     * Ends the step in progress at once when it can run for minutes: the way into the game and a hero's skills.
     * Other steps take a second or two and finish. A cut step starts over on Tiếp tục.
     */
    private var cancelStep: (() -> Unit)? = null

    private fun interrupt() {
        calibrationEditor?.close()
        if (teachingEntry) captureShield.reset()
        teachingEntry = false
        teachingEntryGeneration++
        clearGestureDebug()
        cancelStep?.invoke()
        cancelStep = null
    }

    private fun pause(s: String) {
        if (teaching) return endTeaching(s)
        val was = running
        val hadWork = running || busy
        interrupt()
        entering = false
        setRunning(false)
        if (was) prefs.edit().putBoolean("clean", false).apply()
        if (hadWork) save()
        if (was) note("Tạm dừng: $s")
        status(s)
    }

    /** A run to end: going, paused part way, not ended yet. */
    private fun canStop(): Boolean {
        if (teachingEntry || running || busy) return true
        val m = selected() ?: return false
        return prefs.getString("hash", "") == m.hash &&
            !prefs.getString("run", "").isNullOrEmpty() &&
            !prefs.getBoolean("stopped", false) &&
            prefs.getInt("step", 0) < m.steps.length()
    }

    /** The folder of the run in prefs when Dừng ended it before its end, so that it can go on. */
    private fun stoppedEarly(): File? {
        val m = selected() ?: return null
        val run = prefs.getString("run", "").orEmpty()
        if (run.isEmpty() || prefs.getString("hash", "") != m.hash || !prefs.getBoolean("stopped", false)) return null
        if (prefs.getInt("step", 0) >= m.steps.length()) return null
        return File(filesDir, "captures/$run").takeIf { reopenable(it) }
    }

    /** A run ended with Dừng before its end: go on with it where it stopped, or start over. */
    private fun askReopen(dir: File) = Ui.overGame {
        val body = Ui.stack(this)
        body.addView(Ui.text(this, "Lượt này đã dừng giữa chừng.", 14f, Ui.muted))
        body.addView(
            Ui.button(this, "Làm lại từ đầu") {
                sideSheet?.close()
                reset()
                status("Lượt mới sẵn sàng")
            }
        )
        captureProgress.close()
        sheet.open(
            SideSheet.Page(
                selected()?.let { MacroStore.title(it) } ?: dir.name,
                body,
                "Chạy tiếp",
                onPrimary = {
                    sideSheet?.close()
                    val why = reopen(dir)
                    if (why != null) status(why) else handler.post { start() }
                }
            )
        )
    }

    /** A run folder ended before its end (Dừng, or left for another task) that [reopen] can take up again. */
    fun reopenable(dir: File): Boolean = try {
        RunReopen.allowed(
            dir.name,
            JSONObject(File(dir, "run.json").readText()),
            File(dir, "macro.json").readText(),
            prefs.getString("run", ""),
            prefs.getBoolean("stopped", false)
        )
    } catch (_: Exception) {
        false
    }

    /**
     * Opens again a run ended before its end, from its folder: the macro it ran, its next step and its own progress
     * files (pro-progress.json, step-progress.json…) are all there, and Tiếp tục goes on where it was. Dừng asks
     * nothing, and one slip ended a Đề cử Pro of 57 heroes: Chạy then only offered a new run, from the first hero.
     * The run open now, if another, is ended as choosing another task ends it; its photos stay. Null when open again,
     * otherwise why not.
     */
    fun reopen(dir: File): String? {
        if (teaching || running || busy || manualBusy || libraryBusy) return "Chờ thao tác hiện tại hoàn tất"
        if (!reopenable(dir)) return "Lượt này đã xong hoặc không còn đủ tệp để chạy tiếp"
        val record = JSONObject(File(dir, "run.json").readText())
        val raw = File(dir, "macro.json").readText()
        val m = Macro(raw)
        val same = dir.name == prefs.getString("run", "")
        val current = macro
        if (!same && runId.isNotBlank() && current != null && index < current.steps.length() && !stopped) {
            stopped = true
            save()
        }
        val accountId = if (same) prefs.getString("accountId", null) else null
        val accountUid = if (same) prefs.getString("accountUid", null) else null
        generation++
        captureProgress.resetSession()
        listTotal = null
        listRef = null
        MacroStore.current(this).writeText(raw)
        selectionCache = null
        macro = m
        index = record.getInt("nextStep")
        runId = dir.name
        runAccountId = accountId
        runAccountUid = accountUid
        stopped = false
        activeMs = record.optLong("activeMs", 0L)
        prefs.edit().clear().putString("hash", m.hash).putInt("step", index).putString("run", runId)
            .putString("accountId", accountId).putString("accountUid", accountUid).putBoolean("stopped", false)
            .putBoolean("running", false).putLong("activeMs", activeMs).commit()
        note("Mở lại lượt đã kết thúc trước khi xong; chạy tiếp từ chỗ đã dừng")
        save()
        refreshPanel()
        return null
    }

    private fun stop() {
        if (teaching) return endTeaching("Đã dừng chỉnh từng bước; các điểm đã lưu được giữ lại")
        calibrationEditor?.close()
        if (teachingEntry) {
            interrupt()
            captureShield.reset()
            status("Đã hủy vào sảnh; lượt vẫn tạm dừng")
            return
        }
        if (!canStop()) {
            status("Chưa có lượt nào đang chạy hay tạm dừng để dừng")
            return
        }
        interrupt()
        setRunning(false)
        stopped = true
        prefs.edit().putBoolean("clean", false).apply()
        save()
        note("Kết thúc lượt")
        status("Đã kết thúc lượt · ảnh đã được giữ lại. Lỡ tay: bấm Tạo lượt mới → Chạy tiếp lượt này")
    }

    private fun save() {
        if (teaching) return
        val m = macro ?: return
        prefs.edit().putString("hash", m.hash).putInt("step", index).putString("run", runId).putString("accountId", runAccountId)
            .putString(
                "accountUid",
                runAccountUid
            ).putBoolean("stopped", stopped).putBoolean("running", running).putLong("activeMs", elapsed()).commit()
        if (runId.isNotEmpty()) {
            try {
                val dir = File(filesDir, "captures/$runId")
                dir.mkdirs()
                if (!File(dir, "macro.json").exists()) File(dir, "macro.json").writeText(m.raw)
                val metadata = File(dir, "run.json")
                val record = try {
                    JSONObject(metadata.readText())
                } catch (_: Exception) {
                    JSONObject()
                }
                if (!record.has("createdAt")) record.put("createdAt", System.currentTimeMillis())
                metadata.writeText(
                    record.put(
                        "collectionMode",
                        m.json.optString("collectionMode", "custom")
                    ).put("heroName", m.json.optString("heroName", "")).put("skins", m.json.optBoolean("skins")).put("game", game).put(
                        "state",
                        if (stopped) {
                            "stopped"
                        } else if (index >=
                            m.steps.length()
                        ) {
                            "completed"
                        } else if (running) {
                            "running"
                        } else {
                            "paused"
                        }
                    ).put(
                        "macro",
                        m.name
                    ).put(
                        "hash",
                        m.hash
                    ).put(
                        "nextStep",
                        index
                    ).put("totalSteps", m.steps.length()).put("updatedAt", System.currentTimeMillis()).put("activeMs", elapsed())
                        // Taps that landed on the hidden panel and had to be resent; non-zero confirms the v0.3.1 failure mode on this device.
                        .put("panelTapRetries", record.optInt("panelTapRetries", 0) + unsavedRetries).toString(2)
                )
                unsavedRetries = 0
            } catch (e: Exception) {
                CrashLog.record(this, "Không ghi được run.json", e)
            }
        }
    }

    private fun next(token: Int, away: Int = 0) {
        val m = macro ?: return
        if (!running || token != generation) return
        if (index >=
            m.steps.length()
        ) {
            if (teaching) return endTeaching("Đã đi hết macro; các thao tác đã lưu sẽ dùng cho lần chạy sau")
            afterSaves {
                if (token == generation &&
                    running
                ) {
                    setRunning(false)
                    save()
                    note("Hoàn tất · ${clock(elapsed())}")
                    recordTimes(m, m.json.optInt("heroCount", 1))
                    status(
                        if (m.json.optString("collectionMode") == "event-invite") {
                            progress(m)
                        } else {
                            "Đã chụp xong · ${photosTaken(m)} ảnh · ${clock(elapsed())}"
                        }
                    )
                    AfterRun.finished(this, runId)
                }
            }
            return
        }
        val front = foreground()
        val opening = entryStep(m, index) || m.json.optString("collectionMode") == "event-invite"
        if (!opening && front != null && front != game) {
            // A notification or game booster can hold focus for a moment; only stop when another app stays in front.
            if (away < 3) {
                handler.postDelayed({ next(token, away + 1) }, 700)
                return
            }
            pause("Liên Quân không còn ở phía trước (đang mở ${appName(front)})")
            return
        }
        if (!opening && !ready(m)) return
        lastStatus = progress(m)
        refreshPanel()
        failure = null
        val s = m.steps.getJSONObject(index)
        busy = true
        var finished = false

        fun done(ok: Boolean, reason: String? = null) {
            if (finished || token != generation) return
            finished = true
            busy = false
            entering = false
            cancelStep = null
            captureShield.reset()
            if (!ok) {
                pause(reason ?: failure ?: "Không thực hiện được thao tác ${index + 1}. Kiểm tra màn hình rồi tiếp tục.")
                return
            }
            index++
            save()
            // Next step at once: taps are followed by their own wait steps, and taps and screenshots hide the panel themselves.
            if (running) {
                handler.post { next(token) }
            } else {
                status(if (stopped) "Đã kết thúc lượt · ảnh được giữ lại" else "Đã tạm dừng · bấm Tiếp tục khi sẵn sàng")
            }
        }

        fun listEnded(collected: Int) {
            if (teaching) return endTeaching("Đã đi hết danh sách; giữ các thao tác đã lưu")
            if (finished || token != generation) return
            finished = true
            busy = false
            cancelStep = null
            captureShield.reset()
            index = m.steps.length()
            setRunning(false)
            save()
            note("Hết danh sách · $collected tướng · ${clock(elapsed())}")
            recordTimes(m, collected)
            status("Đã hết danh sách · lấy xong $collected tướng · ${clock(elapsed())}")
            val completedRun = runId
            afterSaves { AfterRun.finished(this, completedRun) }
        }
        try {
            val type = s.getString("type")
            // A step that never reports back must not leave the controller stuck on "Đang xử lý".
            val limit = when (type) {
                "wait" -> s.getLong("ms") + 5000
                "screenshot" -> 30000L
                "swipe" -> s.optLong("ms", 500) + 10000
                "pick" -> 300000L
                "find" -> 900_000L
                "enter" ->
                    GameEntry.LIMIT_MS +
                        30000
                "skills" -> 300000L
                // About seven seconds a skin; heroes with thirty skins and more.
                "skins" -> 900_000L
                "ranking" -> 2_700_000L
                "board" -> 43_200_000L
                "chess" -> 43_200_000L
                // Some 120 items, ten seconds or more each with their windows.
                "items" -> 14_400_000L
                "pro-builds" -> 43_200_000L
                "event-invite" -> 43_200_000L
                else -> 10000L
            }
            val beganAt = SystemClock.elapsedRealtime()
            val beganWaiting = teachingWaitTotal()

            fun checkTimeout() {
                if (finished || token != generation) return
                val paused = if (teaching) teachingWaitTotal() - beganWaiting else 0L
                val remaining = limit - (SystemClock.elapsedRealtime() - beganAt - paused)
                if (remaining <= 0) {
                    done(false, "Bước ${index + 1} ($type) quá ${limit / 1000} giây không xong. Kiểm tra màn hình rồi tiếp tục.")
                } else {
                    handler.postDelayed({ checkTimeout() }, remaining.coerceAtLeast(1000L))
                }
            }
            handler.postDelayed({ checkTimeout() }, limit)
            // Its callbacks see the step finished and stop; a tap already sent still lands.
            if (type in
                setOf("enter", "skills", "skins", "ranking", "board", "chess", "pro-builds", "items", "event-invite", "find")
            ) {
                cancelStep =
                    {
                        if (!finished) {
                            finished = true
                            busy = false
                            entering = false
                            captureShield.reset()
                            note("Ngắt bước ${index + 1} ($type) giữa chừng")
                        }
                    }
            }
            when (type) {
                "wait" -> handler.postDelayed({ done(true) }, s.getLong("ms"))
                "back" -> if (teaching) {
                    done(false, "Bước Back hệ thống không có tọa độ để chỉnh; chế độ chỉnh đã dừng an toàn")
                } else {
                    done(performGlobalAction(GLOBAL_ACTION_BACK))
                }
                "enter" -> {
                    entering = true
                    enterGame(s.optString("to") == "lobby", { !finished && token == generation }, calibrationOnly = teaching) { outcome ->
                        if (finished || token != generation) return@enterGame
                        when (outcome) {
                            is GameEntry.Outcome.Ready -> {
                                entryMs = elapsed()
                                if (!teaching) prefs.edit().putLong("entryMs", entryMs).apply()
                                if (!teaching &&
                                    prefs.getBoolean("clean", false)
                                ) {
                                    RunTimes.record(uiPrefs, RunTimes.ENTRY, entryMs / 1000.0)
                                }
                                done(true)
                            }
                            is GameEntry.Outcome.Failed -> done(false, outcome.reason)
                        }
                    }
                }
                // A failed screenshot is retried once; Android sometimes refuses one right after a tap.
                "screenshot" -> {
                    val name = "%04d-%s".format(index + 1, s.getString("name"))
                    capture(name, runId) { ok ->
                        if (ok) {
                            done(true)
                        } else {
                            handler.postDelayed({
                                if (!finished &&
                                    token == generation
                                ) {
                                    capture(name, runId) { done(it) }
                                }
                            }, 1000)
                        }
                    }
                }
                "event-invite" -> {
                    eventInvite(s, { !finished && running && token == generation }) { error ->
                        if (finished || token != generation) return@eventInvite
                        done(error == null, error)
                    }
                }
                "board" -> {
                    entering = true
                    board(s, { !finished && token == generation }) { outcome ->
                        if (finished || token != generation) return@board
                        when (outcome) {
                            is BoardReader.Outcome.Done -> {
                                note("Chiến khu: ${outcome.heroes} tướng")
                                done(true)
                            }
                            is BoardReader.Outcome.Failed -> done(false, outcome.reason)
                        }
                    }
                }
                "pro-builds" -> {
                    // Every hero: the hero count is no longer a choice, also for macros saved with one.
                    proBuilds(JSONObject(s.toString()).put("heroes", BuiltInMacros.ALL), { !finished && token == generation }) { reason ->
                        if (finished || token != generation) return@proBuilds
                        done(reason == null, reason)
                    }
                }
                "chess" -> {
                    entering = true
                    chess({ !finished && token == generation }) { outcome ->
                        if (finished || token != generation) return@chess
                        when (outcome) {
                            is ChessWikiReader.Outcome.Done -> {
                                note(
                                    "Bách khoa Cờ Liên Quân: " + outcome.pages + " ảnh, " + outcome.items + " mục chi tiết"
                                )
                                val completedRun = runId
                                GamePhotoSync.request(this@CollectorService)
                                io.execute {
                                    val summary = try {
                                        GamePhotoSession.nativeReviewSummary(this@CollectorService, completedRun).description
                                    } catch (_: Exception) {
                                        "Chưa đọc được tổng kết ảnh gốc; kiểm tra Pictures trước khi xóa ảnh."
                                    }
                                    handler.post {
                                        if (finished || token != generation) return@post
                                        if (summary.isNotBlank()) note(summary)
                                        done(true)
                                    }
                                }
                            }
                            is ChessWikiReader.Outcome.Failed -> done(false, outcome.reason)
                        }
                    }
                }
                // The web pages of Cộng đồng may belong to another app than the game.
                "ranking" -> {
                    entering = true
                    ranking(s, { !finished && token == generation }) { outcome ->
                        if (finished || token != generation) return@ranking
                        when (outcome) {
                            is RankingReader.Outcome.Done -> {
                                note("Thống kê tướng: ${outcome.pages} ảnh")
                                done(true)
                            }
                            is RankingReader.Outcome.Failed -> done(false, outcome.reason)
                        }
                    }
                }
                "skills" -> skills(s, { !finished && token == generation }) { outcome ->
                    if (finished || token != generation) return@skills
                    when (outcome) {
                        is SkillReader.Outcome.Done -> {
                            note("Chiêu ${s.getString("prefix")}: ${outcome.summary}")
                            done(true)
                        }
                        is SkillReader.Outcome.Failed -> done(false, outcome.reason)
                    }
                }
                "items" -> items(s, { !finished && token == generation }) { outcome ->
                    if (finished || token != generation) return@items
                    when (outcome) {
                        is ItemReader.Outcome.Done -> {
                            note("Trang bị: ${outcome.summary}")
                            done(true)
                        }
                        is ItemReader.Outcome.Failed -> done(false, outcome.reason)
                    }
                }
                "skins" -> skins(s, { !finished && token == generation }) { outcome ->
                    if (finished || token != generation) return@skins
                    when (outcome) {
                        is SkinReader.Outcome.Done -> {
                            note("Trang phục ${outcome.hero ?: s.getString("prefix")}: ${outcome.summary}")
                            done(true)
                        }
                        is SkinReader.Outcome.Failed -> done(false, outcome.reason)
                    }
                }
                "pick" -> {
                    val card = s.getInt("index")
                    pick(card, "%04d".format(index + 1), { !finished && token == generation }) { outcome ->
                        if (finished || token != generation) return@pick
                        when (outcome) {
                            is ListNavigator.Outcome.Tapped -> opened({ !finished && token == generation }) { done(true) }
                            is ListNavigator.Outcome.End -> listEnded(card)
                            is ListNavigator.Outcome.Missing -> done(false, "Không chạm được ô tướng ${card + 1}")
                            is ListNavigator.Outcome.Failed -> done(false, outcome.reason)
                        }
                    }
                }
                // A hero by name: where it was last seen, its name on the card checked, else looked for down the list.
                "find" -> find(s, { !finished && token == generation }) { outcome ->
                    if (finished || token != generation) return@find
                    when (outcome) {
                        is ListNavigator.Outcome.Tapped -> opened({ !finished && token == generation }) { done(true) }
                        is ListNavigator.Outcome.Failed -> done(false, outcome.reason)
                        else -> {
                            // A pass down the list says itself which hero it did not find.
                            if (!s.optBoolean(
                                    "sweep"
                                )
                            ) {
                                note("Không tìm thấy tướng ${s.getString("name")} trong danh sách; bỏ qua tướng này")
                            }
                            index = s.getInt("skipTo") - 1
                            done(true)
                        }
                    }
                }
                else -> {
                    val bounds = screen()
                    val p = Path().apply {
                        moveTo((s.getDouble("x") * (bounds.width() - 1)).toFloat(), (s.getDouble("y") * (bounds.height() - 1)).toFloat())
                    }
                    val swipe = type == "swipe"
                    if (swipe) {
                        p.lineTo(
                            (s.getDouble("toX") * (bounds.width() - 1)).toFloat(),
                            (s.getDouble("toY") * (bounds.height() - 1)).toFloat()
                        )
                    }
                    val gesture = GestureDescription.Builder().addStroke(
                        GestureDescription.StrokeDescription(p, 0, if (swipe) s.optLong("ms", 500) else TAP_MS)
                    ).build()
                    val actionId = s.optString("calibrationId")
                    if (actionId in setOf("hero.v1.overview", "hero.v1.attributes.open", "hero.v1.attributes.tab", "hero.v1.back") &&
                        m.json.optInt("builtinVersion") >= 7 &&
                        !swipe
                    ) {
                        val defaults = CalibrationCatalog.steps(m.json).firstOrNull { it.action.id == actionId }?.action
                        val alive = { !finished && token == generation }
                        val after = { ok: Boolean ->
                            when {
                                !ok || teaching -> done(ok)
                                // A tap on empty space can land on the hero's model and show him alone: back to the page then.
                                actionId == "hero.v1.overview" -> heroShown(m, alive) { done(true) }
                                // A busy phone draws the menu and the attributes late, or drops the tap: looked for, tapped again.
                                actionId == "hero.v1.attributes.open" -> heroMenuShown(alive) { done(true) }
                                actionId == "hero.v1.attributes.tab" -> heroAttributesShown(alive) { done(true) }
                                else -> done(true)
                            }
                        }
                        val touch = {
                            if (defaults != null) calibratedTouch(defaults) { after(it) } else touchGame(gesture, true) { after(it) }
                        }
                        // The tap that closes what lies over the page is left out when nothing does: it could only hit the hero.
                        if (actionId == "hero.v1.overview" && !teaching) {
                            heroLook(alive) { page -> if (page?.clean == true) done(true) else touch() }
                        } else {
                            touch()
                        }
                    } else {
                        calibratedTouch(
                            CalibrationAction(
                                "macro.v1.${m.hash.take(64)}.$index",
                                "Macro · thao tác ${index + 1}",
                                if (swipe) {
                                    listOf(
                                        CalibrationPoint(s.getDouble("x"), s.getDouble("y")),
                                        CalibrationPoint(s.getDouble("toX"), s.getDouble("toY"))
                                    )
                                } else {
                                    listOf(CalibrationPoint(s.getDouble("x"), s.getDouble("y")))
                                },
                                durationMs = if (swipe) s.optLong("ms", 500) else TAP_MS
                            )
                        ) { done(it) }
                    }
                }
            }
        } catch (
            e: Exception
        ) {
            CrashLog.record(this, "Lỗi bước ${index + 1}", e)
            finished = true
            busy = false
            cancelStep = null
            captureShield.reset()
            pause("Lỗi: ${e.message}")
        }
    }

    /**
     * Sends a gesture to the game with the panel out of the way. If the touch still lands on the
     * panel (its window update has not reached input yet) or Android cancels a tap, it is resent.
     * Gestures after the first continue its stroke, as in a drag that holds still before lifting.
     */
    internal fun touchGame(gesture: GestureDescription, tap: Boolean, result: (Boolean) -> Unit) = touchGame(listOf(gesture), tap, result)

    internal fun touchGame(gestures: List<GestureDescription>, tap: Boolean, result: (Boolean) -> Unit) =
        touchGameTarget(gestures, tap, null, null, result)

    private fun touchGameTarget(
        gestures: List<GestureDescription>,
        tap: Boolean,
        target: GameScreens.Word?,
        label: String?,
        result: (Boolean) -> Unit,
        onSession: ((Long) -> Unit)? = null,
        action: CalibrationAction? = null,
        retryAllowed: Boolean = true,
        verifyFinal: ((List<CalibrationPoint>, (Boolean) -> Unit) -> Unit)? = null,
        onFailure: ((GestureFailure) -> Unit)? = null
    ) {
        if (teaching && !teachingEntry && !teachingDispatch) {
            if (action == null) {
                endTeaching("Thao tác chưa có định danh an toàn để chỉnh; đã dừng trước khi chạm game")
                return
            }
            previewTeaching(
                action,
                result,
                targetBounds = if (action.id.startsWith("pro.v1.")) target else null,
                verifyFinal = verifyFinal,
                onFailure = onFailure
            )
            return
        }
        if (calibrationEditor != null && !calibrationTesting) {
            onFailure?.invoke(GestureFailure("editor-open"))
            return result(false)
        }
        val debugSession = debugGeneration
        val allowRetries = retryAllowed && !calibrationTesting && !teaching
        val session = captureShield.acquire()
        onSession?.invoke(session)
        var finished = false
        val done = { ok: Boolean ->
            if (!finished) {
                finished = true
                if (!ok) gestureDebug?.clear()
                captureShield.release(session)
                result(ok)
            }
        }

        var acceptedParts = 0
        var attempts = 0

        fun refuse(reason: String, detail: String = "") {
            if (!finished && running) note(GestureFailureText.note(label, reason, attempts))
            onFailure?.invoke(GestureFailure(reason, acceptedParts, detail))
            done(false)
        }

        fun ready(): Boolean {
            val reason = when {
                current !== this -> "service-changed"
                !captureShield.contains(session) -> "shield-session-ended"
                !allowRetries && !calibrationGameAllowed(gestures) -> calibrationSafetyReason
                else -> null
            }
            if (reason != null) {
                refuse(reason, if (reason == calibrationSafetyReason) calibrationSafetyDiagnostic else "")
                return false
            }
            return true
        }

        fun send(attempt: Int) {
            attempts = attempt + 1
            if (!ready()) return
            swallowed = false
            if (debugSession == debugGeneration) gestureDebug?.show(gestures, tap, target, label)

            fun part(i: Int) {
                if (!ready()) return
                var flightEnded = false
                gesturesInFlight++

                fun endFlight() {
                    if (!flightEnded) {
                        flightEnded = true
                        gesturesInFlight--
                        if (gesturesInFlight == 0 && !running && calibrationEditor == null) refreshPanel()
                    }
                }
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) {
                        endFlight()
                        if (!captureShield.contains(session)) {
                            refuse("shield-session-ended")
                            return
                        }
                        if (i > 0 || !swallowed) {
                            if (i + 1 < gestures.size) part(i + 1) else done(true)
                            return
                        }
                        swallowedTaps++
                        if (busy) unsavedRetries++
                        if (allowRetries &&
                            attempt <
                            GESTURE_RETRIES
                        ) {
                            handler.postDelayed({ send(attempt + 1) }, SHIELD_MS)
                        } else {
                            failure =
                                "Cú chạm rơi vào bảng nổi; kéo bảng sang chỗ khác rồi tiếp tục"
                            refuse("overlay-intercepted")
                        }
                    }

                    // A cancelled swipe may have scrolled part way, so only taps are repeated.
                    override fun onCancelled(g: GestureDescription?) {
                        endFlight()
                        if (!captureShield.contains(session)) {
                            refuse("shield-session-ended")
                            return
                        }
                        if (allowRetries &&
                            tap &&
                            attempt < GESTURE_RETRIES
                        ) {
                            handler.postDelayed({ send(attempt + 1) }, SHIELD_MS)
                        } else {
                            failure =
                                "Android hủy thao tác chạm (có thể do chạm tay vào màn hình)"
                            refuse("android-cancelled")
                        }
                    }
                }
                var dispatchException = false
                val sent = try {
                    dispatchGesture(gestures[i], callback, handler)
                } catch (
                    e: Exception
                ) {
                    dispatchException = true
                    CrashLog.record(this, "Không gửi được thao tác chạm", e)
                    false
                }
                if (!sent) {
                    endFlight()
                    failure = "Android không nhận thao tác chạm"
                    refuse(if (dispatchException) "android-exception" else "android-rejected")
                } else {
                    acceptedParts++
                }
            }
            part(0)
        }

        // Nothing is sent yet: a window of the phone's own that will leave only delays the touch. One at the bottom
        // of the screen for a moment refused a scroll at once, and the user's Pro run stood paused for the night.
        fun begin(waited: Long) {
            if (!allowRetries &&
                !finished &&
                captureShield.contains(session) &&
                waited < WINDOW_WAIT_MS &&
                !calibrationGameAllowed(gestures) &&
                WindowForegroundSafety.passing(calibrationSafetyReason)
            ) {
                if (waited == 0L && running) {
                    note("Có cửa sổ khác của máy che đường chạm; chờ nó ẩn rồi mới chạm, tối đa ${WINDOW_WAIT_MS / 1000} giây")
                }
                handler.postDelayed({ begin(waited + WINDOW_WAIT_STEP_MS) }, WINDOW_WAIT_STEP_MS)
            } else {
                send(0)
            }
        }
        if (teaching || calibrationTesting) {
            handler.postDelayed({ send(0) }, SHIELD_MS)
        } else {
            whenClear { clear -> if (clear) handler.postDelayed({ begin(0) }, SHIELD_MS) else refuse("notification-covering") }
        }
    }

    private fun screen() = gameWindowMetrics().bounds

    private fun tapAt(x: Double, y: Double): GestureDescription {
        val b = screen()
        return GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(
                Path().apply {
                    moveTo(
                        (x * (b.width() - 1)).toFloat(),
                        (
                            y *
                                (b.height() - 1)
                            ).toFloat()
                    )
                },
                0,
                TAP_MS
            )
        ).build()
    }

    /** A drag between two screen fractions; with [holdMs] the finger rests at the end so the list does not keep sliding. */
    private fun drag(x: Double, from: Double, to: Double, moveMs: Long, holdMs: Long): List<GestureDescription> {
        val b = screen()
        val px = (x * (b.width() - 1)).toFloat()
        val y0 = (from * (b.height() - 1)).toFloat()
        val y1 = (to * (b.height() - 1)).toFloat()
        val move = GestureDescription.StrokeDescription(
            Path().apply {
                moveTo(px, y0)
                lineTo(px, y1)
            },
            0,
            moveMs,
            holdMs > 0
        )
        if (holdMs <= 0) return listOf(GestureDescription.Builder().addStroke(move).build())
        val hold = move.continueStroke(Path().apply { moveTo(px, y1) }, 0, holdMs, false)
        return listOf(GestureDescription.Builder().addStroke(move).build(), GestureDescription.Builder().addStroke(hold).build())
    }

    /** A drag between two points given as screen fractions, in any direction; with [holdMs] the finger rests at the end. */
    private fun stroke(x: Double, y: Double, toX: Double, toY: Double, moveMs: Long, holdMs: Long): List<GestureDescription> {
        val b = screen()
        val x0 = (x * (b.width() - 1)).toFloat()
        val y0 = (y * (b.height() - 1)).toFloat()
        val x1 = (toX * (b.width() - 1)).toFloat()
        val y1 = (toY * (b.height() - 1)).toFloat()
        val move = GestureDescription.StrokeDescription(
            Path().apply {
                moveTo(x0, y0)
                lineTo(x1, y1)
            },
            0,
            moveMs,
            holdMs > 0
        )
        if (holdMs <= 0) return listOf(GestureDescription.Builder().addStroke(move).build())
        val hold = move.continueStroke(Path().apply { moveTo(x1, y1) }, 0, holdMs, false)
        return listOf(GestureDescription.Builder().addStroke(move).build(), GestureDescription.Builder().addStroke(hold).build())
    }

    private var listRef: FloatArray? = null

    /**
     * Finds the hero named in step [s] on the All-heroes list and taps it ([HeroFinder]): first the place it was
     * last seen ([HeroIndex]), its name read on the card; else down the list from the top, two rows a screen,
     * reading every card's name. The names read are kept in the index for the next time.
     */
    private fun find(s: JSONObject, alive: () -> Boolean, finish: (ListNavigator.Outcome) -> Unit) {
        if (s.optBoolean("sweep")) return sweep(s, alive, finish)
        val name = s.getString("name")
        val stamp = "%04d".format(index + 1)
        val asked = s.optInt("hint", -1)
        val hint = HeroIndex.find(HeroIndex.load(filesDir), name).minByOrNull { kotlin.math.abs(it.index - asked) }?.index ?: asked
        // Where the run's previous pick left the list: a hero never seen on it is looked for from there.
        val near = try {
            val saved = JSONObject(File(filesDir, "captures/$runId/list.json").readText())
            if (teaching || !saved.optBoolean("synced")) -1 else HeroSearch.middle(saved.optDouble("offset", 0.0))
        } catch (_: Exception) {
            -1
        }
        HeroSearch(
            name,
            hint,
            { card, approve, then -> pick(card, stamp, alive, approve, finish = then) },
            seen = { cards -> if (!teaching) io.execute { HeroIndex.seen(filesDir, cards.map { it.first to it.second.text }) } },
            note = { note(it) },
            near = near
        ) { outcome, card ->
            if (!teaching && outcome is ListNavigator.Outcome.Tapped && card != null) io.execute { HeroIndex.record(filesDir, card, name) }
            finish(outcome)
        }.start()
    }

    /** The run's pass down the list for heroes by name ([HeroSweep]); a dry run keeps its own, in memory only. */
    private var sweepState: Pair<String, HeroSweep.State>? = null

    private fun sweepFile(run: String) = File(filesDir, "captures/$run/sweep.json")

    private fun sweepState(): HeroSweep.State {
        sweepState?.takeIf { it.first == runId }?.let { return it.second }
        val state = try {
            if (teaching) HeroSweep.State() else HeroSweep.State.parse(sweepFile(runId).readText())
        } catch (_: Exception) {
            HeroSweep.State()
        }
        sweepState = runId to state
        return state
    }

    /** The hero a block of a pass down the list took, as asked; null when it took none or the run has no pass. */
    private fun sweptName(run: String, key: String): String? = try {
        HeroSweep.State.parse(sweepFile(run).readText()).picked[key]
    } catch (_: Exception) {
        null
    }

    /**
     * A block of heroes by name: the next of them met going down the list, read screen by screen ([HeroSweep]). What
     * the pass has read and taken is written to sweep.json before the step goes on, so a run continued later keeps
     * each block's hero and goes on from where the pass was.
     */
    private fun sweep(s: JSONObject, alive: () -> Boolean, finish: (ListNavigator.Outcome) -> Unit) {
        val stamp = "%04d".format(index + 1)
        val run = runId
        val state = sweepState()
        val known = if (teaching) emptyList() else HeroIndex.load(filesDir)
        HeroSweep(
            state,
            BuiltInMacros.heroNames(macro?.json ?: JSONObject()),
            s.getString("key"),
            total = { listTotal ?: 0 },
            saved = { name -> HeroIndex.find(known, name).firstOrNull()?.index ?: -1 },
            pick = { card, approve, watch, then -> pick(card, stamp, alive, approve, watch, then) },
            seen = { cards -> if (!teaching) io.execute { HeroIndex.seen(filesDir, cards.map { it.first to it.second.text }) } },
            note = { note(it) }
        ) { outcome ->
            if (!teaching && run == runId) {
                try {
                    sweepFile(run).apply { parentFile?.mkdirs() }.writeText(state.json().toString())
                } catch (e: Exception) {
                    CrashLog.record(this, "Không ghi được sweep.json", e)
                }
            }
            finish(outcome)
        }.start()
    }

    /** Runs a [ListNavigator] for card [card] against the real screen; its state survives in list.json. */

    /**
     * A hero just tapped on the list: for its pages, [heroSettled]; for its skins nothing, as the skin step looks for
     * the page itself and the skill row it would wait for is not on the "Tr.phục" tab.
     */
    private fun opened(alive: () -> Boolean, then: () -> Unit) =
        if (macro?.json?.optBoolean("skins") == true) then() else heroSettled(alive, then = then)

    /**
     * A hero just opened from the list: waits until its page is ready before the fixed steps (overview, attributes,
     * skills) tap and photograph it: on "Chi tiết", nothing over it, its skill row read the same on two looks. A new
     * hero's page can open with an animation playing full screen, every control hidden but the back arrow, as a skin's
     * does once chosen ([HeroView.Page.intro]); seen on two looks in a row, one touch at the top middle brings the page
     * back. A touch that landed on the model and shows the hero alone is undone with the back arrow. Taps sent before
     * the page is ready are lost or land on the hero: on the user's run of 17/12 the attributes of Hayate, Lữ Bố, Murad
     * and Nakroth never opened, and the taps meant to close them showed the hero alone. Gives up after
     * [HERO_SETTLE_LOOKS] looks of a page not yet still, and goes on, with a line in the log.
     */
    private fun heroSettled(
        alive: () -> Boolean,
        looks: Int = 0,
        previous: SkillRow.Row? = null,
        intro: Boolean = false,
        introTaps: Int = 0,
        then: () -> Unit
    ) {
        if (!alive()) return
        if (teaching) return then()
        heroLook(alive) { page ->
            if (page == null) return@heroLook then()
            val row = page.skills
            // The looks at the opening animation are bounded by its touches, not counted with the others.
            val again = { delay: Long, counted: Boolean, seen: Boolean, taps: Int ->
                handler.postDelayed({ heroSettled(alive, if (counted) looks + 1 else looks, row, seen, taps, then) }, delay)
            }
            when {
                page.alone && looks < HERO_SETTLE_LOOKS -> {
                    note("Đang ở chế độ chụp ảnh tướng (chạm trúng tướng); bấm quay lại về trang tướng")
                    calibratedTouch(heroAction("hero.v1.back")) { ok -> if (ok) again(1200, true, false, introTaps) else then() }
                }
                // Seen once: looked at again before the touch, as the page's controls may only be fading in.
                page.intro && !intro && introTaps < HERO_INTRO_TAPS -> again(600, false, true, introTaps)
                page.intro && introTaps < HERO_INTRO_TAPS -> {
                    note("Trang tướng: hoạt cảnh mở đầu đang chiếu toàn màn; chạm để hiện lại giao diện")
                    touchGame(tapAt(SkinScreens.VIDEO_TAP_X, SkinScreens.VIDEO_TAP_Y), true) { ok ->
                        if (ok) again(1200, false, false, introTaps + 1) else then()
                    }
                }
                // Not [HeroView.Page.veiled]: a hero not owned may show other buttons there than the ones dimmed by a panel.
                page.tab == SkinScreens.Tab.DETAILS &&
                    !page.menu &&
                    row.centres != null &&
                    previous?.centres != null &&
                    row.sameAs(previous) -> then()
                looks >= HERO_SETTLE_LOOKS -> {
                    note("Trang tướng tải lâu (máy đang chậm?); vẫn chụp tiếp")
                    then()
                }
                else -> again(600, true, false, introTaps)
            }
        }
    }

    /** The hero page in front, read from a screenshot ([HeroView.read]); null when none could be taken or read. */
    private fun heroLook(alive: () -> Boolean, then: (HeroView.Page?) -> Unit) {
        grab { b ->
            if (!alive()) {
                b?.recycle()
                return@grab
            }
            if (b == null) return@grab then(null)
            io.execute {
                val page = try {
                    HeroView.read(b.width, b.height) { y, line -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                } catch (e: Throwable) {
                    CrashLog.record(this, "Không đọc được trang tướng", e)
                    null
                } finally {
                    b.recycle()
                }
                handler.post { if (alive()) then(page) }
            }
        }
    }

    /** A tap of the hero page, where the user placed it ([CalibrationCatalog]) or at its default place. */
    private fun heroAction(id: String): CalibrationAction =
        macro?.let { m -> CalibrationCatalog.steps(m.json).firstOrNull { it.action.id == id }?.action }
            ?: when (id) {
                "hero.v1.attributes.open" -> CalibrationAction(id, "Tướng: mở thuộc tính", listOf(CalibrationPoint(.095, .89)))
                "hero.v1.attributes.tab" -> CalibrationAction(id, "Tướng: bảng thuộc tính", listOf(CalibrationPoint(.125, .765)))
                "hero.v1.overview" -> CalibrationAction(id, "Tướng: tổng quan", listOf(CalibrationPoint(.60, .82)))
                else -> CalibrationAction("hero.v1.back", "Tướng: quay lại", listOf(CalibrationPoint(HeroGrid.BACK_X, HeroGrid.BACK_Y)))
            }

    /**
     * After the tap on the "Chi tiết" button: its menu ("Đặc biệt", "Thuộc tính") shown, looked for a few times as a
     * busy phone may draw it late; if it never comes, the button is tapped once more.
     */
    private fun heroMenuShown(alive: () -> Boolean, looks: Int = 0, taps: Int = 0, then: () -> Unit) {
        handler.postDelayed({
            if (!alive()) return@postDelayed
            heroLook(alive) { page ->
                when {
                    page == null || page.menu || page.veiled || page.alone -> then()
                    looks < HERO_PANEL_LOOKS -> heroMenuShown(alive, looks + 1, taps, then)
                    taps < 1 -> {
                        note("Menu Chi tiết của tướng chưa mở; bấm lại nút Chi tiết")
                        calibratedTouch(heroAction("hero.v1.attributes.open")) { ok ->
                            if (ok) heroMenuShown(alive, 0, taps + 1, then) else then()
                        }
                    }
                    else -> then()
                }
            }
        }, 500L)
    }

    /**
     * After the tap on "Thuộc tính": the attributes over the page, told by the page's buttons at the bottom right
     * going dim ([HeroView.Page.veiled]). Looked for a few times; then "Thuộc tính" is tapped again while the menu
     * shows, or the "Chi tiết" button and "Thuộc tính" when the menu has gone, at most [HERO_PANEL_TAPS] times. The
     * attributes photo is taken anyway after that, with a line in the log.
     */
    private fun heroAttributesShown(alive: () -> Boolean, looks: Int = 0, taps: Int = 0, then: () -> Unit) {
        handler.postDelayed({
            if (!alive()) return@postDelayed
            heroLook(alive) { page ->
                val retry = { heroAttributesShown(alive, 0, taps + 1, then) }
                when {
                    page == null || page.veiled -> then()
                    looks < HERO_PANEL_LOOKS -> heroAttributesShown(alive, looks + 1, taps, then)
                    taps >= HERO_PANEL_TAPS -> {
                        note("Không mở được bảng thuộc tính của tướng sau $taps lần bấm lại; vẫn chụp tiếp")
                        then()
                    }
                    page.alone -> {
                        note("Đang ở chế độ chụp ảnh tướng (chạm trúng tướng); bấm quay lại rồi mở lại bảng thuộc tính")
                        calibratedTouch(heroAction("hero.v1.back")) { ok ->
                            if (ok) heroAttributesShown(alive, HERO_PANEL_LOOKS, taps + 1, then) else then()
                        }
                    }
                    page.menu -> {
                        note("Bảng thuộc tính của tướng chưa mở; bấm lại Thuộc tính")
                        calibratedTouch(heroAction("hero.v1.attributes.tab")) { ok -> if (ok) retry() else then() }
                    }
                    else -> {
                        note("Menu Chi tiết đã đóng mà bảng thuộc tính chưa mở; bấm lại nút Chi tiết rồi Thuộc tính")
                        calibratedTouch(heroAction("hero.v1.attributes.open")) { ok ->
                            if (!ok) return@calibratedTouch then()
                            heroMenuShown(alive, 0, 1) {
                                calibratedTouch(heroAction("hero.v1.attributes.tab")) { tapped -> if (tapped) retry() else then() }
                            }
                        }
                    }
                }
            }
        }, if (looks == 0) 700L else 600L)
    }

    private fun pick(
        card: Int,
        stamp: String,
        alive: () -> Boolean,
        approve: ListNavigator.Approve? = null,
        watch: ListNavigator.Watch? = null,
        finish: (ListNavigator.Outcome) -> Unit
    ) {
        val dryRun = teaching
        val adapterRun = runId
        val file = File(filesDir, "captures/$runId/list.json")
        val saved = try {
            if (teaching) JSONObject() else JSONObject(file.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        val state = ListNavigator.State(
            saved.optDouble("offset", 0.0),
            saved.optInt("page", 1),
            saved.optBoolean("synced", false),
            saved.optDouble("step", 1.0),
            listRef
        )
        if (listTotal == null) listTotal = saved.optInt("total", 0).takeIf { it > 0 }
        val screen = object : ListNavigator.Screen {
            override fun calibratedBack(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override fun calibratedDrag(action: CalibrationAction, d: Double, fling: Boolean, then: (Boolean) -> Unit) =
                calibratedTouch(action, then)

            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override val alive get() = alive()

            // A 2 MB PNG of every page passed was written on the io thread, where the next measurement waits behind it.
            override val keepsPassedPages = false

            // Heroes by name are anywhere on the list: one near the top is reached from the top.
            override val flicksToTop = true

            override fun look(then: (ListNavigator.Shot?) -> Unit) {
                grab { b ->
                    if (b == null) return@grab then(null)
                    try {
                        io.execute {
                            val p = try {
                                if (HeroGrid.isGrid(b)) HeroGrid.profile(b) else FloatArray(0)
                            } catch (e: Throwable) {
                                null
                            }
                            val arrow = p?.isEmpty() == true &&
                                try {
                                    HeroGrid.hasBackArrow(b)
                                } catch (e: Throwable) {
                                    false
                                }
                            val total = if (listTotal == null && p?.isNotEmpty() == true) HeroNames.readListTotal(b) else null
                            handler.post {
                                if (!alive()) {
                                    b.recycle()
                                    return@post
                                }
                                if (total !=
                                    null
                                ) {
                                    listTotal = total
                                    if (!dryRun && alive()) uiPrefs.edit().putInt("heroTotal", total).apply()
                                }
                                if (p ==
                                    null
                                ) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : ListNavigator.Shot {
                                        override val profile: FloatArray = p
                                        override val height = b.height
                                        override val backArrow = arrow

                                        override fun hasCard(x: Double, y: Double) = HeroGrid.hasCard(b, x, y)

                                        override fun done(keep: String?) {
                                            if (keep != null) readerStore(b, adapterRun, dryRun, alive, "$stamp-$keep") {} else b.recycle()
                                        }

                                        override fun words(then: (List<GameScreens.Word>) -> Unit) {
                                            try {
                                                io.execute {
                                                    val w = try {
                                                        GameText.words(b)
                                                    } catch (
                                                        e: Throwable
                                                    ) {
                                                        emptyList()
                                                    }
                                                    handler.post { then(w) }
                                                }
                                            } catch (e: Exception) {
                                                then(emptyList())
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun drag(d: Double, fling: Boolean, then: (Boolean) -> Unit) {
                val from = if (d > 0) .88 else .22
                val to = from - d - (if (d > 0) .02 else -.02)
                touchGame(drag(.70, from, to.coerceIn(.02, .98), if (fling) 160 else 700, if (fling) 0 else 450), false, then)
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun back(then: (Boolean) -> Unit) {
                touchGame(tapAt(HeroGrid.BACK_X, HeroGrid.BACK_Y), true, then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }
        }
        ListNavigator(card, state, screen, approve, watch) { outcome ->
            if (!alive()) return@ListNavigator
            listRef = state.ref
            try {
                if (!dryRun) {
                    file.parentFile?.mkdirs()
                    file.writeText(
                        JSONObject().put(
                            "offset",
                            state.offset
                        ).put("page", state.page).put("synced", state.synced).put("step", state.step).put(
                            "total",
                            listTotal ?: 0
                        ).toString()
                    )
                }
            } catch (e: Exception) {
                CrashLog.record(this, "Không ghi được list.json", e)
            }
            finish(outcome)
        }.start()
    }

    /**
     * After a tap on the hero page's empty space ([HeroView]): a hero whose model stands there (Thane, 10/11) is shown
     * alone, his page's controls hidden, and every photo after it shows him alone. The back arrow brings the page back.
     */
    private fun heroShown(m: Macro, alive: () -> Boolean, tries: Int = 0, then: () -> Unit) {
        handler.postDelayed({
            if (!alive()) return@postDelayed
            grab { b ->
                if (!alive()) {
                    b?.recycle()
                    return@grab
                }
                if (b == null) return@grab then()
                io.execute {
                    val alone = try {
                        HeroView.alone(b.width, b.height) { y, line -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                    } catch (e: Throwable) {
                        false
                    }
                    b.recycle()
                    handler.post {
                        if (!alive()) return@post
                        if (!alone || tries >= 2) return@post then()
                        note("Chạm trúng tướng nên game mở chế độ chụp ảnh tướng; bấm quay lại về trang tướng")
                        val back = CalibrationCatalog.steps(m.json).firstOrNull { it.action.id == "hero.v1.back" }?.action
                            ?: CalibrationAction(
                                "hero.v1.back",
                                "Tướng: quay lại",
                                listOf(CalibrationPoint(HeroGrid.BACK_X, HeroGrid.BACK_Y))
                            )
                        calibratedTouch(back) { ok -> if (ok) heroShown(m, alive, tries + 1, then) else then() }
                    }
                }
            }
        }, if (tries == 0) 600L else 1200L)
    }

    /**
     * Runs a [SkillReader] on the hero page in front. Its photos share the step's number and follow it with their
     * order, as 0012-03-hero-001-skill-2-detail, so a hero's folder lists them as they were taken.
     */
    private fun skills(s: JSONObject, alive: () -> Boolean, finish: (SkillReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        var order = 0
        val key = "$runId/$stamp"

        fun photo(n: String) = "$stamp-%02d-$n".format(++order)
        val screen = object : SkillReader.Screen {
            override val alive get() = alive()

            override fun look(then: (SkillReader.Look?) -> Unit) {
                grab { b ->
                    if (b == null) return@grab then(null)
                    try {
                        io.execute {
                            val read = try {
                                SkillRow.read(b.width, b.height) { y, line -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                            } catch (
                                e: Throwable
                            ) {
                                CrashLog.record(this@CollectorService, "Không đọc được hàng chiêu", e)
                                null
                            }
                            val text = try {
                                SkillDescription.read(b.width, b.height) { y, line -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được khung mô tả chiêu", e)
                                null
                            }
                            val heroAlone = read?.centres == null &&
                                try {
                                    HeroView.alone(b.width, b.height) { y, line -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                                } catch (e: Throwable) {
                                    false
                                }
                            handler.post {
                                if (read == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : SkillReader.Look {
                                        override val row: SkillRow.Row = read
                                        override val description = text
                                        override val alone = heroAlone

                                        override fun done(keep: String?) {
                                            if (keep !=
                                                null
                                            ) {
                                                readerStore(b, adapterRun, dryRun, alive, photo("${s.getString("prefix")}-$keep")) {}
                                            } else {
                                                b.recycle()
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun shot(name: String, then: (Boolean) -> Unit) {
                capture(photo(name), runId, done = then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun firstForm(row: SkillRow.Row) {
                if (alive()) skillForm = key to row
            }
        }
        val known = skillForm?.takeIf { it.first == key }?.second
        SkillReader(
            s.getString("prefix"),
            SkillReader.Options(s.optBoolean("detailOnly"), s.optBoolean("directSkills"), s.optBoolean("fast")),
            screen,
            known,
            finish
        ).start()
    }

    /** The hero name read on a skin tab, by run and block (run/hero-001), for its folder ([photoDirectory]). */
    private val skinHeroNames = HashMap<String, String>()

    /**
     * Runs a [SkinReader] on the hero page in front: one photo per skin, as 0012-hero-001-trang-phuc-03, and what was
     * read of each (name, effect lines) in the run's trang-phuc.json under the block, for the photos' review later.
     */
    private fun skins(s: JSONObject, alive: () -> Boolean, finish: (SkinReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        val prefix = s.getString("prefix")
        val record = if (dryRun) null else StepProgress(File(filesDir, "captures/$adapterRun/trang-phuc.json"))
        val done = org.json.JSONArray()
        var heroName: String? = null

        fun write() {
            val data = JSONObject().put("step", stamp).put("hero", heroName ?: JSONObject.NULL).put("skins", done)
            io.execute { record?.write(prefix, data) }
        }
        val screen = object : SkinReader.Screen {
            override val alive get() = alive()

            override fun look(text: SkinReader.Text, then: (SkinReader.Look?) -> Unit) {
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    note("Không đủ dung lượng trống để chụp")
                    return then(null)
                }
                grab(fast = text == SkinReader.Text.NONE) { b ->
                    if (b == null) return@grab then(null)
                    try {
                        io.execute {
                            val read = try {
                                val rows = { y: Int, line: IntArray -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                                // A page gone but the back arrow: a skin animation playing full screen.
                                val page = SkinScreens.read(b.width, b.height, rows) { HeroGrid.hasBackArrow(b.width, b.height, rows) }
                                val words = if (text == SkinReader.Text.PAGE) GameText.skinWords(b) else emptyList()
                                // Read even when the list's edges do not show: its lines then tell it (SkinScreens.listed).
                                val effects = if (text == SkinReader.Text.LIST) GameText.skinEffects(b) else emptyList()
                                Triple(page, words, effects)
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn trang phục", e)
                                null
                            }
                            handler.post {
                                if (read == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : SkinReader.Look {
                                        override val page = read.first
                                        override val words = read.second
                                        override val effects = read.third
                                        private var consumed = false

                                        override fun done(keep: String?) {
                                            if (consumed) return
                                            consumed = true
                                            if (keep !=
                                                null
                                            ) {
                                                readerStore(b, adapterRun, dryRun, alive, "$stamp-$prefix-$keep") {}
                                            } else {
                                                b.recycle()
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun drag(x: Double, from: Double, to: Double, fling: Boolean, then: (Boolean) -> Unit) {
                // A slow drag that rests before lifting moves the box by the drag and no more.
                touchGame(this@CollectorService.drag(x, from, to, if (fling) 160 else 600, if (fling) 0 else 350), false, then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun hero(name: String) {
                if (!alive()) return
                heroName = name
                skinHeroNames["$adapterRun/$prefix"] = name
            }

            override fun skin(skin: SkinReader.Skin) {
                if (!alive()) return
                done.put(
                    JSONObject().put("number", skin.number).put("name", skin.name).put("strip", skin.strip)
                        .put("effects", org.json.JSONArray(skin.effects)).put(
                            "photo",
                            skin.photo?.let { "$stamp-$prefix-$it" } ?: JSONObject.NULL
                        )
                )
                write()
            }
        }
        SkinReader(prefix, screen, finish).start()
    }

    /**
     * Runs an [ItemReader] from the lobby, Chuẩn bị or the shop: every item of the step's tabs, as 0002-cong-01,
     * 0002-cong-01-mo-ta-2, 0002-cong-01-chi-tiet…, and what was read of each (name, lines, the middle item it was
     * taken with) in the run's trang-bi.json under the step. Tabs already complete in this run are passed by.
     */
    private fun items(s: JSONObject, alive: () -> Boolean, finish: (ItemReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        val record = if (dryRun) null else StepProgress(File(filesDir, "captures/$adapterRun/trang-bi.json"))
        val stored = record?.read(stamp)?.optJSONObject("tabs")
        val tabsData = JSONObject()
        ItemScreens.TABS.forEach { t -> stored?.optJSONObject(t.slug)?.let { tabsData.put(t.slug, it) } }
        val wanted = BuiltInMacros.itemTabs(s)
        val left = wanted.filterNot { tabsData.optJSONObject(ItemScreens.TABS[it].slug)?.optBoolean("complete") == true }
        if (left.size < wanted.size) note("Trang bị: tiếp tục, đã xong ${wanted.size - left.size}/${wanted.size} tab")
        if (left.isEmpty()) return finish(ItemReader.Outcome.Done(0, 0))

        fun write() {
            val data = JSONObject().put("step", stamp).put("tabs", tabsData)
            io.execute {
                if (record?.write(stamp, data) == false) handler.post { note("Không ghi được trang-bi.json; ảnh vẫn được lưu") }
            }
        }
        val screen = object : ItemReader.Screen {
            override val alive get() = alive()

            override fun look(text: ItemReader.Text, then: (ItemReader.Look?) -> Unit) {
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    note("Không đủ dung lượng trống để chụp")
                    return then(null)
                }
                grab(fast = text == ItemReader.Text.NONE) { b ->
                    if (b == null) return@grab then(null)
                    try {
                        io.execute {
                            val read = try {
                                val rows = { y: Int, line: IntArray -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                                val page = ItemScreens.read(b.width, b.height, rows)
                                val words = if (text == ItemReader.Text.PAGE) GameText.itemWords(b) else emptyList()
                                page to words
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn trang bị", e)
                                null
                            }
                            handler.post {
                                if (read == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : ItemReader.Look {
                                        override val page = read.first
                                        override val words = read.second
                                        private var consumed = false

                                        override fun done(keep: String?) {
                                            if (consumed) return
                                            consumed = true
                                            if (keep != null) readerStore(b, adapterRun, dryRun, alive, "$stamp-$keep") {} else b.recycle()
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun drag(x: Double, y: Double, toX: Double, toY: Double, fling: Boolean, then: (Boolean) -> Unit) {
                // A slow drag that rests before lifting moves the list by the drag and no more.
                touchGame(stroke(x, y, toX, toY, if (fling) 160 else 600, if (fling) 0 else 350), false, then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun item(item: ItemReader.Item) {
                if (!alive()) return
                val slug = ItemScreens.TABS[item.tab].slug
                // A tab cut part way starts again from its top: its first item begins a new list.
                val tab = tabsData.optJSONObject(slug)?.takeIf { item.number > 1 }
                    ?: JSONObject().put("complete", false).put("items", org.json.JSONArray()).also { tabsData.put(slug, it) }
                tab.getJSONArray("items").put(
                    JSONObject().put("number", item.number).put("column", item.column + 1)
                        .put("middle", item.middle ?: JSONObject.NULL).put("name", item.name)
                        .put("lines", org.json.JSONArray(item.lines))
                        .put("photos", org.json.JSONArray(item.photos.map { "$stamp-$it" }))
                )
                write()
            }

            override fun tabDone(tab: Int) {
                if (!alive()) return
                val slug = ItemScreens.TABS[tab].slug
                val data = tabsData.optJSONObject(slug) ?: JSONObject().put("items", org.json.JSONArray()).also { tabsData.put(slug, it) }
                data.put("complete", true)
                write()
            }
        }
        ItemReader(left, BuiltInMacros.itemOptions(s), screen, finish).start()
    }

    /**
     * Runs a [RankingReader]: from the lobby to the hero statistics, photographing both tables for each kind of
     * match. The words of each screen come from its accessibility tree (the web pages have one) and from ML Kit.
     */
    private fun ranking(s: JSONObject, alive: () -> Boolean, finish: (RankingReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        val rankingSteps =
            macro?.steps?.let { steps -> (0 until steps.length()).count { steps.getJSONObject(it).optString("type") == "ranking" } } ?: 0
        val key = "$runId/$stamp"
        // In memory while the app runs; from the run's folder after the phone was turned off.
        val saved = if (dryRun) null else StepProgress(File(filesDir, "captures/$adapterRun/${StepProgress.NAME}"))
        val done = rankingDone?.takeIf { it.first == key }?.second
            ?: StepProgress.strings(saved?.read("ranking-$stamp"), "tables").also { rankingDone = key to it }
        if (done.isNotEmpty()) note("Thống kê: tiếp tục, đã xong ${done.size} bảng")
        val screen = object : RankingReader.Screen {
            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override fun calibratedDrag(action: CalibrationAction, d: Double, fling: Boolean, then: (Boolean) -> Unit) =
                calibratedTouch(action, then)

            override val alive get() = alive()

            override fun look(words: Boolean, then: (RankingReader.Look?) -> Unit) {
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    note("Không đủ dung lượng trống để chụp")
                    return then(null)
                }
                // Looks without words follow one another while the table comes to rest: at Android's own pace.
                grab(anyApp = true, fast = !words) { b ->
                    if (b == null) return@grab then(null)
                    val nodes = if (words) screenWords(visibleOnly = true) else emptyList()
                    try {
                        io.execute {
                            var rowsOfTable = FloatArray(0)
                            val read = try {
                                val rows = { y: Int, line: IntArray -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                                val lobby = words && GameScreens.read(b.width, b.height, rows).kind == GameScreens.Kind.LOBBY
                                rowsOfTable = RankScreens.profile(b.width, b.height, rows)
                                Triple(
                                    if (words) GameText.rankingWords(b, nodes) else nodes,
                                    lobby,
                                    RankScreens.signature(b.width, b.height, rows)
                                )
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn hình thống kê", e)
                                null
                            }
                            handler.post {
                                if (read == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : RankingReader.Look {
                                        override val words = read.first
                                        override val lobby = read.second
                                        override val signature = read.third
                                        override val profile = rowsOfTable
                                        override val menuOverlay by lazy {
                                            RankScreens.menuOverlay(b.width, b.height) { y, row ->
                                                b.getPixels(row, 0, b.width, 0, y, b.width, 1)
                                            }
                                        }
                                        private var consumed = false

                                        override fun done(keep: String?) {
                                            if (consumed) return
                                            consumed = true
                                            if (keep != null) readerStore(b, adapterRun, dryRun, alive, "$stamp-$keep") {} else b.recycle()
                                        }

                                        override fun keep(name: String, then: (Boolean) -> Unit) {
                                            if (consumed) return then(false)
                                            consumed = true
                                            readerStore(
                                                b,
                                                adapterRun,
                                                dryRun,
                                                alive,
                                                RankingCaptureFiles.screenshotBase("$stamp-$name", rankingSteps)
                                            ) { ok ->
                                                if (!ok) note("Không lưu được ảnh thống kê: $name")
                                                refreshPanel()
                                                then(ok)
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(word: GameScreens.Word, label: String, then: (Boolean) -> Unit) {
                touchGameTarget(listOf(tapAt(word.x, word.y)), true, word, label, then)
            }

            override fun calibrated(action: CalibrationAction, word: GameScreens.Word, then: (Boolean) -> Unit) =
                calibratedTouch(action, word, then)

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun drag(d: Double, fling: Boolean, then: (Boolean) -> Unit) {
                val from = if (d > 0) .88 else .22
                val to = (from - d).coerceIn(.05, .95)
                touchGame(
                    drag(.55, from, to, if (fling) 160 else RankingReader.DRAG_MS, if (fling) 0 else RankingReader.HOLD_MS),
                    false,
                    then
                )
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun say(text: String) {
                if (alive()) {
                    lastStatus = text + (macro?.let { left(it) } ?: "")
                    refreshPanel()
                }
            }

            override fun finished(combo: String) {
                done.add(combo)
                if (saved != null && !saved.write("ranking-$stamp", JSONObject().put("tables", StepProgress.array(done)))) {
                    note("Không ghi được tiến độ thống kê; nếu máy tắt, bảng này có thể được chụp lại")
                }
            }
        }
        RankingReader(screen, done.toSet(), BuiltInMacros.rankCombos(s), finish).start()
    }

    /**
     * Runs a [BoardReader]: from the lobby to "Chiến khu", then each hero's ranking for the tabs chosen. Words come
     * from ML Kit; the "Chọn tướng" grid is measured from its pixels while the screenshot is held.
     */
    private fun board(s: JSONObject, alive: () -> Boolean, finish: (BoardReader.Outcome) -> Unit) {
        val dryRun = teaching
        val adapterRun = runId
        val stamp = "%04d".format(index + 1)
        val key = "$runId/$stamp"
        // In memory while the app runs; from the run's folder after the phone was turned off.
        val saved = if (dryRun) null else StepProgress(File(filesDir, "captures/$adapterRun/${StepProgress.NAME}"))
        val stored = if (boardNext?.first == key) null else saved?.read("board-$stamp")
        val first = boardNext?.takeIf { it.first == key }?.second ?: stored?.optInt("next", 0) ?: 0
        val playersKept = boardPlayers?.takeIf { it.first == key }?.second
            ?: StepProgress.strings(stored, "players").also { boardPlayers = key to it }
        stored?.optJSONObject("names")?.let { names -> for (k in names.keys()) boardNames.putIfAbsent(k, names.optString(k)) }
        if (stored != null && first > 0) note("Chiến khu: tiếp tục từ tướng ${first + 1}")

        fun keep() {
            if (saved == null) return
            val next = boardNext?.takeIf { it.first == key }?.second ?: first
            val names = JSONObject()
            for ((k, v) in boardNames) if (v != null) names.put(k, v)
            if (!saved.write(
                    "board-$stamp",
                    JSONObject().put("next", next).put("players", StepProgress.array(playersKept)).put("names", names)
                )
            ) {
                note("Không ghi được tiến độ Chiến khu; nếu máy tắt, tướng này có thể được chụp lại")
            }
        }
        val screen = object : BoardReader.Screen {
            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override val alive get() = alive()

            override fun look(words: Boolean, grid: Boolean, then: (BoardReader.Look?) -> Unit) {
                if (filesDir.usableSpace < 30L * 1024 * 1024) {
                    note("Không đủ dung lượng trống để chụp")
                    return then(null)
                }
                grab(anyApp = true) { b ->
                    if (b == null) return@grab then(null)
                    val nodes = if (words) screenWords() else emptyList()
                    try {
                        io.execute {
                            val rows = { y: Int, line: IntArray -> b.getPixels(line, 0, b.width, 0, y, b.width, 1) }
                            var owned: BoardScreens.OwnedFilter? = null
                            var selectedAll = false
                            var registeredPortraits = FloatArray(0)
                            var players: BoardPlayerPixels.Facts? = null
                            val read: Pair<Triple<List<GameScreens.Word>, Boolean, IntArray>, List<Pair<Double, Double>>>? = try {
                                val lobby = words && GameScreens.read(b.width, b.height, rows).kind == GameScreens.Kind.LOBBY
                                val text = if (words) nodes + GameText.words(b) else nodes
                                owned = if (words) BoardScreens.ownedFilter(b.width, b.height, text, rows) else null
                                selectedAll = if (words && grid) ProHeroPicker.allSelected(b.width, b.height, text, rows) else false
                                registeredPortraits = if (grid) BoardPickerMotion.profile(b.width, b.height, rows) else FloatArray(0)
                                // The ranking's players, a card, a player's page or picture: never needed on Chọn tướng.
                                players = if (grid) null else BoardPlayerPixels.read(b.width, b.height, rows)
                                Triple(text, lobby, BoardScreens.signature(b.width, b.height, rows)) to
                                    (if (grid) BoardScreens.rows(b.width, b.height, rows) else emptyList())
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn hình Chiến khu", e)
                                null
                            }
                            handler.post {
                                if (read == null) {
                                    b.recycle()
                                    then(null)
                                } else {
                                    then(object : BoardReader.Look {
                                        override val words = read.first.first
                                        override val lobby = read.first.second
                                        override val signature = read.first.third
                                        override val rows = read.second
                                        override val ownedFilter = owned
                                        override val allSelected: Boolean = selectedAll
                                        override val pickerProfile: FloatArray = registeredPortraits
                                        override val pickerHeight = b.height
                                        override val facts = players

                                        override fun card(col: Int, top: Double, bottom: Double) =
                                            BoardScreens.card(b.width, b.height, col, top, bottom, rows)

                                        override fun done(keep: String?) {
                                            if (keep != null) readerStore(b, adapterRun, dryRun, alive, "$stamp-$keep") {} else b.recycle()
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun drag(x: Double, from: Double, to: Double, fling: Boolean, then: (Boolean) -> Unit) {
                touchGame(drag(x, from, to, if (fling) 160 else 700, if (fling) 0 else 400), false, then)
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun note(text: String) {
                if (alive()) this@CollectorService.note(text)
            }

            override fun say(text: String) {
                if (alive()) {
                    lastStatus = text + (macro?.let { left(it) } ?: "")
                    refreshPanel()
                }
            }

            override fun hero(index: Int, name: String?) {
                if (alive()) boardNames["hero-%03d".format(index + 1)] = name
            }

            override fun finished(index: Int) {
                if (alive()) {
                    boardNext = key to index + 1
                    keep()
                }
            }

            override fun player(key: String) {
                if (alive()) {
                    playersKept += key
                    keep()
                }
            }

            override fun clearClipboard() {
                if (alive()) clipboardPeek.clear()
            }

            override fun copied(then: (String?) -> Unit) {
                if (alive()) clipboardPeek.read { text -> if (alive()) then(text) }
            }

            // In the run's players.json, by key: the hero, the name and UID, and where the UID came from.
            override fun playerIds(key: String, name: String?, uid: String?, uidCopied: Boolean) {
                if (!alive() || dryRun) return
                try {
                    val file = File(filesDir, "captures/$adapterRun/players.json")
                    val all = if (file.isFile) JSONObject(file.readText()) else JSONObject()
                    val heroKey = Regex("^hero-\\d{3}").find(key)?.value
                    all.put(
                        key,
                        JSONObject()
                            .put("hero", heroKey?.let { boardNames[it] } ?: JSONObject.NULL)
                            .put("name", name ?: JSONObject.NULL)
                            .put("uid", uid ?: JSONObject.NULL)
                            .put(
                                "uidSource",
                                if (uid == null) {
                                    JSONObject.NULL
                                } else if (uidCopied) {
                                    "copy"
                                } else {
                                    "ocr"
                                }
                            )
                    )
                    file.parentFile?.mkdirs()
                    file.writeText(all.toString(2))
                } catch (e: Exception) {
                    note("Không ghi được players.json: ${e.message}")
                }
            }
        }
        BoardReader(
            screen = screen,
            // Every hero: the hero count is no longer a choice, also for macros saved with one.
            heroes = BuiltInMacros.ALL,
            wanted = BuiltInMacros.boardWants(s),
            first = first,
            players = BuiltInMacros.boardPlayers(s),
            donePlayers = playersKept.toSet(),
            finish = finish
        ).start()
    }

    /** The next hero of the board step last started, by run and step, for a try of it after a pause. */
    private var boardNext: Pair<String, Int>? = null

    /** Players whose page and picture the board step last started has kept, by run and step, for a try after a pause. */
    private var boardPlayers: Pair<String, MutableSet<String>>? = null

    /** Reads what a copy icon of the game put on the clipboard (Chiến khu players' names and UIDs). */
    private val clipboardPeek by lazy { ClipboardPeek(this, handler) }

    /** Names read on the "Chiến khu" card, by photo key (hero-001), for the heroes' folders. */
    private val boardNames = HashMap<String, String?>()

    /** Tables the ranking step last started has finished, by run and step, for a try of it after a pause. */
    private var rankingDone: Pair<String, MutableSet<String>>? = null

    /** The first form of the skills step last started, by run and step, for a try of it after a pause. */
    private var skillForm: Pair<String, SkillRow.Row>? = null

    /** Photos of the run on disk: with skill rows read at run time, the macro alone cannot tell. */
    private fun photosTaken(m: Macro): Int = when {
        !m.photosVary || runId.isEmpty() -> m.photoSteps.size
        m.json.optString("collectionMode") == "event-invite" -> File(filesDir, "captures/$runId").walk().count {
            it.isFile && it.extension == "png" && it.name.startsWith("event-")
        }
        m.json.optString("collectionMode") == "items" -> File(filesDir, "captures/$runId").walk().count { f ->
            f.isFile && f.extension == "png" && ItemScreens.TABS.any { f.name.matches(Regex("\\d{4}-${it.slug}-\\d.*")) }
        }
        m.json.optString("collectionMode") == "pro-builds" -> File(filesDir, "captures/$runId").walk().count {
            it.isFile && it.extension == "png" && (it.name.contains("-top-") || it.name.endsWith("-empty-pro-list.png"))
        }
        m.json.optString("collectionMode") == "chess" -> File(filesDir, "captures/$runId").walk().count {
            it.isFile &&
                it.extension == "png" &&
                (
                    it.name.contains("-chess__") ||
                        ChessCaptureFiles.exactDisplayName(it.relativeTo(File(filesDir, "captures")).invariantSeparatorsPath) != null
                    )
        }
        m.json.optString("collectionMode") == "ranking" -> File(filesDir, "captures/$runId").walk().count {
            it.extension == "png" &&
                RankScreens.COMBOS.any { c -> it.name.contains(c.slug) }
        }
        else -> File(filesDir, "captures/$runId").walk().count { it.extension == "png" && it.name.contains("hero") }
    }

    /**
     * Runs a [GameEntry] against the real screen: opens the game and goes through its login, reward screens and
     * popups to the hero list, always checking the configured account UID. With the run's trace on,
     * each screenshot it decided on is kept scaled down in [GameEntry.TRACE_DIR], with the decision.
     */
    private fun enterGame(
        toLobby: Boolean,
        alive: () -> Boolean,
        calibrationOnly: Boolean = false,
        preserveScreen: Boolean = false,
        eventAccount: EventInviteAccounts.Secret? = null,
        resumeFromLobby: Boolean = false,
        finish: (GameEntry.Outcome) -> Unit
    ) {
        val stamp = "%04d".format(index + 1)
        val m = if (calibrationOnly) null else macro
        val account = if (calibrationOnly) {
            Accounts.load(this)
        } else if (m != null &&
            gameEntryChecksAccount(m)
        ) {
            Accounts.load(this, runAccountId)
        } else {
            null
        }
        if (calibrationOnly && account == null) {
            finish(
                GameEntry.Outcome.Failed(
                    "Chọn tài khoản có UID trong Quản lý tài khoản trước khi chỉnh từng bước; chế độ chỉnh không tự đăng nhập."
                )
            )
            return
        }
        val keepsAccount = !calibrationOnly && runAccountId == Accounts.CURRENT
        if (m != null && gameEntryChecksAccount(m) && !keepsAccount && (account == null || account.uid != runAccountUid)) {
            finish(GameEntry.Outcome.Failed("Không đọc được tài khoản đã chọn cho lượt. Hãy lưu lại tài khoản trước khi chạy."))
            return
        }
        val expected = account?.uid
        val trace = if (!calibrationOnly &&
            m?.json?.optBoolean("traceEntry", true) != false
        ) {
            File(filesDir, "captures/$runId/${GameEntry.TRACE_DIR}")
        } else {
            null
        }
        var traced = trace?.listFiles()?.count { it.extension == "jpg" } ?: 0

        /** One line of the trace, with the screenshot [small] scaled down when there is one; it is recycled here. */
        fun write(what: String, kind: String, tap: Pair<Double, Double>?, small: Bitmap?) {
            val dir = trace ?: run {
                small?.recycle()
                return
            }
            val n = ++traced
            val line = JSONObject().put("n", n).put("time", System.currentTimeMillis()).put("what", what).put("kind", kind)
                .put("x", tap?.first ?: JSONObject.NULL).put("y", tap?.second ?: JSONObject.NULL).put(
                    "image",
                    if (small !=
                        null
                    ) {
                        "%04d.jpg".format(n)
                    } else {
                        JSONObject.NULL
                    }
                )
            io.execute {
                try {
                    dir.mkdirs()
                    small?.let { bmp ->
                        File(dir, "%04d.jpg".format(n)).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                        bmp.recycle()
                    }
                    File(dir, "steps.jsonl").appendText(line.toString() + "\n")
                } catch (e: Exception) {
                    CrashLog.record(this@CollectorService, "Không lưu được bước vào game", e)
                }
            }
        }
        val screen = object : GameEntry.Screen {
            override fun calibrated(action: CalibrationAction, then: (Boolean) -> Unit) = calibratedTouch(action, then)

            override val alive get() = alive()

            override val gameInFront get() = foreground() == game

            override fun quit(then: (GameCloser.Result) -> Unit) {
                if (calibrationOnly) return then(GameCloser.Result.NO_PAGE)
                closeApp(game, alive = alive) { result ->
                    if (alive()) write(result.text, "SETTINGS", null, null)
                    then(result)
                }
            }

            override fun launch(): Boolean {
                val intent = packageManager.getLaunchIntentForPackage(game) ?: return false
                return try {
                    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                } catch (
                    e: Exception
                ) {
                    CrashLog.record(this@CollectorService, "Không mở được Liên Quân", e)
                    false
                }
            }

            override fun look(words: Boolean, uid: Boolean, then: (GameEntry.Shot?) -> Unit) {
                // The Garena page and the registration form may come from another app than the game.
                val capturedPackage = foreground()
                // A web login is handled only after game entry opened it; never classify arbitrary app pixels as lobby.
                if (!alive() || capturedPackage == null) return then(null)
                grab(anyApp = true) { b ->
                    if (b == null) return@grab then(null)
                    if (!alive() || foreground() != capturedPackage) {
                        b.recycle()
                        return@grab then(null)
                    }
                    val nodes = screenWords()
                    try {
                        io.execute {
                            val reading = try {
                                val pixels = GameScreens.read(b.width, b.height) { y, row ->
                                    b.getPixels(row, 0, b.width, 0, y, b.width, 1)
                                }
                                val wanted = words || GameScreens.wordy(pixels.kind)
                                // Logo screens are black: nothing to read.
                                val text = if (wanted && pixels.signature.average() > 12) nodes + GameText.words(b) else nodes
                                val number = if (uid && capturedPackage == game) {
                                    GameText.uid(b, expected)
                                } else {
                                    null
                                }
                                val refined = GameScreens.refine(pixels, text, number)
                                if (capturedPackage != game && refined.kind != GameScreens.Kind.FORM) null else refined
                            } catch (e: Throwable) {
                                CrashLog.record(this@CollectorService, "Không đọc được màn hình game", e)
                                null
                            }
                            handler.post {
                                if (!alive() || foreground() != capturedPackage || reading == null) {
                                    b.recycle()
                                    then(null)
                                } else if (calibrationOnly &&
                                    reading.kind in setOf(GameScreens.Kind.LOGIN, GameScreens.Kind.FORM, GameScreens.Kind.REGISTER)
                                ) {
                                    b.recycle()
                                    finish(
                                        GameEntry.Outcome.Failed(
                                            "Hãy đăng nhập bằng tay rồi bấm Vào sảnh. Chế độ chỉnh không thao tác tài khoản."
                                        )
                                    )
                                } else {
                                    then(object : GameEntry.Shot {
                                        override val reading: GameScreens.Reading = reading

                                        override fun record(what: String, tap: Pair<Double, Double>?, image: Boolean) {
                                            if (trace !=
                                                null
                                            ) {
                                                write(
                                                    what,
                                                    reading.kind.name,
                                                    tap,
                                                    if (image) Bitmap.createScaledBitmap(b, 1200, 1200 * b.height / b.width, true) else null
                                                )
                                            }
                                        }

                                        override fun done(keep: String?) {
                                            if (!calibrationOnly && keep != null) store(b, runId, "$stamp-$keep") {} else b.recycle()
                                        }
                                    })
                                }
                            }
                        }
                    } catch (e: Exception) {
                        b.recycle()
                        then(null)
                    }
                }
            }

            override fun tap(x: Double, y: Double, then: (Boolean) -> Unit) {
                touchGame(tapAt(x, y), true, then)
            }

            override fun back(then: (Boolean) -> Unit) {
                touchGame(tapAt(HeroGrid.BACK_X, HeroGrid.BACK_Y), true, then)
            }

            override fun signIn(then: (Boolean) -> Unit) {
                when {
                    calibrationOnly -> then(false)
                    eventAccount != null -> signInGarenaCredentials(eventAccount.username, eventAccount.password, then)
                    else -> signInGarena(then)
                }
            }

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }

            override fun now() = SystemClock.elapsedRealtime() - if (teaching) teachingWaitTotal() else 0L

            override fun note(text: String) {
                if (!calibrationOnly) this@CollectorService.note(text)
            }

            override fun say(text: String) {
                if (alive()) {
                    lastStatus = text
                    refreshPanel()
                }
            }
        }
        GameEntry(
            screen,
            expected,
            toLobby,
            smartLobby = if (calibrationOnly) uiPrefs.getBoolean("smartGameEntry", true) else smartGameEntry,
            preserveScreen = preserveScreen,
            readOnlyAccount = calibrationOnly,
            forceFreshLogin = eventAccount != null,
            resumeFromLobby = resumeFromLobby,
            finish = finish
        ).start()
    }

    /**
     * Ends app [pkg] through its App info page in Settings ([GameCloser]). The UI smoke check runs it on an app of
     * the emulator, which this app cannot see by name, with its [known] label.
     */
    internal fun closeApp(pkg: String, alive: () -> Boolean, known: String? = null, then: (GameCloser.Result) -> Unit) {
        val label =
            known ?: try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (
                _: Exception
            ) {
                ""
            }
        if (label.isBlank()) return then(GameCloser.Result.NO_PAGE)
        val page = object : GameCloser.Page {
            override val alive get() = alive()

            override fun open(): Boolean = try {
                // Gone from the back stack once the game opens over it.
                startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", pkg, null))
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        )
                )
                true
            } catch (e: Exception) {
                CrashLog.record(this@CollectorService, "Không mở được trang thông tin của $label", e)
                false
            }

            override fun read() = frontWindow(pkg)

            override fun later(ms: Long, then: () -> Unit) {
                handler.postDelayed(then, ms)
            }
        }
        GameCloser(label, page, then).start()
    }

    /**
     * The window in front for [GameCloser]: its words, and those that can be pressed (the word's node or a
     * clickable parent close above it). Never this app's window or that of [pkg], the app being closed.
     */
    private fun frontWindow(pkg: String): GameCloser.Window? {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null
        if (root.packageName == packageName || root.packageName == pkg) return null
        val words = ArrayList<String>()
        val buttons = ArrayList<GameCloser.Button>()
        for (n in nodes(root)) {
            val text = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) continue
            words.add(text)
            var target: android.view.accessibility.AccessibilityNodeInfo? = n
            var up = 0
            while (target != null && !target.isClickable && up < 3) {
                target = target.parent
                up++
            }
            val button = target?.takeIf { it.isClickable } ?: continue
            buttons.add(
                GameCloser.Button(text, button.isEnabled && n.isEnabled) {
                    button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                }
            )
        }
        return GameCloser.Window(words, buttons)
    }

    /** Text of the window in front from its accessibility tree: forms and web pages have one, the game does not. */
    private fun screenWords(visibleOnly: Boolean = false): List<GameScreens.Word> {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        if (root.packageName == packageName) return emptyList()
        val b = screen()
        val out = ArrayList<GameScreens.Word>()
        val r = android.graphics.Rect()
        for (n in nodes(root)) {
            if (visibleOnly && !n.isVisibleToUser) continue
            val text = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) continue
            n.getBoundsInScreen(r)
            out.add(
                GameScreens.Word(
                    text,
                    r.left.toDouble() / b.width(),
                    r.top.toDouble() / b.height(),
                    r.right.toDouble() / b.width(),
                    r.bottom.toDouble() / b.height()
                )
            )
        }
        return out
    }

    private fun nodes(root: android.view.accessibility.AccessibilityNodeInfo): List<android.view.accessibility.AccessibilityNodeInfo> {
        val out = ArrayList<android.view.accessibility.AccessibilityNodeInfo>()
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty() &&
            out.size < 600
        ) {
            val n = queue.removeFirst()
            out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.addLast(it) }
        }
        return out
    }

    /**
     * Fills the Garena login page in front with the saved test account and taps "Đăng Nhập Ngay". Only on that
     * page: it must have a password field and its "Quên mật khẩu" or "Tạo tài khoản mới" links, so the account
     * is never typed anywhere else, as into a chat box.
     */
    private fun signInGarena(then: (Boolean) -> Unit) {
        val account = Accounts.load(this, runAccountId)?.takeIf { it.uid == runAccountUid } ?: return then(false)
        signInGarenaCredentials(account.user, account.password, then)
    }

    /** Secrets are never logged, persisted to captures, or filled into an unverified website. */
    private fun signInGarenaCredentials(username: String, secret: String, then: (Boolean) -> Unit) {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return then(false)
        if (root.packageName == packageName) return then(false)
        val all = nodes(root)

        fun plain(n: android.view.accessibility.AccessibilityNodeInfo) =
            GameScreens.plain((n.text ?: n.contentDescription)?.toString().orEmpty())
        // Do not put the saved password into an arbitrary dialog or chat screen.
        if (all.none { plain(it).let { t -> t.contains("quenmatkhau") || t.contains("taotaikhoanmoi") } }) {
            return then(false)
        }
        val fields = all.filter { it.isEditable }
        val password = fields.firstOrNull { it.isPassword } ?: return then(false)
        val user = fields.firstOrNull { !it.isPassword } ?: return then(false)

        // WebView may not expose the visible submit button at all. The two editable fields
        // and the Garena-specific recovery/new-account links must be present first.
        fun type(n: android.view.accessibility.AccessibilityNodeInfo, text: String): Boolean {
            val args = android.os.Bundle().apply {
                putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            return n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
        if (!type(user, username) || !type(password, secret)) return then(false)

        // ACTION_CLICK can return false (or true without a DOM submission) for WebView text nodes.
        // Wait for WebView's change/input event, find the button again and send a real touch instead.
        handler.postDelayed({
            if (!running || !entering) return@postDelayed then(false)
            val current = try {
                rootInActiveWindow
            } catch (_: Exception) {
                null
            }
            if (current == null || current.packageName == packageName) return@postDelayed then(false)
            val live = nodes(current)
            val hasForm = live.any { it.isEditable && it.isPassword } &&
                live.any { plain(it).let { p -> p.contains("quenmatkhau") || p.contains("taotaikhoanmoi") } }
            // The page may have submitted/navigated during the delay.
            if (!hasForm) return@postDelayed then(true)
            val button = live.firstOrNull { plain(it).contains("dangnhapngay") }
            val rect = android.graphics.Rect()
            button?.getBoundsInScreen(rect)
            val bounds = screen()
            val bx = rect.centerX().toDouble() / bounds.width()
            val by = rect.centerY().toDouble() / bounds.height()
            // The supplied Garena login screenshot has a red submit bar centered at about (0.50, 0.835).
            // Prefer the label's current rectangle so the same code survives small UI/layout changes.
            val x = if (rect.width() > 0 && rect.height() > 0 && bx in .12..0.94 && by in .62..0.95) bx else .50
            val y = if (rect.width() > 0 && rect.height() > 0 && bx in .12..0.94 && by in .62..0.95) by else .835
            note("Trang Garena: chạm Đăng Nhập Ngay tại (" + (x * 100).toInt() + "%, " + (y * 100).toInt() + "%)")
            touchGame(tapAt(x, y), true) { touched ->
                if (touched) {
                    then(true)
                } else {
                    // Last fallback to accessibility only when the physical gesture was rejected.
                    var parent: android.view.accessibility.AccessibilityNodeInfo? = button
                    var clicked = false
                    while (parent != null && !clicked) {
                        if (parent.isClickable) {
                            clicked = parent.performAction(
                                android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
                            )
                        }
                        parent = if (clicked) null else parent.parent
                    }
                    then(clicked)
                }
            }
        }, 500)
    }

    private fun manualCapture() {
        if (libraryBusy) {
            status("Đang lưu dữ liệu; vui lòng chờ")
            return
        }
        if (gesturesInFlight > 0 || teachingEntry || calibrationEditor != null || calibrationTesting || busy || running || manualBusy) {
            status("Đóng bảng chỉnh từng bước và tạm dừng trước khi chụp riêng")
            return
        }
        try {
            if (!ready(readMacro())) return
        } catch (e: Exception) {
            status(e.message ?: "Lỗi macro")
            return
        }
        manualBusy = true
        refreshPanel()
        if (runId.isBlank() && manualRunId.isBlank()) manualRunId = "manual-${System.currentTimeMillis()}"
        capture("capture-${System.currentTimeMillis()}", runId.ifBlank { manualRunId }, wait = true) {
            manualBusy = false
            status(
                if (it) {
                    "Đã lưu ảnh"
                } else {
                    failure
                        ?: "Chụp ảnh thất bại"
                }
            )
        }
    }

    private fun photoDirectory(folder: String, name: String, bitmap: Bitmap): File {
        val base = File(filesDir, "captures/$folder").apply { mkdirs() }
        val m = macro ?: return base
        if (folder != "manual" && m.json.optString("collectionMode") == "pro-builds") {
            ProCaptureFiles.hero(name)?.let { return File(base, it).apply { mkdirs() } }
        }
        // Each table of the hero statistics in a folder of its own.
        if (folder != "manual" && m.json.optString("collectionMode") == "ranking") {
            return RankScreens.COMBOS.firstOrNull { name.contains("-${it.slug}-") }?.let { File(base, it.slug).apply { mkdirs() } } ?: base
        }
        // Each shop tab in a folder of its own: 0002-cong-01, 0002-phu-tro-03-chi-tiet…
        if (folder != "manual" && m.json.optString("collectionMode") == "items") {
            return ItemScreens.TABS.firstOrNull { name.matches(Regex("\\d{4}-${it.slug}-\\d.*")) }
                ?.let { File(base, it.slug).apply { mkdirs() } } ?: base
        }
        if (folder != "manual" && m.json.optString("collectionMode") == "chess") {
            ChessCaptureFiles.directoryParts(name)?.let { dirs ->
                return dirs.fold(base) { dir, slug -> File(dir, slug).apply { mkdirs() } }
            }
            return base
        }
        if (folder == "manual" || m.json.optString("collectionMode") !in listOf("single", "all", "pick", "board")) return base
        val key = Regex("(hero(?:-\\d{3})?)-").find(name)?.groupValues?.get(1) ?: return base
        val mapFile = File(base, "hero-folders.json")
        val mapping = try {
            JSONObject(mapFile.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        val existing = mapping.optString(key)
        if (existing.matches(Regex("[a-z0-9_-]{1,100}")) && File(base, existing).isDirectory) return File(base, existing)
        // A skin run reads the name on the skin tab before its first photo.
        val ocr = if (name.endsWith("-overview")) HeroNames.read(bitmap) else skinHeroNames["$folder/$key"]
        val manual = when (m.json.optString("collectionMode")) {
            "single" -> m.json.optString("heroName", "").trim().takeUnless { it.isBlank() || it == "Chưa đặt tên" }
            // The name read on the "Chiến khu" card.
            "board" -> boardNames[key]?.takeIf { it.isNotBlank() }
            // The name asked for, which was read on its card; as read on its page when the two agree.
            // A pass down the list ([HeroSweep]) decides each block's hero as it goes; else block n is the n-th name.
            "pick" -> (
                if (m.json.optBoolean("sweep")) {
                    sweptName(folder, key)
                } else {
                    BuiltInMacros.heroNames(m.json).getOrNull((key.removePrefix("hero-").toIntOrNull() ?: 1) - 1)
                }
                )?.let { asked -> ocr?.takeIf { HeroFinder.same(HeroNames.slug(it), HeroNames.slug(asked)) } ?: asked }
            else -> null
        }
        val displayName = manual ?: ocr
        // Names for "Lấy thông tin tướng" to offer, and for a whole-list run the card each hero is on.
        displayName?.let {
            HeroIndex.record(
                filesDir,
                if (m.json.optString("collectionMode") == "all" &&
                    ocr != null
                ) {
                    (key.removePrefix("hero-").toIntOrNull() ?: 0) - 1
                } else {
                    -1
                },
                it
            )
        }
        val slug = displayName?.let { HeroNames.slug(it) } ?: "tuong-${key.removePrefix("hero-").takeUnless { it == "hero" } ?: "001"}"
        var actual = slug
        var suffix = 2
        while (File(base, actual).exists()) {
            actual = "$slug-${suffix++}"
        }
        val dir = File(base, actual).apply { mkdirs() }
        File(dir, "hero.json").writeText(
            JSONObject().put("name", displayName ?: "Chưa rõ tên")
                .put(
                    "nameSource",
                    if (manual != null &&
                        m.json.optString("collectionMode") != "board"
                    ) {
                        "manual"
                    } else if (manual != null || ocr != null) {
                        "ocr"
                    } else {
                        "unknown"
                    }
                )
                .put("ocrText", ocr ?: "").put("captureKey", key).toString(2)
        )
        mapping.put(key, actual)
        mapFile.writeText(mapping.toString(2))
        return dir
    }

    private var lastShotAt = 0L

    /** The pace of [grab]'s fast looks: Android's 333 ms from version 12 with a margin, else the second of version 11. */
    private var fastShotIntervalMs = if (android.os.Build.VERSION.SDK_INT >= 31) FAST_SHOT_INTERVAL_MS else SHOT_INTERVAL_MS

    /**
     * Takes a screenshot with the panel hidden; [done] gets a software bitmap to recycle, or null. [fast]: for looks
     * that follow one another closely, at the pace Android allows from version 12 (three a second) instead of one a
     * second. A phone that refuses one is given the second from then on.
     */
    internal fun grab(anyApp: Boolean = false, fast: Boolean = false, done: (Bitmap?) -> Unit) {
        val debugSession = debugCaptureShield.acquire()
        val session = captureShield.acquire()
        val finish = { b: Bitmap? ->
            debugCaptureShield.release(debugSession)
            captureShield.release(session)
            done(b)
        }

        fun shoot(retry: Boolean) {
            if (current !== this || !captureShield.contains(session)) {
                finish(null)
                return
            }
            val p = foreground()
            if (!anyApp &&
                p != null &&
                p != game
            ) {
                if (retry) {
                    handler.postDelayed({ shoot(false) }, 1000)
                    return
                }
                failure =
                    "Không chụp: Liên Quân không ở phía trước (đang mở ${appName(p)})"
                finish(null)
                return
            }
            val callback = object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bitmap = try {
                        val hardware = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        hardware?.copy(Bitmap.Config.ARGB_8888, false).also { hardware?.recycle() }
                    } catch (
                        e: Throwable
                    ) {
                        CrashLog.record(this@CollectorService, "Không đọc được ảnh chụp", e)
                        null
                    } finally {
                        buffer.close()
                    }
                    if (bitmap == null) failure = "Không đọc được ảnh chụp màn hình"
                    finish(bitmap)
                }

                override fun onFailure(errorCode: Int) {
                    // Android allows one accessibility screenshot per second.
                    if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && fast && fastShotIntervalMs < SHOT_INTERVAL_MS) {
                        fastShotIntervalMs = SHOT_INTERVAL_MS
                        note("Máy này chỉ cho chụp màn hình một lần mỗi giây; các lần nhìn liên tiếp dùng nhịp đó")
                    }
                    if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && retry) {
                        handler.postDelayed({ shoot(false) }, 1100)
                        return
                    }
                    failure = "Chụp màn hình thất bại (mã $errorCode)"
                    finish(null)
                }
            }
            lastShotAt = SystemClock.uptimeMillis()
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
            } catch (
                e: Exception
            ) {
                CrashLog.record(this, "Không gọi được chụp màn hình", e)
                finish(null)
            }
        }
        // The panel needs 250 ms to disappear; a screenshot soon after the previous one waits out Android's interval instead of being refused.
        whenClear { clear ->
            if (!clear) {
                finish(null)
            } else {
                val interval = if (fast) fastShotIntervalMs else SHOT_INTERVAL_MS
                handler.postDelayed({ shoot(true) }, maxOf(250L, lastShotAt + interval - SystemClock.uptimeMillis()))
            }
        }
    }

    /**
     * Takes a screenshot and saves it in the background: [done] runs once the image is captured, so the
     * macro does not wait for PNG compression, unless [wait] is set or too many saves are already queued.
     */
    private fun capture(name: String, folder: String, wait: Boolean = false, done: (Boolean) -> Unit) {
        if (teaching) {
            done(true)
            return
        }
        if (filesDir.usableSpace < 30L * 1024 * 1024) {
            failure = "Không đủ dung lượng trống để chụp"
            done(false)
            return
        }
        grab { bitmap ->
            if (bitmap == null) return@grab done(false)
            pendingSaves++
            store(bitmap, folder, name) { ok ->
                pendingSaves--
                if (!ok) note("Không lưu được ảnh $name")
                if (wait) done(ok)
                saveWaiters.removeFirstOrNull()?.invoke()
                refreshPanel()
            }
            if (!wait) {
                if (pendingSaves <= MAX_PENDING_SAVES) done(true) else saveWaiters.addLast { done(true) }
            }
        }
    }

    private fun afterSaves(then: () -> Unit) {
        if (pendingSaves == 0) then() else saveWaiters.addLast { afterSaves(then) }
    }

    /** A late OCR callback from a cancelled teaching session must never save into the restored real run. */
    private fun readerStore(bitmap: Bitmap, folder: String, dryRun: Boolean, alive: () -> Boolean, name: String, done: (Boolean) -> Unit) {
        if (dryRun || !alive()) {
            bitmap.recycle()
            done(dryRun && alive())
        } else {
            store(bitmap, folder, name, done = done)
        }
    }

    /** The panel's view of a photo just saved in [run]: a small copy, the hero (or table, tab) and the step. Off the main thread. */
    private fun shot(run: String, file: File, bitmap: Bitmap): Shot? = try {
        val width = 128
        val thumb = Bitmap.createScaledBitmap(
            bitmap,
            width,
            (width.toLong() * bitmap.height / maxOf(1, bitmap.width)).toInt().coerceAtLeast(1),
            true
        )
        val folder = file.parentFile
        val card = try {
            JSONObject(File(folder, "hero.json").readText())
        } catch (_: Exception) {
            null
        }
        val hero = card?.optString("name").orEmpty()
        // "hero-002": the second hero of the run.
        val number = card?.optString("captureKey")?.removePrefix("hero-")?.toIntOrNull()
        val name = folder?.name.orEmpty()
        val title = when {
            hero.isNotBlank() && hero != "Chưa rõ tên" -> hero
            Regex("tuong-(\\d+)").matches(name) -> "Tướng " + name.removePrefix("tuong-").trimStart('0')
            else -> ItemScreens.TABS.firstOrNull { it.slug == name }?.label
                ?: RankScreens.COMBOS.firstOrNull { it.slug == name }?.let { it.table.label }
                ?: ""
        }
        val step = CaptureHistory.description(file.relativeTo(File(filesDir, "captures")).invariantSeparatorsPath)
            .takeUnless { it == "Ảnh chụp màn hình" }.orEmpty()
        Shot(run, title, step, thumb, number)
    } catch (e: Throwable) {
        null
    }

    /** Writes [bitmap] as PNG off the main thread and recycles it. */
    internal fun store(bitmap: Bitmap, folder: String, name: String, replace: Boolean = false, done: (Boolean) -> Unit) {
        if (folder.isBlank() && !teaching) {
            bitmap.recycle()
            done(false)
            return
        }
        if (teaching) {
            bitmap.recycle()
            done(true)
            return
        }
        try {
            io.execute {
                var record: Long? = null
                var written: File? = null
                val ok = try {
                    val dir = photoDirectory(folder, name, bitmap)
                    val basename = ProCaptureFiles.basename(name) ?: ChessCaptureFiles.screenshotBase(name)
                    val target = File(dir, "$basename.png")
                    written = target
                    // A stop after PNG commit but before the progress journal must not overwrite
                    // an earlier numbered detail. Reuse only a visually matching existing image.
                    if (!replace && ProCaptureFiles.hero(name) == null && basename != name && target.isFile && target.length() > 0) {
                        val previous = BitmapFactory.decodeFile(target.absolutePath)
                            ?: error("Không đọc được ảnh chi tiết đã có: " + basename)
                        try {
                            val modal = ChessCaptureFiles.isDetailCapture(name)
                            require(
                                !ChessWiki.changed(
                                    ChessWiki.signature(previous, modal),
                                    ChessWiki.signature(bitmap, modal)
                                )
                            ) { "Ảnh chi tiết đã có nội dung khác: " + basename }
                        } finally {
                            previous.recycle()
                        }
                        true
                    } else {
                        record = try {
                            CaptureHistory.begin(this, folder, target)
                        } catch (_: Exception) {
                            null
                        }
                        val part = File(dir, "$basename.png.part")
                        try {
                            require(part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) })
                            require(part.length() > 0 && part.moveOnto(target))
                            true
                        } finally {
                            part.delete()
                        }
                    }
                } catch (e: Throwable) {
                    CrashLog.record(this@CollectorService, "Không lưu được ảnh $name", e)
                    false
                }
                record?.let {
                    try {
                        CaptureHistory.finish(this, it, ok)
                    } catch (_: Exception) {}
                }
                // What the panel shows while the run goes: the photo just saved, small, and what it is of.
                val file = written
                val shot = if (ok && file != null && folder != "manual") shot(folder, file, bitmap) else null
                bitmap.recycle()
                handler.post {
                    if (shot != null) {
                        lastShot = shot
                        shotCount?.takeIf { it.first == folder }?.let { shotCount = folder to it.second + 1 }
                        refreshPanel()
                    }
                    done(ok)
                }
            }
        } catch (e: Exception) {
            bitmap.recycle()
            done(false)
        }
    }
}

/** [ChessPixels] readings of one Bách khoa screenshot for the fast capture, taken off the main thread. */
private class ChessFacts(
    val blankBelow: Boolean,
    val drawerArt: Boolean,
    val skillArt: Boolean,
    val saveDialog: ChessPixels.Dialog?,
    val heroGrid: Boolean
) {
    companion object {
        fun read(width: Int, height: Int, modal: Boolean, rows: (Int, IntArray) -> Unit) = ChessFacts(
            ChessPixels.blankBelow(width, height, modal, rows),
            !modal || ChessPixels.drawerArt(width, height, rows),
            !modal || ChessPixels.skillArt(width, height, rows),
            ChessPixels.saveDialog(width, height, rows),
            !modal && ChessPixels.heroGrid(width, height, rows)
        )
    }
}
