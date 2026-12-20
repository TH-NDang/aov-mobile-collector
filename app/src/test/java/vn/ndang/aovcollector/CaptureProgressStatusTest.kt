package vn.ndang.aovcollector

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureProgressStatusTest {
    @Test fun loadingNeverRemovesNativeStatusBetweenCompletedSnapshots() {
        val status = CaptureProgressStatus()
        assertEquals("Working", status.begin("run", "Working"))
        val details = "Working\nẢnh gốc: 5 đã chép · 0 đang chờ Pictures"
        assertEquals(details, status.complete("run", details))
        repeat(10) {
            assertNull(status.begin("run", "Working"))
            assertNull(status.complete("run", details))
        }
        assertNull(status.begin("run", "Next action"))
        assertEquals("Next action\nẢnh gốc: 6 đã chép", status.complete("run", "Next action\nẢnh gốc: 6 đã chép"))
    }

    @Test fun runChangeAndCloseDiscardOldCountersAndLateCallbacks() {
        val status = CaptureProgressStatus()
        status.begin("old", "Old")
        status.complete("old", "Old\nẢnh gốc: 20")
        assertEquals("New", status.begin("new", "New"))
        assertNull(status.complete("old", "Old\nẢnh gốc: 21"))
        status.clear()
        assertNull(status.complete("new", "Late result"))
        assertEquals("Reopened", status.begin("new", "Reopened"))
    }

    @Test fun newLineShowsAtOnceKeepingTheOtherLines() {
        val status = CaptureProgressStatus()
        status.begin("run", "Đang lưu ảnh…")
        status.complete("run", "Đang lưu ảnh…\nẢnh gốc: đã chép 3", "Đang lưu ảnh…")
        assertEquals("Đã lưu ảnh\nẢnh gốc: đã chép 3", status.now("run", "Đã lưu ảnh"))
        assertNull(status.now("run", "Đã lưu ảnh"))
        assertNull(status.complete("run", "Đã lưu ảnh\nẢnh gốc: đã chép 3", "Đã lưu ảnh"))
        assertEquals("Đã lưu ảnh\nẢnh gốc: đã chép 4", status.complete("run", "Đã lưu ảnh\nẢnh gốc: đã chép 4", "Đã lưu ảnh"))
        assertEquals("Mới", status.now("other", "Mới"))
    }

    @Test fun newLineWithoutAnOldOneGoesOnTop() {
        val status = CaptureProgressStatus()
        status.begin("run", "")
        status.complete("run", "Ảnh gốc: đã chép 3", "")
        assertEquals("Đã lưu ảnh\nẢnh gốc: đã chép 3", status.now("run", "Đã lưu ảnh"))
        assertEquals("Ảnh gốc: đã chép 3", status.now("run", ""))
    }
}
