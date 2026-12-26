// What the bar-length finder (SetBars.kt, BL-018) makes of real sets. Pull <id>.beats, <id>.f32 and <id>.bass from a phone's files/library into DIR (no
// audio), compile this with $P/SetBars.kt, $P/SetBeats.kt, $P/BeatGrid.kt and $P/BeatDetector.kt as SimTest.kt's header shows, and run:
//   java -cp ... BarLengthsKt DIR
// EARLY-FAIL: a set known to be in 4 throughout that gets a stretch in 3, 5, 6 or 7.
import org.beachsync.proto.*
import java.io.File

private fun floats(f: File): FloatArray {
    val b = java.nio.ByteBuffer.wrap(f.readBytes()).asFloatBuffer()   // big-endian, as DataOutputStream writes them
    return FloatArray(b.remaining()) { b.get(it) }
}

private fun clock(sample: Long) = (sample / 48000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }

fun main(args: Array<String>) {
    val sets = File(args.firstOrNull() ?: ".").listFiles().orEmpty().filter { it.name.endsWith(".beats") }.sortedBy { it.name }
    if (sets.isEmpty()) { println("EARLY-FAIL: bar-lengths: no .beats files in ${args.firstOrNull()}"); return }
    for (f in sets) {
        val id = f.name.removeSuffix(".beats"); val feat = File(f.parent, "$id.f32"); val bass = File(f.parent, "$id.bass")
        val grid = SetBeats.decode(f.readText(), anyVersion = true)
        if (grid == null || !feat.exists() || !bass.exists()) { println("EARLY-WARN: $id: ${if (grid == null) "its beats can't be read" else "no .f32 or .bass beside it"}"); continue }
        val b = SetBars.find(grid, floats(feat), floats(bass))
        println("$id: ${grid.windows.size} windows, ${b.spans.count { it.metre > 0 }} stretches, ${b.spans.count { it.odd >= 0 }} odd bars of ${grid.windows.count { it?.realigned == true }} moves, ${b.unsure.size} unsure")
        for (s in b.spans) println("   ${clock(s.from)} to ${clock(s.to)}: " + if (s.odd >= 0) "one bar of ${s.beats[s.odd]} at ${clock(s.starts[s.odd])}" else "${s.starts.size} bars of ${s.metre}, confidence %.2f".format(s.confidence))
        for (u in b.unsure) println("   ${clock((u.first * 8L + 4) * 48000)} to ${clock((u.last * 8L + 12) * 48000)}: unsure")
    }
}
