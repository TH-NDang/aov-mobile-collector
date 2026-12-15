package vn.ndang.aovcollector

import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * The goings of one run: its start, then each Tiếp tục after a pause and each reopening after Dừng. A run keeps one
 * folder layout however often it stops, so what a going added is told by when its files were written. A top folder of
 * the run (a hero, a table…) goes whole with the going that wrote its newest picture, so a hero a pause cut comes with
 * the going that finished it, never split. Loose pictures, at the run's top or in its record of the way into the game,
 * go one by one. The run's own records (run.json, pro-progress.json, events.txt…) come with every part, so a part can
 * be read without the others.
 */
object RunSessions {
    /** Starts to tell apart: a run.json start and the events.txt line written with it fall within this. */
    private const val SAME_START_MS = 5_000L

    private val startNotes = setOf("Bắt đầu lượt", "Tiếp tục")

    /**
     * The part of a run one going wrote: [number] counts the goings that wrote anything, from 1; [start] is when it
     * began; [from] and [to] the first and last time it wrote; [folders] the top folders it owns; [loose] its loose
     * pictures.
     */
    class Part(val number: Int, val start: Long, val from: Long, val to: Long, val folders: List<File>, val loose: List<File>) {
        val photos: Int by lazy { folders.sumOf { dir -> dir.walkTopDown().count { GamePhotoImport.isImage(it) } } + loose.size }
        val bytes: Long by lazy {
            (folders.flatMap { dir -> dir.walkTopDown().filter { it.isFile }.toList() } + loose).sumOf { it.length() }
        }

        /** Whether [file], a top folder or loose picture of the run, is in this part. */
        fun has(file: File) = file in folders || file in loose
    }

    /** Notes in run.json that a going began at [at]. */
    fun record(run: File, at: Long) {
        val file = File(run, "run.json")
        val record = try {
            JSONObject(file.readText())
        } catch (_: Exception) {
            JSONObject()
        }
        val starts = record.optJSONArray("sessions") ?: JSONArray().also { record.put("sessions", it) }
        starts.put(at)
        run.mkdirs()
        file.writeText(record.toString(2))
    }

    /**
     * When each going began, in order: the times run.json holds, with the start and Tiếp tục lines of events.txt for
     * runs, or goings, from before run.json held them.
     */
    fun starts(run: File): List<Long> {
        val record = try {
            JSONObject(File(run, "run.json").readText())
        } catch (_: Exception) {
            JSONObject()
        }
        val kept = record.optJSONArray("sessions")?.let { a -> (0 until a.length()).map { a.optLong(it) }.filter { it > 0 } }.orEmpty()
        val logged = try {
            logged(File(run, "events.txt").readText(), record.optLong("createdAt").takeIf { it > 0 } ?: run.lastModified())
        } catch (_: Exception) {
            emptyList()
        }
        val all = (kept + logged).sorted()
        val out = ArrayList<Long>()
        for (t in all) if (out.isEmpty() || t - out.last() >= SAME_START_MS) out += t
        return out
    }

    /**
     * Start and Tiếp tục times in [events] ("dd/MM HH:mm:ss · bước 3 · Tiếp tục"), which carry no year: the year of
     * [created], moved on a year when a line falls more than a day before the one above it.
     */
    internal fun logged(events: String, created: Long): List<Long> {
        val format = SimpleDateFormat("yyyy dd/MM HH:mm:ss", Locale.US)
        var year = Calendar.getInstance().apply { timeInMillis = created }.get(Calendar.YEAR)
        val out = ArrayList<Long>()
        var last = 0L
        for (line in events.lineSequence()) {
            val bits = line.split(" · ")
            if (bits.size < 3) continue
            var t = try {
                format.parse("$year ${bits[0].trim()}")?.time
            } catch (_: Exception) {
                null
            } ?: continue
            if (last > 0 && t < last - 86_400_000L) {
                year++
                t = format.parse("$year ${bits[0].trim()}")?.time ?: continue
            }
            last = t
            if (bits.drop(2).joinToString(" · ").trim() in startNotes) out += t
        }
        return out
    }

