package org.beachsync.proto

import java.util.Locale
import kotlin.math.abs

/*
 * Run a test (hand-off 79, BL-088 and BL-089): what each test needs, what it waits for, how it's judged, and what is saved with it.
 * Plain Kotlin, tested in simtest. TestRun.kt does the running, ui/RunATest.kt the screens.
 */

enum class TestKind(val id: String, val title: String, val maxS: Int, val about: String, val needs: List<String>, val sound: Boolean = false, val built: Boolean = true) {
    CLOCK_TRUST("clock_trust", "Clock trust", 300, "How long until Brocast trusts its clock, and from what: GPS, internet time or a nearby phone. Stops early once it's settled.",
        listOf("Satellites on", "Sky view helps", "Silent")),
    FIRST_LISTEN("first_listen", "First listen", 120, "From Play to the first sound: how long it takes, gaps, data used. Plays music, so you press Go first.",
        listOf("Sound", "Wi-Fi or mobile data"), sound = true),
    MESH("mesh", "Mesh and peers", 0, "Time to first block from another phone, and how many peers join.", listOf("Station code"), built = false),
    BY_EAR("by_ear", "Sync by ear", 0, "Two phones side by side; you rate how in step they sound.", listOf("2 phones", "Sound"), built = false),
}

enum class TestVerdict { PASS, FAIL, VOID }

/** What the phone says of itself at one moment of a test; times in seconds since the test began, NaN for "not yet" or "not known". */
class TestReading(
    val s: Double,
    /** Flowtime: whether there is any, how far out it may be, and what sets it. */
    val clock: Boolean = false, val errMs: Double = Double.NaN, val source: Source? = null,
    val ntp: Boolean = false, val ntpErrMs: Double = Double.NaN, val gps: Boolean = false, val seen: Int = 0, val used: Int = 0, val ntpMinusGpsMs: Double = Double.NaN,
    /** The music: ready to play, seconds of it ready ahead, when the first of it reached the ear, everything that has broken it so far, and why it's missing. */
    val music: Boolean = false, val aheadS: Int = 0, val heardS: Double = Double.NaN, val breaks: Long = 0, val trouble: String? = null,
    /** Bytes sent and received since the test began. */
    val bytes: Long = 0,
)

class TestStep(val label: String, val state: State, val value: String = "") { enum class State { DONE, NOW, TO_DO } }
class TestFigure(val value: String, val label: String)

/** "1:52". */
fun minSec(s: Double): String = s.toInt().coerceAtLeast(0).let { "${it / 60}:%02d".format(Locale.ROOT, it % 60) }
fun plusMinus(ms: Double) = if (ms.isNaN()) "–" else "±" + shortMs(ms)
private fun shortMs(ms: Double) = (if (abs(ms) < 9.95) "%.1f ms" else "%.0f ms").format(Locale.ROOT, ms)
fun sourceWords(s: Source?) = when (s) { Source.GPS -> "GPS"; Source.NTP -> "internet time"; Source.PEER -> "a nearby phone"; null -> "nothing" }

/** Watches one test. [update] as often as you like; [verdict] is null until the test can end. */
abstract class TestJudge {
    var verdict: TestVerdict? = null
        protected set
    /** The result in one line, and for a FAIL why. */
    var line = ""
        protected set
    var headline = ""
        protected set
    var detail = ""
        protected set
    /** Said once: the test runs, but nothing it needs has turned up. */
    var early: String? = null
        protected set
    abstract val steps: List<TestStep>
    /** As they stand, so a test that was stopped has them too. */
    abstract val figures: List<TestFigure>
    abstract fun update(r: TestReading)
    protected fun end(v: TestVerdict, words: String) { verdict = v; line = words }

    companion object {
        fun of(k: TestKind): TestJudge = if (k == TestKind.FIRST_LISTEN) FirstListenJudge() else ClockTrustJudge()
        /** The first step that isn't done is the one it's on. */
        fun list(vararg s: Triple<String, Boolean, String>): List<TestStep> {
            val now = s.indexOfFirst { !it.second }
            return s.mapIndexed { i, (label, done, value) -> TestStep(label, if (done) TestStep.State.DONE else if (i == now) TestStep.State.NOW else TestStep.State.TO_DO, value) }
        }
    }
}

