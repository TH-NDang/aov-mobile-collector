package vn.ndang.aovcollector

/** Keep the complete status visible while its next disk snapshot is loading. Main-thread owned. */
internal class CaptureProgressStatus {
    private var run: String? = null
    private var text = ""

    /** The run's own line, the first line of [text] when not blank. */
    private var line = ""

    fun begin(nextRun: String, line: String): String? {
        if (run == nextRun) return null
        run = nextRun
        text = line
        this.line = line
        return line
    }

    /** A new line of the run at once, keeping the other lines of the last snapshot until the next one. */
    fun now(nextRun: String, line: String): String? {
        if (run != nextRun) return begin(nextRun, line)
        val rest = if (this.line.isNotBlank() && text.startsWith(this.line)) text.removePrefix(this.line).removePrefix("\n") else text
        val next = listOf(line, rest).filter { it.isNotBlank() }.joinToString("\n")
        this.line = line
        if (next == text) return null
        text = next
        return next
    }

    fun complete(snapshotRun: String, details: String, line: String? = null): String? {
        if (run != snapshotRun) return null
        if (line != null) this.line = line
        if (text == details) return null
        text = details
        return details
    }

    fun clear() {
        run = null
        text = ""
        line = ""
    }
}
