package vn.ndang.aovcollector

import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunSessionsTest {
    private val captures = Files.createTempDirectory("captures").toFile()
    private val run = File(captures, "pro-builds-20261212-005804-877").apply { mkdirs() }
    private val full = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val line = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)

    private fun at(text: String) = full.parse(text)!!.time

    private fun file(path: String, time: Long, text: String = "x") = File(run, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
        setLastModified(time)
    }

    private fun events(vararg lines: Pair<Long, String>) =
        lines.joinToString("") { (t, text) -> line.format(t) + " · bước 1 · " + text + "\n" }

    @Test fun eventsGiveTheStartAndTiepTucLinesOnly() {
        val text = events(
            at("2026-12-12 00:58:04") to "Bắt đầu lượt",
            at("2026-12-12 02:00:56") to "Tạm dừng: Pro đã dừng; xử lý rồi bấm Tiếp tục",
            at("2026-12-12 08:23:05") to "Tiếp tục",
            at("2026-12-12 08:23:06") to "Mở lại lượt đã kết thúc trước khi xong; chạy tiếp từ chỗ đã dừng"
        )
        assertEquals(listOf(at("2026-12-12 00:58:04"), at("2026-12-12 08:23:05")), RunSessions.logged(text, at("2026-12-12 00:58:04")))
    }

    @Test fun eventsWithoutAYearGoOnIntoTheNextYear() {
        val text = events(at("2026-12-31 23:50:00") to "Bắt đầu lượt", at("2027-01-01 00:10:00") to "Tiếp tục")
        assertEquals(listOf(at("2026-12-31 23:50:00"), at("2027-01-01 00:10:00")), RunSessions.logged(text, at("2026-12-31 23:49:00")))
    }

    @Test fun aStartInRunJsonAndItsEventsLineAreOneGoing() {
        val first = at("2026-12-12 00:58:04")
        val second = at("2026-12-12 08:34:57") + 420
        file("events.txt", second, events(first to "Bắt đầu lượt", second to "Bắt đầu lượt"))
        file("run.json", second, JSONObject().put("createdAt", first).put("sessions", JSONArray().put(second)).toString())
        assertEquals(listOf(first, second - 420), RunSessions.starts(run))
    }

    @Test fun recordAddsToTheStartsRunJsonKeeps() {
        file("run.json", 0, JSONObject().put("state", "paused").toString())
        RunSessions.record(run, 1_000L)
        RunSessions.record(run, 90_000L)
        val record = JSONObject(File(run, "run.json").readText())
        assertEquals("paused", record.getString("state"))
        assertEquals(listOf(1_000L, 90_000L), RunSessions.starts(run).filter { it < 100_000L })
    }

    /** Three goings of a Đề cử Pro: heroes 1-3, one picture of the way in, then hero 3 finished and hero 4. */
    private fun proRun(): List<Long> {
        val starts = listOf(at("2026-12-12 00:58:04"), at("2026-12-12 01:59:00"), at("2026-12-12 08:23:05"), at("2026-12-12 08:34:57"))
        file("run.json", starts[3], JSONObject().put("createdAt", starts[0]).put("sessions", JSONArray(starts)).toString())
        file("events.txt", starts[3])
        file("pro-progress.json", starts[3] + 60_000)
        file("macro.json", starts[0])
        file("pictures-session.json", starts[3])
        file("pro-001/pro-001-1.png", starts[0] + 60_000)
        file("pro-001/pro-001-1-ngoc.png", starts[0] + 61_000)
        file("pro-002/pro-002-1.png", starts[0] + 120_000)
        file("pro-003/pro-003-1.png", starts[0] + 180_000)
        // The second going found the screen it did not know and wrote only that.
        file("0001-entry-unknown.png", starts[2] + 30_000)
        file("buoc-vao-game/0001.png", starts[0] + 10_000)
        // A going that only tried the way in: its pictures go with the next going that wrote something.
        file("buoc-vao-game/0001b.png", starts[1] + 5_000)
        file("buoc-vao-game/0002.png", starts[3] + 10_000)
        file("buoc-vao-game/steps.jsonl", starts[3] + 10_000)
        file("pro-003/pro-003-2.png", starts[3] + 30_000)
        // Named again after the run: a rewritten hero.json does not move a folder to the last going.
        file("pro-002/hero.json", starts[3] + 90_000)
        file("pro-004/pro-004-1.png", starts[3] + 60_000)
        return starts
    }

    @Test fun aFolderGoesWholeWithTheGoingOfItsNewestPicture() {
        val starts = proRun()
        val parts = RunSessions.parts(run)
        assertEquals(listOf(1, 2, 3), parts.map { it.number })
        assertEquals(listOf(starts[0], starts[2], starts[3]), parts.map { it.start })
        assertEquals(listOf("pro-001", "pro-002"), parts[0].folders.map { it.name })
        assertEquals(listOf("0001.png"), parts[0].loose.map { it.name })
        assertEquals(emptyList<String>(), parts[1].folders.map { it.name })
        assertEquals(setOf("0001-entry-unknown.png", "0001b.png"), parts[1].loose.map { it.name }.toSet())
        assertEquals(listOf("pro-003", "pro-004"), parts[2].folders.map { it.name })
        assertEquals(listOf("0002.png"), parts[2].loose.map { it.name })
        assertEquals(4, parts[2].photos)
        assertTrue(parts[2].has(File(run, "pro-003")))
        assertFalse(parts[2].has(File(run, "pro-001")))
        assertEquals(starts[3] + 10_000, parts[2].from)
        assertEquals(starts[3] + 60_000, parts[2].to)
    }

    @Test fun aPartBringsTheRunsRecordsButNoPrivateJournal() {
        proRun()
        val last = RunSessions.parts(run).last()
        val names = RunSessions.files(run, listOf(last)).map { it.relativeTo(run).invariantSeparatorsPath }.toSet()
        assertEquals(
            setOf(
                "run.json", "events.txt", "pro-progress.json", "macro.json", "buoc-vao-game/steps.jsonl",
                "pro-003/pro-003-1.png", "pro-003/pro-003-2.png", "pro-004/pro-004-1.png", "buoc-vao-game/0002.png"
            ),
            names
        )
        assertEquals("aov-pro-builds-20261212-005804-877-lan-2-3.zip", RunSessions.zipName(run, RunSessions.parts(run).drop(1).reversed()))
    }

    @Test fun aRunThatNeverWentOnIsOnePart() {
        val start = at("2026-12-12 00:58:04")
        file("run.json", start, JSONObject().put("createdAt", start).put("sessions", JSONArray().put(start)).toString())
        file("pro-001/pro-001-1.png", start + 60_000)
        file("pro-002/pro-002-1.png", start + 120_000)
        assertEquals(1, RunSessions.parts(run).size)
    }
}