/** From no clock at all to one within [TRUST_MS] that has stayed there for [SETTLE_S]. */
class ClockTrustJudge : TestJudge() {
    private var ntpAt = Double.NaN
    private var gpsAt = Double.NaN
    private var trustedAt = Double.NaN          // since when it has been within TRUST_MS without a break
    private var trustedBy: Source? = null
    private var bestMs = Double.NaN
    private var bestBy: Source? = null
    private var last = TestReading(0.0)

    override fun update(r: TestReading) {
        if (verdict != null) return
        last = r
        if (ntpAt.isNaN() && r.ntp) ntpAt = r.s
        if (gpsAt.isNaN() && r.gps) gpsAt = r.s
        if (r.clock && !(bestMs <= r.errMs)) { bestMs = r.errMs; bestBy = r.source }
        val ok = r.clock && r.errMs < TRUST_MS
        if (!ok) trustedAt = Double.NaN else if (trustedAt.isNaN()) { trustedAt = r.s; trustedBy = r.source }
        headline = if (ok) "Trusted. Checking that it holds…" else "Waiting for a trusted clock…"
        detail = "${r.seen} satellites seen, ${r.used} used" + if (r.ntp) " · NTP ${plusMinus(r.ntpErrMs)}" else ""
        if (early == null && r.s >= EARLY_S && !r.ntp && !r.gps && r.seen == 0) early = "Nothing has answered yet: no internet time, and no satellites in view."
        if (ok && r.s - trustedAt >= SETTLE_S) end(TestVerdict.PASS, "Trusted clock from ${sourceWords(trustedBy)} at ${minSec(trustedAt)}")
        else if (r.s >= TestKind.CLOCK_TRUST.maxS) {
            if (ok) end(TestVerdict.PASS, "Trusted clock from ${sourceWords(trustedBy)} at ${minSec(trustedAt)}, still settling at the end")
            else if (bestMs.isNaN()) end(TestVerdict.FAIL, "Nothing set the clock in 5 min: no internet time and no satellites")
            else end(TestVerdict.FAIL, "No trusted clock in 5 min. The best was ${plusMinus(bestMs)}, from ${sourceWords(bestBy)}" + if (gpsAt.isNaN()) "; no time from satellites" else "")
        }
    }

    override val steps: List<TestStep> get() {
        // Internet time and satellites come in either order, and one is enough: a step that was never needed isn't in the way.
        val on = !trustedAt.isNaN()
        val held = if (on) last.s - trustedAt else 0.0
        fun first(label: String, at: Double) = TestStep(label, if (!at.isNaN()) TestStep.State.DONE else if (on) TestStep.State.TO_DO else TestStep.State.NOW, if (at.isNaN()) "" else minSec(at))
        return listOf(
            first("Internet time answered", ntpAt), first("First satellite fix", gpsAt),
            TestStep("Clock error under 5 ms", if (on) TestStep.State.DONE else if (last.clock) TestStep.State.NOW else TestStep.State.TO_DO, if (on) minSec(trustedAt) else if (last.clock) plusMinus(last.errMs) else ""),
            TestStep("Settled for 30 s", if (held >= SETTLE_S) TestStep.State.DONE else if (on) TestStep.State.NOW else TestStep.State.TO_DO, if (on) "${held.toInt()} s" else ""),
        )
    }
    override val figures get() = listOf(
        TestFigure(if (trustedAt.isNaN()) "–" else minSec(trustedAt), "to a trusted clock"),
        TestFigure(when (last.source) { null -> "none"; Source.GPS -> "GPS"; Source.NTP -> "NTP"; Source.PEER -> "peer" }, "source in charge"),
        TestFigure(plusMinus(last.errMs), if (verdict == TestVerdict.PASS) "error when settled" else "error at the end"),
        TestFigure(if (last.ntpMinusGpsMs.isNaN()) "–" else (if (last.ntpMinusGpsMs >= 0) "+" else "−") + shortMs(abs(last.ntpMinusGpsMs)), "NTP minus GPS"),
    )

    companion object { const val TRUST_MS = 5.0; const val SETTLE_S = 30.0; const val EARLY_S = 30.0 }
}

/** From Play to the first sound, then a minute of it without a gap. */
class FirstListenJudge : TestJudge() {
    private var clockAt = Double.NaN
    private var musicAt = Double.NaN
    private var heardAt = Double.NaN
    private var before = -1L                    // the breaks up to the first sound: waiting to start isn't a gap
    private var gaps = 0
    private var last = TestReading(0.0)

