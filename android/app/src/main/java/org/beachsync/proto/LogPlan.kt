package org.beachsync.proto

/** A log file in the app's folder. */
class LogFile(val name: String, val bytes: Long, val changedMs: Long)

/**
 * Which logs to clear, so Brocast doesn't fill a phone it plays on every day: a month of them or 40 MB, whichever is less. The files of one run go together,
 * oldest first, and the newest runs always stay. Only names that a run made: results (speaker-test.csv, party.csv, the saved tests, goosebumps) never go.
 * Plain Kotlin, tested in simtest; [Logs] does it.
 */
object LogPlan {
    const val KEEP_BYTES = 40_000_000L
    const val KEEP_MS = 30L * 24 * 3600 * 1000
    const val NEWEST = 5
    /** One a second for 12 hours. */
    const val THIN_AFTER = 12L * 3600
    private val RUN = Regex("(run-\\d{8}-\\d{6})-[a-z-]+\\.(?:csv|txt)|((?:ntp-vs-gps-\\d{8}-\\d{6}|testcard-\\d{10,16}))\\.csv")

    fun runOf(name: String): String? = RUN.matchEntire(name)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }

    fun toClear(files: List<LogFile>, nowMs: Long): List<String> {
        val runs = files.filter { runOf(it.name) != null }.groupBy { runOf(it.name)!! }.values.sortedByDescending { r -> r.maxOf { it.changedMs } }
        var sum = 0L
        return runs.withIndex().filter { (i, r) ->
            sum += r.sumOf { it.bytes }
            i >= NEWEST && (sum > KEEP_BYTES || nowMs - r.maxOf { it.changedMs } > KEEP_MS)
        }.flatMap { (_, r) -> r.map { it.name } }
    }
}