    /**
     * The parts of [run], oldest first, only of goings that wrote a picture. Fewer than two when the run never went
     * on after a pause, or every later going only finished what an earlier one began.
     */
    fun parts(run: File, starts: List<Long> = starts(run)): List<Part> {
        val children = run.listFiles().orEmpty()

        fun going(t: Long) = if (starts.isEmpty()) 0 else maxOf(0, starts.indexOfLast { it <= t })
        val folders = HashMap<Int, MutableList<File>>()
        val loose = HashMap<Int, MutableList<File>>()
        val times = HashMap<Int, MutableList<Long>>()

        fun take(g: Int, file: File, t: Long) {
            times.getOrPut(g) { ArrayList() } += t
            if (file.isDirectory) folders.getOrPut(g) { ArrayList() } += file else loose.getOrPut(g) { ArrayList() } += file
        }
        for (child in children) {
            when {
                child.isDirectory && child.name == GameEntry.TRACE_DIR -> {}
                child.isDirectory -> {
                    val files = child.walkTopDown().filter { it.isFile && CaptureExports.include(it) }.toList()
                    val newest =
                        (files.filter { GamePhotoImport.isImage(it) }.ifEmpty { files }).maxOfOrNull { it.lastModified() } ?: continue
                    take(going(newest), child, newest)
                }
                GamePhotoImport.isImage(child) -> take(going(child.lastModified()), child, child.lastModified())
            }
        }
        // Pictures of the way into the game make no part on their own: those of a going that wrote nothing else led to
        // the next going that did, or else to the last one.
        val written = times.keys.sorted()
        File(run, GameEntry.TRACE_DIR).walkTopDown().filter { GamePhotoImport.isImage(it) }.forEach {
            val g = going(it.lastModified())
            take(if (g in written || written.isEmpty()) g else written.firstOrNull { w -> w > g } ?: written.last(), it, it.lastModified())
        }
        val byName = compareBy<File>({ RankingCaptureFiles.sortKey(it.name) }, { it.name })
        return times.keys.sorted().mapIndexed { i, g ->
            Part(
                i + 1,
                starts.getOrNull(g) ?: times.getValue(g).min(),
                times.getValue(g).min(),
                times.getValue(g).max(),
                folders[g].orEmpty().sortedWith(byName),
                loose[g].orEmpty().sortedWith(byName)
            )
        }
    }

    /** The run's own records, which every part brings along: files at its top and in its way-into-the-game folder. */
    fun records(run: File): List<File> = (run.listFiles().orEmpty().toList() + File(run, GameEntry.TRACE_DIR).listFiles().orEmpty())
        .filter { it.isFile && !GamePhotoImport.isImage(it) && CaptureExports.include(it) }

    /** Every file to export for [chosen] parts of [run]: their folders whole, their loose pictures, and the run's records. */
    fun files(run: File, chosen: List<Part>): List<File> = (
        records(run) + chosen.flatMap { part ->
            part.folders.flatMap { dir -> dir.walkTopDown().filter { it.isFile }.toList() } + part.loose
        }
        ).filter(CaptureExports::include).distinctBy { it.path }

    /** A ZIP name for [chosen] parts of [run], for example "aov-pro-builds-20261212-005804-877-lan-2-3.zip". */
    fun zipName(run: File, chosen: List<Part>) = "aov-" + run.name + "-lan-" + chosen.map { it.number }.sorted().joinToString("-") + ".zip"

    /** "12/12 08:34 → 09:21", the day once when both ends fall on it. */
    fun span(part: Part): String {
        val day = SimpleDateFormat("dd/MM", Locale.getDefault())
        val time = SimpleDateFormat("HH:mm", Locale.getDefault())
        val from = minOf(part.start, part.from)
        return day.format(from) + " " + time.format(from) + " → " +
            (if (day.format(from) == day.format(part.to)) "" else day.format(part.to) + " ") + time.format(part.to)
    }
}