    override fun update(r: TestReading) {
        if (verdict != null) return
        last = r
        if (clockAt.isNaN() && r.clock) clockAt = r.s
        if (musicAt.isNaN() && r.music) musicAt = r.s
        if (heardAt.isNaN() && !r.heardS.isNaN()) heardAt = r.heardS.coerceAtLeast(0.0)
        if (!heardAt.isNaN() && r.s >= heardAt) { if (before >= 0 && r.breaks > before) gaps++; before = r.breaks }
        headline = if (heardAt.isNaN()) "Waiting for the first sound…" else if (gaps == 0) "Playing. Listening for gaps…" else "Playing. ${gapWords()} so far"
        detail = "${r.aheadS} s of music ready · ${bytes(r.bytes)} used"
        if (early == null && r.s >= EARLY_S && heardAt.isNaN()) early = "No sound yet: ${missing(r)}."
        if (heardAt.isNaN()) { if (r.s >= NO_SOUND_S) end(TestVerdict.FAIL, "No sound in a minute: ${missing(r)}") }
        else if (r.s - heardAt >= PLAY_S) {
            val at = "First sound after ${seconds(heardAt)}"
            end(if (heardAt < TARGET_S && gaps == 0) TestVerdict.PASS else TestVerdict.FAIL, at + (if (heardAt < TARGET_S) "" else ", over the 15 s target") + (if (gaps == 0) ", no gaps" else ", ${gapWords()} in a minute"))
        }
    }
    private fun missing(r: TestReading) = when { !r.clock -> "the clock isn't set"; r.trouble != null -> r.trouble; !r.music -> "there's no music ready on this phone"; else -> "the music is ready, but silent" }
    private fun gapWords() = if (gaps == 1) "1 gap" else "$gaps gaps"
    private fun seconds(s: Double) = "%.1f s".format(Locale.ROOT, s)

    override val steps: List<TestStep> get() {
        val played = if (heardAt.isNaN()) 0.0 else (last.s - heardAt).coerceAtLeast(0.0)
        return list(
            Triple("Clock ready", !clockAt.isNaN(), if (clockAt.isNaN()) "" else seconds(clockAt)), Triple("Music ready", !musicAt.isNaN(), if (musicAt.isNaN()) "" else seconds(musicAt)),
            Triple("First sound", !heardAt.isNaN(), if (heardAt.isNaN()) "" else seconds(heardAt)), Triple("Played for a minute", played >= PLAY_S, if (heardAt.isNaN()) "" else "${played.toInt()} s"),
        )
    }
    override val figures get() = listOf(
        TestFigure(if (heardAt.isNaN()) "–" else seconds(heardAt), "to the first sound"), TestFigure(if (heardAt.isNaN()) "–" else "$gaps", "gaps"),
        TestFigure(bytes(last.bytes), "data used"), TestFigure("${last.aheadS} s", "music ready ahead"),
    )

    companion object {
        const val TARGET_S = 15.0; const val NO_SOUND_S = 60.0; const val PLAY_S = 60.0; const val EARLY_S = 20.0
        fun bytes(b: Long) = if (b < 0) "–" else if (b < 100_000) "${b / 1000} kB" else "%.1f MB".format(Locale.ROOT, b / 1e6)
    }
}

// ---- Before you start (§2) ----

enum class Light { OK, NOTE, STOP }
enum class TestFix(val word: String) { LOCATION_ON("Turn on"), ALLOW_LOCATION("Allow"), SATELLITES("Turn on"), BACKGROUND("Allow"), BATTERY("Open"), VOLUME("Turn up"), STOP_MUSIC("Stop") }

/** [void]: how a result says it if the test was started anyway. [hard]: this one can't be started past. */
class CheckRow(val label: String, val detail: String, val light: Light = Light.OK, val fix: TestFix? = null, val void: String = "", val hard: Boolean = false)

class PhoneFacts(
    val locationOn: Boolean, val fine: Boolean, val coarse: Boolean, val satellites: Boolean, val background: Boolean, val batteryExempt: Boolean, val testFeatures: Boolean,
    val volumePct: Int, val usedMb: Double, val freeMb: Long, val network: String?, val playing: Boolean, val sets: Int, val output: String,
)

/** Only the rows [k] needs. First listen looks at sound, volume and network and mends nothing that it measures. */
fun checksFor(k: TestKind, f: PhoneFacts): List<CheckRow> = buildList {
    if (f.playing) add(CheckRow("Music", if (k.sound) "Playing: this test starts it itself" else "Playing: this test starts the clock again, so it has to be off", Light.STOP, TestFix.STOP_MUSIC, "music was playing", hard = true))
    val volume = "${f.volumePct} %"
    if (k == TestKind.FIRST_LISTEN) {
        add(CheckRow("Sound", "Comes out of: ${f.output}"))
        add(when { f.volumePct == 0 -> CheckRow("Media volume", "0: you wouldn't hear it", Light.STOP, TestFix.VOLUME, "the volume was 0")
            f.volumePct > 70 -> CheckRow("Media volume", "$volume: loud", Light.NOTE); else -> CheckRow("Media volume", volume) })
        add(when { f.network != null -> CheckRow("Network", "${f.network} · either is fine")
            f.sets > 0 -> CheckRow("Network", "None: it plays what's on this phone", Light.NOTE); else -> CheckRow("Network", "None, and no music on this phone", Light.STOP, void = "there was no network and no music on the phone") })
    } else {
        add(when { !f.fine && !f.coarse -> CheckRow("Location", "Not allowed for Brocast", Light.STOP, TestFix.ALLOW_LOCATION, "location wasn't allowed")
            !f.fine -> CheckRow("Location", "Approximate: satellite time needs precise", Light.STOP, TestFix.ALLOW_LOCATION, "location was approximate")
            !f.locationOn -> CheckRow("Location", "Off for the whole phone", Light.STOP, TestFix.LOCATION_ON, "location was off"); else -> CheckRow("Location", "On, precise") })
        add(if (f.satellites) CheckRow("Satellites", "On") else CheckRow("Satellites", "Off in Settings › Time", Light.STOP, TestFix.SATELLITES, "satellites were off"))
        add(if (f.background) CheckRow("Location while in background", "Allowed") else CheckRow("Location while in background", "Not allowed · the test's own notice should be enough", Light.NOTE, TestFix.BACKGROUND))
        add(if (f.batteryExempt) CheckRow("Battery optimisation", "Brocast is exempt") else CheckRow("Battery optimisation", "On · fine while the screen is on", Light.NOTE, TestFix.BATTERY))
        add(if (f.testFeatures) CheckRow("Test features", "On") else CheckRow("Test features", "Off", Light.NOTE))
        add(CheckRow("Media volume", "$volume · this test makes no sound"))
        add(if (f.network != null) CheckRow("Network", "${f.network} · either is fine") else CheckRow("Network", "None: only satellites can set the clock", Light.NOTE))
    }
    add(if (f.freeMb < 50) CheckRow("Storage", "Only ${f.freeMb} MB free on this phone", Light.STOP, void = "the phone was nearly full") else CheckRow("Storage", "${mb(f.usedMb)} of $TESTS_MB MB used · oldest test goes if full"))
}

/** The reason on a test that was started past red rows, or null when nothing was wrong. */
fun startedAnyway(rows: List<CheckRow>): String? = rows.filter { it.light == Light.STOP }.map { it.void }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { it.joinToString(", ") + " at start (Started anyway)" }

// ---- Where were you? (§4) ----

class Question(val id: String, val title: String, val options: List<String>)
val TEST_QUESTIONS = listOf(
    Question("where", "Where", listOf("Outdoors", "By a window", "Indoors", "In a vehicle", "Shielded room")), Question("sky", "Sky view", listOf("Clear", "Partly", "Blocked")),
    Question("network", "Network", listOf("Wi-Fi", "Mobile data", "None")), Question("phone", "Phone was", listOf("In hand", "On a table", "In a pocket", "In a bag")),
    Question("power", "Power", listOf("Plugged in", "On battery")), Question("output", "Listening on", listOf("Phone speaker", "Headphones", "External speaker")),
)
val TEST_TAGS = listOf("gap", "stutter", "late start", "confusing", "drain", "hot", "great")

/** "By a window · partly blocked sky · Wi-Fi · on a table · late start". */
fun conditions(answers: Map<String, String>, tags: List<String>): String = listOfNotNull(
    answers["where"], answers["sky"]?.let { when (it) { "Clear" -> "clear sky"; "Partly" -> "partly blocked sky"; else -> "blocked sky" } },
    answers["network"]?.let { if (it == "None") "no network" else if (it == "Wi-Fi") it else it.lowercase() }, answers["phone"]?.lowercase(), answers["power"]?.lowercase(),
).plus(tags).joinToString(" · ").replaceFirstChar { it.uppercase() }

// ---- What is kept (§5, §6) ----

const val TESTS_MB = 20
private fun mb(x: Double) = if (x < 9.95) "%.1f".format(Locale.ROOT, x) else "%.0f".format(Locale.ROOT, x)

/** One saved test. [id] is its folder's name; a [verdict] of null means it's still running, or the app closed under it. */
data class TestRecord(
    val id: String, val kind: String, val startMs: Long, val lengthS: Double = 0.0, val verdict: TestVerdict? = null, val line: String = "", val reason: String? = null,
    val figures: List<Pair<String, String>> = emptyList(), val answers: Map<String, String> = emptyMap(), val rating: Int? = null, val tags: List<String> = emptyList(), val note: String = "",
    val early: String? = null, val steps: List<Pair<String, String>> = emptyList(), val phone: Map<String, String> = emptyMap(), val settings: Map<String, String> = emptyMap(),
    val checks: List<Triple<String, String, String>> = emptyList(), val override: Boolean = false,
) {
    val title get() = TestKind.entries.firstOrNull { it.id == kind }?.title ?: kind
    val answered get() = answers.isNotEmpty() || rating != null || tags.isNotEmpty() || note.isNotEmpty()

    fun json(): String = json(linkedMapOf(
        "v" to 1, "id" to id, "type" to kind, "start_ms" to startMs, "length_s" to lengthS, "verdict" to verdict?.name, "line" to line, "reason" to reason,
        "figures" to figures.map { linkedMapOf("value" to it.first, "label" to it.second) }, "steps" to steps.map { linkedMapOf("label" to it.first, "value" to it.second) },
        "answers" to answers, "rating" to rating, "tags" to tags, "note" to note, "early_warning" to early, "phone" to phone, "settings" to settings,
        "preflight" to checks.map { linkedMapOf("row" to it.first, "light" to it.second, "detail" to it.third) }, "preflight_override" to override,
    )) + "\n"

    /** The result card as text. [when_]: its date and time in words. */
    fun summary(when_: String): String = buildString {
        appendLine("${title.uppercase()} · $when_" + (rating?.let { " · $it/5" } ?: ""))
        appendLine("${verdict?.name ?: "RUNNING"}  $line")
        reason?.let { appendLine("VOID: $it") }
        early?.let { appendLine("EARLY-WARN: $it") }
        for ((v, l) in figures) appendLine("  $v  $l")
        for ((l, v) in steps) appendLine("  - $l${if (v.isEmpty()) ": not reached" else ": $v"}")
        conditions(answers, tags).takeIf { it.isNotEmpty() }?.let { appendLine(it) }
        if (note.isNotEmpty()) appendLine("Note: $note")
        appendLine(phone.entries.joinToString(" · ") { "${it.key} ${it.value}" })
        appendLine("Files: sessions/$id/")
    }

    companion object {
        /** Values: null, numbers, true and false, text, lists and maps. */
        fun json(v: Any?): String = when (v) {
            null -> "null"
            is Double -> if (v.isNaN() || v.isInfinite()) "null" else v.toString()
            is Number, is Boolean -> v.toString()
            is Map<*, *> -> v.entries.joinToString(",", "{", "}") { json(it.key.toString()) + ":" + json(it.value) }
            is List<*> -> v.joinToString(",", "[", "]") { json(it) }
            else -> buildString {
                append('"')
                for (c in v.toString()) when { c == '"' || c == '\\' -> append('\\').append(c); c == '\n' -> append("\\n"); c < ' ' -> append("\\u%04x".format(c.code)); else -> append(c) }
                append('"')
            }
        }
    }
}

/** Which tests go so the rest fit in [cap] bytes: the oldest first, never the newest. [tests]: name and size, oldest first. */
fun testsToDrop(tests: List<Pair<String, Long>>, cap: Long = TESTS_MB * 1_000_000L): List<String> {
    var total = tests.sumOf { it.second }
    val out = ArrayList<String>()
    for ((name, size) in tests.dropLast(1)) { if (total <= cap) break; out.add(name); total -= size }
    return out
}
