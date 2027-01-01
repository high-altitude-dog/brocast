// Desktop tests of the app's pure timing code: NTP parsing, the GPS and NTP fits, and the playout loop.
// Needs the Kotlin compiler (kotlinc) and the Android SDK's android.jar. From the app folder:
//   P=android/app/src/main/java/org/beachsync/proto; J=$ANDROID_HOME/platforms/android-35/android.jar
//   kotlinc -cp $J -d /tmp/simtest simtest/SimTest.kt simtest/Stubs.kt $P/CoHostPlan.kt $P/FireflyPlan.kt $P/RoundPlan.kt $P/ClockRound.kt $P/NamePlan.kt $P/TalkPlan.kt $P/TidePlan.kt $P/BtcPlan.kt $P/MoonPlan.kt $P/SunPlan.kt $P/CablePlan.kt $P/CarPlan.kt $P/HidePlan.kt $P/MovePlan.kt $P/Flow.kt $P/Renderer.kt $P/Woofer.kt $P/SpeakerGuardLogic.kt $P/NtpClient.kt $P/NtpRound.kt $P/NtpRank.kt $P/NtpSettings.kt $P/CsvLog.kt $P/Events.kt $P/Nudge.kt $P/FetchPlan.kt $P/Calibration.kt $P/PartyPlan.kt $P/PeoplePlan.kt $P/PencilPlan.kt $P/SoundPlan.kt $P/OpusBlock.kt $P/LibraryPlan.kt $P/BeatGrid.kt $P/SetBeats.kt $P/SetBars.kt $P/Nym.kt $P/BenchReset.kt $P/Sun.kt $P/Moon.kt $P/Tides.kt $P/SkyDay.kt $P/Orbits.kt $P/PeerVote.kt $P/OwnStationPlan.kt $P/PosterPlan.kt $P/EventPlan.kt $P/PostPlan.kt $P/SharePlan.kt $P/DesignPlan.kt $P/JumboPlan.kt $P/Noise.kt $P/MeshAir.kt $P/JoinPlan.kt $P/CardPlan.kt $P/PlacePlan.kt $P/SourcePlan.kt $P/GooseLog.kt $P/TestPlan.kt $P/PlayerFace.kt $P/DockPlan.kt $P/MeshFace.kt $P/Adjudication.kt $P/MessagePlan.kt $P/StopPlan.kt $P/PrivacyPlan.kt $P/CsvLog.kt $P/LogPlan.kt $P/LockFace.kt $P/Resample.kt $P/SpeakerPlan.kt $P/FloodPlan.kt $P/PlacingPlan.kt $P/LookPlan.kt $P/FitPlan.kt $P/HoldLearnPlan.kt $P/HoldTilePlan.kt $P/CityPlan.kt
//   java -cp /tmp/simtest:$J:<kotlinc folder>/lib/kotlin-stdlib.jar SimTestKt   (kotlinc 2.4.20 is at ~/kotlinc-2.4.20/kotlinc, 5 Dec 2026)
import org.beachsync.proto.*
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

var failures = 0
fun check(ok: Boolean, what: String) { println((if (ok) "  ok   " else "  FAIL ") + what); if (!ok) failures++ }

fun putU32(p: ByteArray, i: Int, v: Long) { for (k in 0..3) p[i + k] = ((v ushr (24 - 8 * k)) and 0xff).toByte() }
fun putNtp(p: ByteArray, i: Int, unixNs: Long) {
    val sec = Math.floorDiv(unixNs, 1_000_000_000L)
    val ns = Math.floorMod(unixNs, 1_000_000_000L)
    putU32(p, i, sec + 2_208_988_800L)
    putU32(p, i + 4, ((ns shl 32) + 500_000_000L) / 1_000_000_000L)
}

fun testBenchReset() {
    println("Bench reset after reboot")
    check(!BenchReset.shouldReset(5, 5), "same boot count: no reset")
    check(BenchReset.shouldReset(6, 5), "new boot count: reset")
    check(!BenchReset.shouldReset(6, -1), "no last-seen value: no reset")
    check(!BenchReset.shouldReset(-1, 5), "boot count unavailable: no reset")
    check(BenchReset.KEYS.containsAll(listOf("policy", "channel", "pitch", "lag", "url")) && "satellites" !in BenchReset.KEYS && "nym" !in BenchReset.KEYS && "station" !in BenchReset.KEYS, "keys cover the bench, not identity or station")
}

fun testPeerVote() {
    println("Borrowed time: whose to believe")
    val sec = 1_000_000_000L
    val x = 1_761_955_200L * sec
    fun heard(who: String, boot: Long, errMs: Double, boundMs: Double) = PeerVote.Heard(who, who, (0 until 4).map { NtpFitter.Sample(boot + it * 5_000_000L, x + (errMs * 1e6).toLong(), boundMs * 1e6) })
    val wall = x + 300_000_000L   // the phone's own clock, 0.3 s off
    val v = PeerVote()
    check(v.pick(100 * sec, wall) == null, "nobody heard: no time")
    v.hear(heard("liar", 100 * sec, 5000.0, 0.1))
    val one = v.pick(100 * sec, wall)!!
    check(one.of == 1 && one.from.who == "liar", "one neighbour: it's believed, and marked as the only one")
    check(abs(v.take(one)!!.utcAt(100 * sec) - 100 * sec - x - 5 * sec) < 1000, "its time is used")
    v.hear(heard("a", 101 * sec, 1.0, 4.0)); v.hear(heard("b", 102 * sec, -1.0, 2.5))
    val p = v.pick(102 * sec, wall)!!
    check(p.of == 3 && p.agree == 2 && p.from.who == "b", "three, one 5 s out: the middle, and the more precise of those that fit it (${p.from.who}, ${p.agree} of ${p.of})")
    val fit = v.take(p)!!
    check(abs(fit.utcAt(102 * sec) - 102 * sec - x) < 2_000_000L, "the wrong time is dropped, not averaged in")
    check(v.take(v.pick(103 * sec, wall)!!) === v.fit, "the same answer again adds nothing")
    v.hear(heard("liar", 170 * sec, 5000.0, 0.1))
    val alone = v.pick(170 * sec, wall)!!
    check(alone.of == 1 && v.take(alone) == null && abs(v.fit!!.utcAt(170 * sec) - 170 * sec - x) < 10_000_000L, "left alone with the liar, the phone keeps the time two agreed on")
    val two = PeerVote()
    two.hear(heard("liar", 100 * sec, 5000.0, 0.1)); two.hear(heard("a", 100 * sec, 1.0, 4.0))
    check(two.pick(100 * sec, wall)!!.let { it.from.who == "a" && it.agree == 1 }, "two that disagree: the one nearer the phone's own clock")
}

/** A bare { or } in a pattern: the desktop's Java takes it, Android's engine throws. It hid every set's sections on the phones until 26 Dec 2026. Null if fine. */
fun barePattern(p: String): Boolean {
    var i = 0; var set = 0; var count = false
    while (i < p.length) {
        when (p[i]) {
            '\\' -> i++
            '[' -> set++
            ']' -> if (set > 0) { if (p[i - 1] != '[') set-- }
            '{' -> if (set == 0) { if (p.getOrNull(i + 1)?.isDigit() != true) return true; count = true }
            '}' -> if (set == 0) { if (!count) return true; count = false }
        }
        i++
    }
    return false
}

fun testPatterns() {
    fun check(what: String, ok: Boolean) = check(ok, what)
    check("patterns: the finder", barePattern("\\{[^}]*}") && !barePattern("a]") && !barePattern("\\{[^}]*\\}") && !barePattern("[0-9a-f]{64}") && !barePattern("[^\\]]*\\]") && !barePattern("[a-z]{1,63}$"))
    val lit = Regex("Regex\\((?:\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\]|\\\\.)*)\")")
    val all = java.io.File("android/app/src/main/java").walk().filter { it.extension == "kt" }.flatMap { f ->
        lit.findAll(f.readText()).map { m -> f.name to (if (m.groups[1] != null) m.groupValues[1] else m.groupValues[2].replace("\\\\", "\\").replace("\\\"", "\"")) }
    }.toList()
    val bad = all.filter { barePattern(it.second) }
    check("patterns: none of the ${all.size} in the app has a bare brace that Android refuses", all.size > 30 && bad.isEmpty()); bad.forEach { println("       ${it.first}: ${it.second}") }
}

fun testLogs() {
    println("Logs that end")
    var hit = ""; val was = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { t, e -> hit = "${t.name}: $e" }
    val full = java.io.File("/dev/full")   // always "no space left": as a phone that's full
    if (full.exists()) { val l = CsvLog(full, "a,b"); repeat(5000) { l.row(it, 1.5) }; val t0 = System.nanoTime(); while (!l.ended && System.nanoTime() - t0 < 2e9) Thread.sleep(5); Thread.sleep(50); l.row(1); l.close(); check(l.ended && hit.isEmpty(), "a full phone ends the log, not the app $hit") }
    val gone = CsvLog(java.io.File("/no/such/folder/a.csv"), "a"); gone.row(1); gone.close(); Thread.sleep(50)
    check(gone.ended && hit.isEmpty(), "nor does a folder that has gone $hit")
    Thread.setDefaultUncaughtExceptionHandler(was)
    val f = java.io.File.createTempFile("thin", ".csv"); val l = CsvLog(f, "n,x", 100); for (i in 1..400) l.row(i, if (i == 3) Double.NaN else 0.5); l.close(); val t0 = System.nanoTime(); while (!l.ended && System.nanoTime() - t0 < 2e9) Thread.sleep(5)
    val rows = f.readLines(); f.delete()
    check(rows[0] == "n,x" && rows[3] == "3," && rows.size in 130..132 && rows[60] == "60,0.5" && rows.last().startsWith("39"), "whole at first, then one row in ten: ${rows.size}, ${rows.last()}")

    val now = 1_790_000_000_000L; val day = 24L * 3600 * 1000
    fun run(ago: Int, mb: Double) = "run-202609%02d-101500".format(28 - ago).let { r -> listOf(LogFile("$r-status.csv", (mb * 9e5).toLong(), now - ago * day), LogFile("$r-info.txt", (mb * 1e5).toLong(), now - ago * day - 5)) }
    val kept = listOf("speaker-test.csv", "party.csv", "party-old.csv", "goosebumps.csv", "earcup-results.csv", "library.json", "run-notes.csv", "run-20260901-101500-status.csv.bak").map { LogFile(it, 90_000_000, now - 400 * day) }
    check(LogPlan.toClear(kept, now).isEmpty(), "results are never cleared")
    check(LogPlan.toClear((0..9).flatMap { run(it, 3.0) } + kept, now).isEmpty(), "30 MB of ten days stays")
    val big = LogPlan.toClear((0..9).flatMap { run(it, 6.0) } + kept, now)
    check(big.size == 8 && big.none { "0928" in it || "0923" in it } && big.any { "0919-101500-info" in it }, "past 40 MB the oldest runs go, whole: $big")
    check(LogPlan.toClear((0..3).flatMap { run(it, 90.0) }, now).isEmpty(), "the newest five stay, whatever their size")
    check(LogPlan.toClear((0..6).map { LogFile("ntp-vs-gps-2026010%d-101500.csv".format(it + 1), 10, now - (40 + it) * day) }, now).size == 2 && LogPlan.runOf("testcard-1796280631522.csv") != null, "past a month too, but for the newest five")
}

fun testPrivacy() {
    println("What leaves this phone")
    fun f(connected: Int = 2, counted: Boolean = true, standIns: Boolean = true, news: String? = "NPR", station: String? = "Third Beach", party: Boolean = true, sat: Boolean = true, react: Boolean = true, flag: Boolean = true, every: Int = 16) =
        Leaving(connected, counted, flag, standIns, news, every, 44, react, station, party, sat, "Lilac Peach Bee")
    fun all(x: Leaving) = PrivacyPlan.seen(x) + PrivacyPlan.sent(x) + PrivacyPlan.kept(x)
    fun row(x: Leaving, who: String) = all(x).single { it.who == who }
    val on = f(); val off = f(0, false, false, null, null, false, false, false, false, 0)
    check(row(on, "Other listeners’ phones").let { it.now == "2 now" && "Lilac Peach Bee" in it.what } && row(on, "News").what.contains("NPR") && row(on, "Time servers").now == "Every 16 min", "says how it stands now")
    check(row(off, "Time servers").let { it.now == "When needed" && it.on } && all(off).filter { it.on }.map { it.who } == listOf("Time servers", "The station’s chat", "The time", "Beat corrections and reports"), "everything that can be off is said to be off, and the rest isn't")
    check(row(off, "The public directory").what.contains("still see it"), "not listed isn't the same as not seen")
    check(!row(f(counted = false), "Stand-in servers").on && row(f(), "Stand-in servers").on, "no stand-in servers for a phone that isn't counted, as in the engine")
    check(all(on).size == 18 && all(off).size == 18, "no row disappears")
    val car = Leaving(0, true, false, false, null, 0, 44, false, null, false, false, null, car = true)
    check(all(car).size == 19 && all(car).single { it.who == "Your car" }.what.contains("Google"), "a car's screen is named where Brocast can show itself on one")
    val map = Leaving(0, true, false, false, null, 0, 44, false, null, false, true, null, map = true)
    check(row(map, "BTC Map").on && !row(on, "BTC Map").on && "never sent or written down" !in row(map, "Where you are").what && "never sent or written down" in row(on, "Where you are").what, "the map around you is asked for once BTC Map is on, and it says so")
    val banned = Regex("\\b(mesh|key|keys|catalog|verified|peer-to-peer|NTP|error|DHT|IP|telemetry)\\b", RegexOption.IGNORE_CASE)
    check((all(on) + all(off) + all(car) + all(map)).flatMap { listOf(it.who, it.now, it.what) }.plus(PrivacyPlan.INTRO).none { banned.containsMatchIn(it) }, "plain words only")
}

fun testStops() {
    println("When Brocast stopped by itself")
    val now = 1_790_000_000_000L; val h = 3600_000L
    fun s(ago: Long, kind: StopKind = StopKind.FAULT, up: Long = 500) = Stop(now - ago, kind, up)
    val a = s(h, StopKind.STUCK, -1)
    check(Stop.of(a.name)?.let { it.atMs == a.atMs && it.kind == a.kind && it.upS == -1L } == true && listOf("stop-1-X-1.txt", "stop-1-FAULT-1.tmp", "a", "stop--FAULT-1.txt").all { Stop.of(it) == null }, "a report's name says when, what and how long after the start")
    check(StopPlan.news(listOf(s(5 * h), s(h), s(9 * h)), 0, now)?.atMs == now - h && StopPlan.news(listOf(s(h)), now - h, now) == null && StopPlan.news(listOf(s(8 * 24 * h)), 0, now) == null && StopPlan.news(listOf(s(-h)), 0, now) == null, "the newest that isn't answered, for a week")
    check(StopPlan.beforeHome(listOf(s(60_000, up = 3), s(90_000, up = 4)), 0, now) && !StopPlan.beforeHome(listOf(s(60_000, up = 3), s(90_000, up = 40)), 0, now) && !StopPlan.beforeHome(listOf(s(60_000, up = 3), s(700_000, up = 4)), 0, now)
        && !StopPlan.beforeHome(listOf(s(60_000, up = 3), s(90_000, up = 4)), now - 70_000, now) && !StopPlan.beforeHome(listOf(s(60_000, up = -1), s(90_000, up = -1)), 0, now), "twice at the start in ten minutes: the report before Home, until it's been read")
    check(StopPlan.today(listOf(s(h), s(2 * h), s(25 * h)), now) == 2 && StopPlan.known(listOf(s(h)), now - h + 900) && !StopPlan.known(listOf(s(h)), now - h + 20_000), "counted by the day, and once each")
    check(StopPlan.after("kept") == StopSent.SENT && StopPlan.after("refused") == StopSent.REFUSED && listOf("full", "away", "silent", "", "KEPT", "something new").all { StopPlan.after(it) == StopSent.WAITING }, "sent only when the station says it kept it; anything else is tried again")
    check(StopPlan.againMs("away") == 5_000L && listOf("full", "silent", "something new").all { StopPlan.againMs(it) == 600_000L }, "a busy station is left alone for ten minutes")
    check(StopSent.entries.all { x -> listOf(null, "Pier Nine").all { n -> StopPlan.where(x, n).let { it.endsWith(".") && "null" !in it && (n == null || x == StopSent.NO || n in it) } } }
        && StopPlan.where(StopSent.NO, null) != StopPlan.where(StopSent.NO, "Pier Nine") && StopSent.entries.map { StopPlan.where(it, "Pier Nine") }.toSet().size == StopSent.entries.size, "and the page says where the report is, with or without a station")
    check(StopPlan.tooMany((1..12L).map { s(it * h) }).map { it.atMs } == listOf(now - 11 * h, now - 12 * h), "ten are kept")

    val trace = "java.lang.IllegalStateException: Reading a state\n\tat androidx.compose.runtime.SnapshotKt.readError(Snapshot.kt:2059)\n\tat org.beachsync.proto.Identity.getNym(Identity.kt:81)\n\tat org.beachsync.proto.ui.HomeV2Kt.HomeV2(HomeV2.kt:176)"
    check(StopPlan.placeOf(trace) == "Identity.kt, line 81", "names the app's own line")
    check(StopPlan.placeOf("java.lang.RuntimeException: x\n\tat org.beachsync.proto.A.a(A.kt:1)\nCaused by: java.io.IOException: y\n\tat java.io.File.b(File.java:7)\n\tat org.beachsync.proto.B.b(B.kt:22)\n\t... 3 more") == "B.kt, line 22", "the cause's line, not the outer one")
    check(StopPlan.placeOf("x\n\tat java.io.File.b(File.java:7)") == "File.java, line 7" && StopPlan.placeOf("nothing") == null, "somebody else's line where there's none of the app's")
    val key = "3554da87" + "0123456789abcdef".repeat(3) + "deadbeef"
    val dirty = "Can't reach https://example.org:8765/seg/1.opus at 192.168.1.20:49737 or fe80::1c2b:3aff:fe4d:5e6f or 2001:db8:85a3:0:0:8a2e:370:7334, key $key, at 50.11632, -122.95735, file /data/user/0/org.beachsync.proto/files/lib/Some Set.opus, me@example.org, ref " + "q8Zr".repeat(12)
    val clean = StopPlan.clean(dirty)
    check(listOf("example", "192.168", "fe80", "2001:db8", "3554da87", "50.11", "122.95", "files/lib", "q8Zr").none { it in clean } && "Can't reach (a link)" in clean, "no link, address, key, place or file name is left: $clean")
    check(StopPlan.clean(trace) == trace && StopPlan.clean("12:34:56 took 0.352 ms, 2.4.20, Android 16, java.util.concurrent.ScheduledThreadPoolExecutor\$ScheduledFutureTask.run").contains("12:34:56 took 0.352 ms, 2.4.20, Android 16, java.util.concurrent.ScheduledThreadPoolExecutor\$ScheduledFutureTask.run"), "what a reader needs stays")
    val rep = StopPlan.report(listOf("Brocast" to "0.1 (1)"), trace + "\n\tat a.b.c(D.kt:1)".repeat(200))
    check(rep.startsWith("Brocast: 0.1 (1)\nWhere: Identity.kt, line 81\n\njava.lang.IllegalState") && rep.lines().size < 70 && rep.length <= 12_000 && "more lines" in rep, "short enough to read")
    check(StopPlan.stuckTrace("----- pid 1\n\n\"Signal Catcher\" daemon\n  at x\n\n\"main\" prio=5 tid=1 Blocked\n  | group=\"main\"\n  at org.beachsync.proto.C.c(C.kt:9)\n  - waiting to lock\n\n\"other\" prio=5\n  at y") == "\"main\" prio=5 tid=1 Blocked\n  at org.beachsync.proto.C.c(C.kt:9)\n  - waiting to lock", "not answering: only the main thread's part")

    // Android's own record of a stop in the native parts, made here by hand.
    fun vi(v: Long): ByteArray { val o = java.io.ByteArrayOutputStream(); var x = v; do { val b = (x and 0x7f).toInt(); x = x ushr 7; o.write(if (x != 0L) b or 0x80 else b) } while (x != 0L); return o.toByteArray() }
    fun n(f: Int, v: Long) = vi((f.toLong() shl 3)) + vi(v)
    fun m(f: Int, b: ByteArray) = vi((f.toLong() shl 3) or 2) + vi(b.size.toLong()) + b
    fun t(f: Int, s: String) = m(f, s.toByteArray())
    fun frame(pc: Long, fn: String, off: Long, file: String) = m(4, n(1, pc) + n(2, 0x7f00_0000_0000L + pc) + t(4, fn) + n(5, off) + t(6, file))
    val tomb = n(1, 1) + t(2, "a/build") + n(5, 4000) + n(6, 4012) + m(10, n(1, 6) + t(2, "SIGABRT") + n(3, -6) + t(4, "SI_TKILL")) + t(14, "Uncaught Error: no TextEncoder") +
        m(16, n(1, 4000) + m(2, n(1, 4000) + t(2, "main") + frame(1, "poll", 4, "/system/lib64/libc.so"))) + m(16, n(1, 4012) + m(2, n(1, 4012) + t(2, "bare") + frame(0x4e2a0, "abort", 180, "/apex/libc.so") + frame(0x99, "", 0, "/data/app/x/libbare-kit.so"))) + m(18, t(1, "a private log line"))
    val told = StopPlan.nativeTrace(tomb)
    check(told == "SIGABRT, SI_TKILL\nUncaught Error: no TextEncoder\nthread bare\n#00 4e2a0 libc.so (abort+180)\n#01 99 libbare-kit.so", "a stop in the native parts: the signal, its last words and the way there, no log lines")
    val rnd = java.util.Random(9)
    check((0 until 3000).all { val b = tomb.copyOf(rnd.nextInt(tomb.size)); repeat(rnd.nextInt(4)) { if (b.isNotEmpty()) b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }; StopPlan.nativeTrace(b); true } && StopPlan.nativeTrace("text".toByteArray()) == null, "3,000 broken ones are let go")
    check(pickNotice(NoticeFacts(now, true, 0, "full", 0, false, 0, true)) == Notice.FAULT && pickNotice(NoticeFacts(now, false, 0, "full", 0, false, 0, true)) == Notice.STOPPED, "after a version's own fault, before a full phone")
}

/** Objects with something the screens watch must be in ui/SharedStates.kt, or a start can crash (26 Dec 2026). */
fun testSharedStates() {
    val make = Regex("mutable(State|Int|Long|Float|Double)[A-Za-z]*Of")
    val found = java.io.File("android/app/src/main/java").walk().filter { it.extension == "kt" }.flatMap { f ->
        Regex("(?m)^(?:internal |private |public )?(?:data )?object ([A-Za-z0-9]+)[^\\n]*\\{\\n(.*?)^\\}", RegexOption.DOT_MATCHES_ALL).findAll(f.readText()).filter { make.containsMatchIn(it.groupValues[2]) }.map { it.groupValues[1] }
    }.toSet()
    val listed = Regex("listOf<Any>\\((.*?)\\n    \\)", RegexOption.DOT_MATCHES_ALL).find(java.io.File("android/app/src/main/java/org/beachsync/proto/ui/SharedStates.kt").readText())!!.groupValues[1].split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    check(found.size > 20 && (found - listed).isEmpty(), "shared states: all ${found.size} are made before the first screen (missing: ${found - listed})")
}

fun testNames() {
    println("Names on tiles and screens")
    val root = java.io.File("android/app/src/main/java/org/beachsync/proto")
    val all = NameTag.entries
    check(all.groupBy { it.text to it.looks }.values.all { it.size == 1 }, "no name is there twice with the same looks: ${all.groupBy { it.text to it.looks }.values.filter { it.size > 1 }}")
    check(all.all { it.looks.isNotEmpty() && Regex("C?(·?V1)?(·?V2)?(·?V3)?(·?FS)?").matches(it.code) && !it.code.startsWith("·") }, "every code is made of C, V1, V2, V3 and FS, in that order")
    check(NameTag.PLAYER_LINE.code == "C·V2·V3·FS" && NameTag.SETTINGS.code == "C·V1·V2·FS" && NameTag.SYNC_CARD.code == "V1·V2" && NameTag.BEFORE_DIAL.code == "V1", "codes: every look with tiles, all but V3.0, two, one")
    check(all.all { it.text.length in 3..44 && it.text.first().isUpperCase() && it.text.trim() == it.text }, "names are short enough for a corner: ${all.filter { it.text.length > 44 }}")
    check(all.none { it.text.contains("full screen", true) || InLook.entries.any { l -> Regex("\\b${Regex.escape(l.code)}\\b").containsMatchIn(it.text) } }, "the code says the look, the words don't say it again")
    check(NamePlan.WHAT.endsWith(": C Compact, V1, V2, V3, FS Full screen"), "the setting says what each code stands for: ${NamePlan.WHAT}")
    // Every tile in every style it's offered in. HomeTile is Compose code, so its list is read from the source.
    val home = java.io.File(root, "ui/HomeLayout.kt").readText()
    val lists = mapOf("ALL" to Regex("val ALL = listOf\\((.*)\\)").find(home)!!.groupValues[1], "WIDE" to Regex("val WIDE = listOf\\((.*)\\)").find(home)!!.groupValues[1])
    val tiles = Regex("(?m)^    ([A-Z_]+)\\(.*?(?:, (ALL|WIDE)|, listOf\\(([A-Za-z., ]*)\\))?\\)[,;]").findAll(home.substringAfter("enum class HomeTile(").substringBefore("/** The styles on offer. */"))
        .associate { m -> m.groupValues[1] to Regex("TileSize\\.([A-Z]+)").findAll(lists[m.groupValues[2]] ?: m.groupValues[3]).map { it.groupValues[1] }.toList() }
    check(tiles.size > 30 && tiles["BEAT"]!!.size == 5 && tiles["SUN"] == listOf("JUMBO") && tiles["EVENT"]!!.size == 4, "the tiles are read from the source: ${tiles.size}")
    val unnamed = tiles.flatMap { (t, sizes) -> sizes.filter { NamePlan.ofTile(t, it) == null }.map { "$t $it" } }
    check(unnamed == listOf("PLAY FULL"), "every tile has a name in every style, but V2.0's Now playing, which is two cards: $unnamed")
    val made = mapOf("LINE" to listOf(InLook.COMPACT), "SMALL" to listOf(InLook.COMPACT, InLook.V2), "FULL" to listOf(InLook.V2), "LARGE" to listOf(InLook.V3), "JUMBO" to listOf(InLook.FULL))
    val wrong = tiles.flatMap { (t, sizes) -> sizes.filter { z -> NamePlan.ofTile(t, z)?.let { n -> made[z]?.none { it in n.looks } } == true }.map { "$t $it" } }
    check(wrong.isEmpty(), "a tile's code has the look its style was made for: $wrong")
    val pieces = LookPiece.entries.flatMap { p -> p.sizes.map { LookItem(p, it) } }
    check(pieces.all { i -> val n = NamePlan.of(i); if (i.size == LookSize.JUMBO) InLook.FULL in n.looks else InLook.V3 in n.looks }, "and every piece of V3.0's Home: ${pieces.filter { InLook.V3 !in NamePlan.of(it).looks && it.size != LookSize.JUMBO }}")
    check(pieces.map { NamePlan.of(it) }.distinct().size == pieces.size - LookPiece.LIVE.sizes.size + 2, "each with one of its own, but Live picture, whose two cards are one drawing")
    val code = root.walk().filter { it.extension == "kt" && it.name != "NamePlan.kt" }.map { it.readText() }.toList()
    val gone = all.filter { n -> val f = Regex("fun (?:[A-Za-z]+\\.)?${n.by}\\("); code.none { f.containsMatchIn(it) } }
    check(gone.isEmpty(), "every name leads to a function that is there: ${gone.map { "$it ${it.by}" }}")
    val used = tiles.flatMap { (t, sizes) -> sizes.mapNotNull { NamePlan.ofTile(t, it) } } + pieces.map { NamePlan.of(it) }
    val idle = all.filter { n -> n !in used && code.none { Regex("NameTag\\.${n.name}\\b").containsMatchIn(it) } }
    check(idle.isEmpty(), "every name is on something: $idle")
    check(listOf("fun Card(tag: NameTag?, ", "fun StatTile(tag: NameTag, ", "fun InsetTile(tag: NameTag, ").all { f -> code.any { f in it } }, "a card on a page can't be drawn without saying its name")
    check(NameTag.entries.count { it.name.startsWith("IN_TIME_SIGNALS") } == 6, "Time signals: all six cards have a name")
}

fun testNym() {
    println("Station nym")
    val json = java.io.File("pears/engine/nym-words.json").readText()   // run from the app folder
    val words = NymWords.parse(json)
    check(words.colours.size == 64 && words.fruits.size == 64 && words.animals.size == 256, "word lists are 64 / 64 / 256")
    check(nymOfKey(ByteArray(32) { it.toByte() }, words) == "OPAL BANANA SCALLOP", "key 00 01 .. 1f is OPAL BANANA SCALLOP")
}

fun testPeopleNym() {
    println("People's nyms")
    val words = NymWords.parse(java.io.File("pears/engine/nym-words.json").readText()); val key = ByteArray(32) { it.toByte() }
    check(words.doings.toSet().size == 256 && words.breeds.toSet().size == 64 && (words.doings + words.breeds).all { Regex("[a-z]{2,10}").matches(it) }, "256 doing words and 64 breeds, each one word of 2 to 10 letters")
    val all = words.colours + words.fruits + words.animals + words.doings + words.breeds
    check(all.size == all.toSet().size, "no word is in two lists, so the colour is found wherever it stands")
    check(nymOfPerson(key, words) == "LIFTING OPAL KEESHOND", "key 00 01 .. 1f is LIFTING OPAL KEESHOND, a person")
    check(nymOfHexKey(key.joinToString("") { "%02x".format(it) }, words, ::nymOfPerson) == "LIFTING OPAL KEESHOND" && nymOfHexKey("12", words, ::nymOfPerson) == null, "from hex too")
}

fun testNtp() {
    println("NTP reply parsing")
    val nonce = ByteArray(8) { (it * 37 + 5).toByte() }
    val x = 1_761_955_200_000_000_000L - 123_456_789_012L   // true UTC minus boot clock
    val b1 = 98_765_432_100_000L
    val t2 = b1 + x + 10_000_000L                              // 10 ms out
    val t3 = t2 + 1_000_000L                                   // 1 ms in the server
    val b4 = t3 - x + 10_000_000L                              // 10 ms back
    val p = ByteArray(48)
    p[0] = 0x24; p[1] = 1
    putU32(p, 4, 0); putU32(p, 8, 66)                          // root dispersion ~1 ms
    "NPL".toByteArray().copyInto(p, 12)
    nonce.copyInto(p, 24)
    putNtp(p, 32, t2); putNtp(p, 40, t3)
    val r = parseNtp(p, nonce, b1, b4)
    check(abs(r.off - x) <= 2, "offset recovered to ${r.off - x} ns")
    check(abs(r.rtt - 20_000_000L) <= 2, "round trip 20 ms (${r.rtt} ns)")
    check(r.refId == "NPL" && r.stratum == 1, "stratum 1, ref ${r.refId}")
    check(abs(r.bound - (10e6 + 66 * 1e9 / 65536)) < 10, "bound = half round trip + root dispersion (${"%.0f".format(r.bound)} ns)")
    val bad = p.copyOf(); bad[25] = 0
    check(runCatching { parseNtp(bad, nonce, b1, b4) }.isFailure, "reply with the wrong nonce is refused")
    val kod = p.copyOf(); kod[1] = 0
    check(runCatching { parseNtp(kod, nonce, b1, b4) }.isFailure, "kiss-o'-death (stratum 0) is refused")
}

fun testGps() {
    println("GPS fit: 3.2 ppm drift, 30 ns scatter, one 5 ms outlier, then a real 2 ms step")
    val rnd = Random(1)
    val f = GpsFitter()
    val x0 = 1_761_955_200_000_000_000L
    var step = 0L
    fun truth(b: Long) = x0 + (3.2e-6 * b).toLong() + step
    var fit: ClockFit? = null
    var b = 5_000_000_000L
    var worst = 0.0
    for (i in 0 until 200) {
        if (i == 150) step = 2_000_000L
        val noise = (rnd.nextDouble() * 2 - 1) * 52.0               // uniform, sd 30 ns
        val o = truth(b) + noise.toLong() + if (i == 50) 5_000_000L else 0L
        f.add(b, o, 10.0, fit)?.let { fit = it }
        val ff = fit
        if (ff != null && i in 20..149 && i != 50) worst = maxOf(worst, abs((ff.utcAt(b) - b - truth(b)).toDouble()))
        b += 1_000_000_000L + rnd.nextLong(-2_000_000, 2_000_000)  // about 1 Hz
        if (i == 120) {
            val ff2 = fit!!
            println("    at 120 s: drift ${"%.4f".format(ff2.slope * 1e6)} ppm, ±${"%.0f".format(ff2.err0)} ns")
            check(abs(ff2.slope * 1e6 - 3.2) < 0.01, "drift measured to within 0.01 ppm")
            val later = b + 60_000_000_000L
            val e = abs((ff2.utcAt(later) - later - truth(later)).toDouble())
            check(e < ff2.errAt(later), "holdover 60 s later: off by ${"%.0f".format(e)} ns, inside its bound ±${"%.0f".format(ff2.errAt(later))} ns")
        }
    }
    check(worst < 100, "tracking error stays under 100 ns (worst ${"%.0f".format(worst)} ns)")
    check(f.rejected >= 1, "the 5 ms outlier was rejected (${f.rejected} rejections)")
    check(f.resets == 1, "the real 2 ms step caused exactly one reset")
    val e = abs((fit!!.utcAt(b) - b - truth(b)).toDouble())
    check(e < 100, "after the step it tracks again: off by ${"%.0f".format(e)} ns")
}

fun testGpsWeighting() {
    println("GPS fit: 40 s of poor signal, then 20 s of good signal, 200 trials")
    val x0 = 1_761_955_200_000_000_000L
    fun meanError(useChipFigure: Boolean): Double {
        var total = 0.0
        for (seed in 0 until 200) {
            val rnd = Random(1000 + seed)
            val f = GpsFitter()
            var fit: ClockFit? = null
            var b = 5_000_000_000L
            for (i in 0 until 60) {
                val sigma = if (i < 40) 5000.0 else 30.0
                val noise = (rnd.nextDouble() * 2 - 1) * sigma * 1.73   // uniform, sd = sigma
                val unc = if (useChipFigure) sigma else 30.0
                // current = null: this test is about the fit, so the outlier check stays out of it
                f.add(b, x0 + noise.toLong(), unc, null)?.let { fit = it }
                b += 1_000_000_000L
            }
            val last = b - 1_000_000_000L
            total += abs((fit!!.utcAt(last) - last - x0).toDouble())
        }
        return total / 200
    }
    val weighted = meanError(true)
    val equal = meanError(false)
    check(weighted < equal / 3, "using the chip's figures: off by ${"%.0f".format(weighted)} ns, against ${"%.0f".format(equal)} ns with equal weights")
}

fun testGpsEstimate() {
    println("GPS error estimate: Silver's link delay is counted, and holdover's bound grows at 5 ppm")
    val x0 = 1_761_955_200_000_000_000L
    fun fitted(link: Double): ClockFit {
        val f = GpsFitter()
        var fit: ClockFit? = null
        for (i in 0 until 60) { val b = 5_000_000_000L + i * 1_000_000_000L; f.add(b, x0, 10.0, fit, link)?.let { fit = it } }
        return fit!!
    }
    val gold = fitted(0.0)
    val silver = fitted(GpsFitter.SILVER_LINK_NS)
    check(gold.err0 < 1e6, "Gold starts under 1 ms (±${"%.0f".format(gold.err0)} ns)")
    check(silver.err0 >= 5e6 && silver.err0 < 5.1e6, "Silver starts at about 5 ms (±${"%.2f".format(silver.err0 / 1e6)} ms)")
    val hour = gold.boot0 + 3600 * 1_000_000_000L
    check(abs(gold.errAt(hour) - 18e6) < 1e5, "an hour of holdover adds about 18 ms (±${"%.2f".format(gold.errAt(hour) / 1e6)} ms)")

    // NTP at ±15 ms takes over once GPS's bound is 25% worse: about 62.5 minutes, not days
    FlowTime.reset(Policy.AUTO)
    FlowTime.gps = gold
    FlowTime.reselect(gold.boot0)
    FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    var t = 0L
    while (FlowTime.chosen != Source.NTP && t < 86400) { t += 1; FlowTime.reselect(gold.boot0 + t * 1_000_000_000L) }
    check(t in 3700..3800, "NTP at ±15 ms takes over after ${t / 60} minutes")
    // Peer only (BL-011): GPS and NTP are ignored; only a borrowed fit is chosen
    FlowTime.reset(Policy.PEER_ONLY)
    FlowTime.gps = gold; FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == null, "Peer only: GPS and NTP fits are ignored (No source)")
    FlowTime.peer = ClockFit(gold.boot0, x0, 0.0, 5e6, 0.0)
    FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == Source.PEER, "Peer only: a borrowed fit is used")
    // Clock check failed (6 Dec, moto g32 GPS 189 ms off NTP): AUTO leaves GPS for NTP at once, and returns once the check passes
    FlowTime.reset(Policy.AUTO)
    FlowTime.gps = gold; FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    FlowTime.reselect(gold.boot0)
    FlowTime.gpsVetoed = true; FlowTime.reselect(gold.boot0 + 1_000_000_000L)
    check(FlowTime.chosen == Source.NTP, "clock check failed: AUTO follows NTP, not GPS")
    FlowTime.gpsVetoed = false
    t = 1; while (FlowTime.chosen != Source.GPS && t < 60) { t += 1; FlowTime.reselect(gold.boot0 + t * 1_000_000_000L) }
    check(FlowTime.chosen == Source.GPS && t in 11..13, "check passed: GPS back after ${t - 1} s")
    FlowTime.reset(Policy.GPS_ONLY); FlowTime.gps = gold; FlowTime.gpsVetoed = true; FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == Source.GPS, "GPS only ignores the clock check")
    FlowTime.reset(Policy.AUTO)
}

fun testNtpFit() {
    println("NTP fit: 3 ppm drift, round trips 15-60 ms, asymmetric paths")
    val rnd = Random(2)
    val f = NtpFitter()
    val x0 = 1_761_955_200_000_000_000L
    fun truth(b: Long) = x0 + (3e-6 * b).toLong()
    var b = 1_000_000_000L
    var inside = 0; var total = 0; var lastErr = 0.0; var lastBound = 0.0
    for (i in 0 until 60) {   // 16 minutes
        val rtt = 15e6 + rnd.nextDouble() * 45e6
        val asym = (rnd.nextDouble() * 2 - 1) * rtt / 2 * 0.6   // sample error, always inside rtt/2
        val fit = f.add(NtpFitter.Sample(b, truth(b) + asym.toLong(), rtt / 2 + 1e5))
        for (k in 0 until 16) {   // check the bound every second until the next sample
            val bb = b + k * 1_000_000_000L
            val err = abs((fit.utcAt(bb) - bb - truth(bb)).toDouble())
            total++; if (err <= fit.errAt(bb)) inside++
            lastErr = err; lastBound = fit.errAt(bb)
        }
        b += 16_000_000_000L
    }
    println("    after 16 min: off by ${"%.2f".format(lastErr / 1e6)} ms, bound ±${"%.2f".format(lastBound / 1e6)} ms")
    check(inside.toDouble() / total > 0.95, "true error inside the bound ${inside} of ${total} seconds")
    val last = f.add(NtpFitter.Sample(b, truth(b), 1e7))
    check(last.growth >= 5e-6 && last.errAt(b + 7_200_000_000_000L) - last.errAt(b) >= 36e6, "two hours without internet: at least 36 ms more in the bound (5 ppm)")
    // Question 43: before there are four rounds, the one that is tightest now. 60 s of age is 3 ms.
    val m = 60_000_000_000L
    fun two(first: Double, second: Double) = NtpFitter().run { add(NtpFitter.Sample(m, x0, first)); add(NtpFitter.Sample(2 * m, x0 + 1_000_000L, second)) }
    check(two(20e6, 21e6).boot0 == 2 * m, "first minutes: a fresh ±21 ms beats a ±20 ms that is a minute old")
    check(two(20e6, 30e6).boot0 == m, "first minutes: a fresh ±30 ms doesn't")
    check(two(20e6, 21e6).errAt(2 * m) <= 21e6 && two(20e6, 30e6).errAt(2 * m) in 22.9e6..23.1e6, "first minutes: the error is the smaller of the two")
    // Question 42: a time held from before the start.
    val held = ClockFit(m, x0, 0.0, 38e6, 5e-6); val slow = ClockFit(10 * m, x0 + 20_000_000L, 0.0, 70e6, 50e-6); val good = ClockFit(10 * m, x0 + 20_000_000L, 0.0, 30e6, 50e-6)
    check(heldOrFresh(held, slow, 10 * m) === held, "held ±38 ms: a first round of ±70 ms doesn't replace it")
    check(heldOrFresh(held, good, 10 * m) === good, "held ±38 ms: a round of ±30 ms does")
    check(heldOrFresh(null, slow, 10 * m) === slow, "nothing held: the first round is taken, however slow")
    check(heldOrFresh(held, ClockFit(10 * m, x0 + 900_000_000L, 0.0, 70e6, 50e-6), 10 * m) !== held, "held and fresh can't both be right: the one just measured")
    val aged = ClockFit(0L, x0, 0.0, 38e6, 50e-6)
    val later = ClockFit(12 * m, x0 + 20_000_000L, 0.0, 70e6, 50e-6)   // 38 ms and 12 minutes at 50 ppm are 74 ms
    check(heldOrFresh(aged, later, 12 * m) === later, "held for 12 minutes at 50 ppm: a round of ±70 ms is better by then")
}

var lastSimJumps = 0

/**
 * A simulated phone: the DAC runs [ppm] fast or slow, time stamps have [jitterUs] of noise. If [gapAtS] is set, flowtime
 * moves by [gapNs] at that moment and the gap closes over [periodS]; the error is measured against that closing target.
 */
fun simPlayout(ppm: Double, jitterUs: Double, seconds: Int, seed: Int, gapAtS: Int = -1, gapNs: Long = 0L, periodS: Double = 0.0): Pair<Double, Double> {
    val rnd = Random(seed)
    val rate = 48000.0 * (1 + ppm * 1e-6)                  // true frames per second
    val utc0 = 1_761_955_200_000_000_000L                   // boot clock = true time here; flowtime is exact
    val fit0 = ClockFit(0, utc0, 0.0, 100.0, 0.0)
    var hold = NudgeState(fit0, 0L, 0L, 0.0)
    var shift = 0L
    val start = utc0 + 5_000_000_000L - 1_000_000_000L * 3  // stream start, whole second
    val d = 21_000_000_000L
    val lag = 0L
    val seg = ShortArray(96000)
    val r = Renderer(2000.0, SegmentSource { seg })
    val chunk = 240
    val buf = FloatArray(chunk * 2)
    val playStart = 5_000_000_000L + 40_000_000L            // first frame plays 40 ms after start-up
    val bufferFrames = 960
    var written = 0L
    var tsFrame = 0L; var tsBoot = 0L; var haveTs = false; var lastQuery = 0L
    var sum2 = 0.0; var n = 0; var worst = 0.0
    while (written < seconds * 48000L) {
        // the loop runs when the buffer has room: about when frame (written - buffer) is playing
        val now = playStart + ((written - bufferFrames).coerceAtLeast(0) / rate * 1e9).toLong()
        if (now - lastQuery >= 20_000_000L) {
            lastQuery = now
            val played = ((now - playStart) / 1e9 * rate).toLong()
            if (played > 0) {
                tsFrame = played
                tsBoot = playStart + (played / rate * 1e9).toLong() + ((rnd.nextDouble() * 2 - 1) * jitterUs * 1e3).toLong()
                haveTs = true
            }
        }
        if (gapAtS >= 0 && shift == 0L && written >= gapAtS * 48000L) {
            shift = gapNs
            hold = NudgeState(ClockFit(0, utc0 + gapNs, 0.0, 100.0, 0.0), gapNs, now, gapNs / (periodS * 1e9))
        }
        if (haveTs) {
            val bootOut = tsBoot + (written - tsFrame) * 1_000_000_000L / 48000
            r.stream(buf, chunk, hold.fit!!.utcAt(bootOut) + lag, start, d, hold.heldAt(bootOut), hold.rateAt(bootOut))
            // the truth: when does each of these frames really play, and which stream sample should that be?
            val p0 = r.pos - chunk * r.ratio
            for (i in 0 until chunk step 60) {
                val tTrue = playStart + ((written + i) / rate * 1e9)
                val want = (tTrue + shift - hold.heldAt(tTrue.toLong()) - (start - utc0 + d)) * 48000 / 1e9
                val errUs = (p0 + i * r.ratio - want) / 48000 * 1e6
                if (written > 45 * 48000) { sum2 += errUs * errUs; n++; worst = maxOf(worst, abs(errUs)) }
            }
        }
        written += chunk
    }
    lastSimJumps = r.jumps
    return Pair(sqrt(sum2 / n), worst)
}

fun testPlayout() {
    println("Playout loop: true heard-time error after the first 45 s (DAC rate off, noisy time stamps)")
    for ((ppm, jit) in listOf(80.0 to 0.0, -80.0 to 0.0, 30.0 to 50.0, -30.0 to 200.0)) {
        val (rms, worst) = simPlayout(ppm, jit, 120, 3)
        check(worst < 10 + 0.5 * jit, "DAC ${"%+.0f".format(ppm)} ppm, stamp jitter ±${jit.toInt()} µs: rms ${"%.1f".format(rms)} µs, worst ${"%.1f".format(worst)} µs")
    }
    println("Closing a gap: the stream follows the closing target, with no jump and no overshoot")
    for ((gap, period) in listOf(5_000_000L to 30.0, -5_000_000L to 30.0, 5_000_000L to 5.6, 15_000_000L to 300.0)) {
        val (rms, worst) = simPlayout(80.0, 0.0, 480, 3, gapAtS = 60, gapNs = gap, periodS = period)
        check(worst < 20 && lastSimJumps == 0, "${gap / 1_000_000} ms over ${period} s: rms ${"%.1f".format(rms)} µs, worst ${"%.1f".format(worst)} µs, ${lastSimJumps} jumps")
    }
}

fun testNudge() {
    println("Nudge control: Auto closes gaps, Manual holds them until Go")
    val s = 1_000_000_000L
    val x0 = 1_761_955_200_000_000_000L
    fun fit(off: Long) = ClockFit(0, x0 + off, 0.0, 100.0, 0.0)
    val notes = ArrayList<String>()
    val t0 = 1000 * s

    val a = NudgeControl(NudgeMode.AUTO, null) { notes.add(it) }
    a.tick(t0, fit(0))
    check(a.gapAt(t0) == 0L, "the first fit is no gap")
    a.tick(t0 + s, fit(50_000))
    check(a.gapAt(t0 + s) == 0L && !a.state.closing, "a 0.05 ms routine correction is absorbed")
    val f5 = fit(5_050_000)
    a.tick(t0 + 2 * s, f5)
    check(a.state.closing && abs(a.state.heldAt(t0 + 2 * s) - 5_000_000) < 100, "Auto starts closing a 5 ms gap straight away")
    check(abs(a.state.heldAt(t0 + 32 * s) - 2_500_000) < 1000, "over the recommended 60 s: half gone after 30 s")
    a.tick(t0 + 63 * s, f5)
    check(a.gapAt(t0 + 63 * s) == 0L && !a.state.closing && notes.last().startsWith("Caught up after"), "it closes and says so")
    a.tick(t0 + 64 * s, fit(35_050_000))
    check(a.gapAt(t0 + 64 * s) == 0L && notes.last().contains("jumping straight"), "Auto jumps across a 30 ms gap")

    val fast = NudgeControl(NudgeMode.AUTO, 1.0)
    fast.tick(t0, fit(0)); fast.tick(t0 + s, fit(5_000_000))
    check(abs(fast.state.rate - NudgeControl.MAX_RATE) < 1e-9, "a 1 s period on 5 ms is held to the rate limit")
    check(abs(fast.secondsLeft(t0 + s) - 5.0 / 0.9) < 0.01, "so it really takes 5.6 s, and says so")

    notes.clear()
    val m = NudgeControl(NudgeMode.MANUAL, 10.0) { notes.add(it) }
    m.tick(t0, fit(0))
    val g = fit(5_000_000)
    m.tick(t0 + s, g)
    check(!m.state.closing && m.gapAt(t0 + 100 * s) == 5_000_000L && notes.last().contains("press Go"), "Manual holds the gap and doesn't let it grow")
    m.tick(t0 + 101 * s, fit(5_010_000))
    check(m.gapAt(t0 + 101 * s) == 5_010_000L && notes.size == 1, "routine corrections add up quietly while a gap is held")
    m.go(t0 + 102 * s)
    check(m.state.closing && abs(m.state.rate - 5.01e-4) < 1e-9, "Go closes it over the chosen 10 s")
    m.pause(t0 + 107 * s)
    check(!m.state.closing && abs(m.gapAt(t0 + 200 * s) - 2_505_000) < 1000, "Pause holds what's left")
    m.setMode(NudgeMode.AUTO, t0 + 201 * s)
    check(m.state.closing, "switching to Auto finishes the job")
    m.setMode(NudgeMode.MANUAL, t0 + 202 * s)
    m.jump(t0 + 202 * s)
    check(m.gapAt(t0 + 203 * s) == 0L, "Jump clears the gap")
    val big = fit(35_000_000)
    m.tick(t0 + 204 * s, big)
    check(!m.state.closing && m.gapAt(t0 + 204 * s) != 0L, "Manual holds even a large gap for the listener to choose")

    val before = NudgeState(fit(0), 2_000_000L, t0, 1e-3)
    check(before.heldAt(t0 + 3 * s) == 0L && before.rateAt(t0 + 3 * s) == 0.0, "a finished gap holds nothing and adds no rate")
    val neg = NudgeState(fit(0), -2_000_000L, t0, -1e-3)
    check(neg.heldAt(t0 + s) == -1_000_000L && neg.heldAt(t0 + 3 * s) == 0L, "negative gaps close the same way")
}

fun testTickTiming() {
    println("Tick click: rises from zero exactly at the whole second")
    val buf = FloatArray(480)
    val r = Renderer(2000.0, null)
    val sec = 1_761_955_200_000_000_000L
    // first frame 0.5 frame-periods before the second: frame 1 is 0.5 periods after it
    r.ticks(buf, 240, sec - 10_417L)
    check(buf[0] == 0f && buf[2] != 0f && abs(buf[2] - Renderer.click(10_416.67, 2000.0)) < 1e-4, "click starts between frames 0 and 1, at the right phase")
}

fun testTickPattern() {
    println("Tick pattern: a click every 200 ms of flowtime, stepping through the pitches, with phone B 60 ms after phone A")
    val t0 = 1_761_955_200_000_000_000L     // a whole second, so slot 0 starts here on any phone
    val slot = Renderer.PATTERN_SLOT_NS
    val stagger = Renderer.PATTERN_STAGGER_NS
    val a = Renderer(2000.0, null, tickPattern = Renderer.PATTERN_A)
    val b = Renderer(2000.0, null, tickPattern = Renderer.PATTERN_B)
    fun frame(r: Renderer, utc: Long): Float { val buf = FloatArray(2); r.ticks(buf, 1, utc); return buf[0] }
    val into = 1_000_000L     // 1 ms into the click
    check(frame(a, t0 + into) == 0f, "silent until the window is set")
    a.tickFromUtc = t0 + slot; a.tickUntilUtc = t0 + 2 * slot
    check(frame(a, t0 + into) == 0f, "silent before the window")
    check(frame(a, t0 + slot + into) != 0f, "sounds inside the window")
    check(frame(a, t0 + 2 * slot + into) == 0f, "silent again after the window")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = Long.MAX_VALUE }
    for ((n, hz) in Renderer.patternHz.withIndex()) {
        val at = t0 + n * slot + into
        check(abs(frame(a, at) - Renderer.click(into.toDouble(), hz)) < 1e-4 && frame(b, at) == 0f, "slot $n: phone A clicks at $hz Hz and phone B is silent")
        check(abs(frame(b, at + stagger) - Renderer.click(into.toDouble(), hz)) < 1e-4 && frame(a, at + stagger) == 0f, "slot $n: phone B clicks 60 ms later, at the same pitch")
    }
    check(frame(a, t0 + 50_000_000L) == 0f && frame(b, t0 + 50_000_000L) == 0f, "silent between clicks")
    for (r in listOf(a, b)) {
        val buf = FloatArray(2 * 48000)
        r.ticks(buf, 48000, t0 + 500_000_000L)     // a chunk that crosses the cycle boundary
        val on = (0 until 48000).filter { buf[2 * it] != 0f }
        check(on.map { ((it + 24000) % 48000) / 9600 }.distinct().size == 5, "five clicks a second, across the cycle boundary")
    }
    val off = Renderer(2000.0, null)
    check(abs(frame(off, t0 + into - Math.floorMod(t0, 1_000_000_000L)) - Renderer.click(into.toDouble(), 2000.0)) < 1e-4, "with no pattern, ticks are unchanged")
}

fun testSoloGate() {
    println("Solo gate: phones take turns to be heard, and the stream's position is untouched")
    val seg = ShortArray(96000) { 8192 }
    val start = 1_761_955_200_000_000_000L
    val d = 21_000_000_000L
    // A whole number of 1 s cycles (two 400 ms turns and 200 ms of silence), so turn 0 starts here.
    val t0 = start + d + 2_000_000_000L - Math.floorMod(start + d + 2_000_000_000L, 1_000_000_000L)
    fun level(r: Renderer, utc: Long): Float {
        val buf = FloatArray(2)
        r.stream(buf, 1, utc, start, d)
        return buf[0]
    }
    val a = Renderer(2000.0, SegmentSource { seg }, soloSlot = 0, soloCount = 2)
    val b = Renderer(2000.0, SegmentSource { seg }, soloSlot = 1, soloCount = 2)
    val plain = Renderer(2000.0, SegmentSource { seg })
    val mid = 200_000_000L
    check(level(a, t0 + mid) == 0f, "silent until the window is set")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = Long.MAX_VALUE }
    check(level(a, t0 + mid) == 0.25f && level(b, t0 + mid) == 0f, "first turn: phone A is heard and phone B isn't")
    check(level(a, t0 + 400_000_000L + mid) == 0f && level(b, t0 + 400_000_000L + mid) == 0.25f, "second turn: phone B is heard and phone A isn't")
    check(level(a, t0 + 900_000_000L) == 0f && level(b, t0 + 900_000_000L) == 0f, "then both are silent, which marks the start")
    val fade = level(a, t0 + 5_000_000L)
    check(abs(fade - 0.125f) < 0.01f, "each turn fades in, so it doesn't click")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = t0 }
    check(level(a, t0 + mid) == 0f, "silent again after the window")
    val g = Renderer(2000.0, SegmentSource { seg }, soloSlot = 1, soloCount = 2)
    val bufG = FloatArray(480)
    val bufP = FloatArray(480)
    g.stream(bufG, 240, t0 + mid, start, d)
    plain.stream(bufP, 240, t0 + mid, start, d)
    check(g.pos == plain.pos && g.ratio == plain.ratio && g.missingFrames == plain.missingFrames, "the gate changes the level only, not the position or the nudge")
    val off = Renderer(2000.0, SegmentSource { seg })
    check(level(off, t0 + mid) == 0.25f && level(off, t0 + 900_000_000L) == 0.25f, "with no gate, playback is unchanged")
}

fun testChannel() {
    println("Stream channel: Left or Right only plays that channel on both outputs")
    val seg = ShortArray(96000) { if (it % 2 == 0) 8192 else -16384 }   // left 0.25, right -0.5
    val start = 1_761_955_200_000_000_000L
    val ear = start + 21_000_000_000L + 2_000_000_000L
    for ((ch, l, r) in listOf(Triple(Renderer.BOTH, 0.25f, -0.5f), Triple(Renderer.LEFT, 0.25f, 0.25f), Triple(Renderer.RIGHT, -0.5f, -0.5f))) {
        val buf = FloatArray(480)
        Renderer(2000.0, SegmentSource { seg }, ch).stream(buf, 240, ear, start, 21_000_000_000L)
        check((0 until 240).all { buf[2 * it] == l && buf[2 * it + 1] == r }, "channel $ch gives $l, $r")
    }
}

fun testChannelSwitch() {
    println("Stream channel: switching while playing fades over 150 ms (hand-off 78), then holds")
    val seg = ShortArray(96000) { if (it % 2 == 0) 8192 else -16384 }   // left 0.25, right -0.5
    val start = 1_761_955_200_000_000_000L
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val r = Renderer(2000.0, SegmentSource { seg }, Renderer.BOTH)
    val a = FloatArray(480); r.stream(a, 240, ear, start, 21_000_000_000L)
    check((0 until 240).all { a[2 * it] == 0.25f && a[2 * it + 1] == -0.5f }, "before the switch both channels play as sent")
    r.channel = Renderer.LEFT
    val chunks = Renderer.FADE_FRAMES / 240
    val right = FloatArray(Renderer.FADE_FRAMES)
    var first = 0f
    for (k in 0 until chunks) {
        val b = FloatArray(480); r.stream(b, 240, ear + (k + 1) * 5_000_000L, start, 21_000_000_000L)
        if (k == 0) first = b[1]
        for (i in 0 until 240) right[k * 240 + i] = b[2 * i + 1]
    }
    check(abs(first - -0.5f) < 0.001f, "the first frame after a switch is still the old mapping")
    check(right.last() == 0.25f, "the last frame of the 150 ms fade is the new mapping")
    check((1 until right.size).all { right[it] >= right[it - 1] && right[it] - right[it - 1] < 0.001f }, "the right output rises smoothly, with no click")
    val c = FloatArray(480); r.stream(c, 240, ear + (chunks + 1) * 5_000_000L, start, 21_000_000_000L)
    check((0 until 240).all { c[2 * it] == 0.25f && c[2 * it + 1] == 0.25f }, "the next chunk holds the new mapping")
}

fun testWoofer() {
    println("Woofer (hand-off 78): LR4 low-pass, level, limiter, and the bass heard on time")
    fun peakOut(hz: Double, amp: Double, p: WooferParams): Double {
        val w = Woofer(); w.reset(p)
        var peak = 0.0
        for (k in 0 until 200) {   // 1 s in 5 ms chunks; measure the last half
            w.prepare(p, 240)
            for (i in 0 until 240) {
                val n = k * 240 + i
                val y = w.process((amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000)).toFloat())
                if (k >= 100) peak = maxOf(peak, abs(y.toDouble()))
            }
        }
        return peak
    }
    val p = WooferParams.CLASSIC
    val pass = peakOut(50.0, 0.5, p)
    check(abs(pass - 0.5 / (1 + Math.pow(50.0 / 120, 4.0))) < 0.01, "50 Hz passes at the LR4's level (${"%.3f".format(pass)})")
    val atFc = peakOut(120.0, 0.5, p)
    check(abs(atFc - 0.25) < 0.01, "at the crossover it is 6 dB down (${"%.3f".format(atFc)})")
    val stop = peakOut(2000.0, 0.5, p)
    check(stop < 0.5 * 1e-3, "2 kHz is more than 60 dB down (${"%.1e".format(stop)})")
    val loud = peakOut(60.0, 0.95, p.with(levelDb = 6))
    check(loud <= Woofer.CLASSIC_CEILING + 1e-4, "+6 dB on a loud bass never passes -1 dBFS (${"%.4f".format(loud)})")
    val quiet = peakOut(60.0, 0.1, p.with(levelDb = 6))
    check(abs(quiet - 0.1 * 1.995 / (1 + Math.pow(60.0 / 120, 4.0))) < 0.01, "a quiet bass gets the full +6 dB (${"%.3f".format(quiet)})")
    val flipped = Woofer().also { it.reset(p.with(flip = true)) }
    val plain = Woofer().also { it.reset(p) }
    var same = true
    for (n in 0 until 2000) { val x = (0.3 * kotlin.math.sin(2 * Math.PI * 40.0 * n / 48000)).toFloat(); if (abs(flipped.process(x) + plain.process(x)) > 1e-6f) same = false }
    check(same, "polarity flip is exactly the inverse")
    check(abs(Woofer.groupDelayS(120.0) * 1e3 - 3.751) < 0.01, "LR4 group delay at 120 Hz is 3.75 ms (hand-off says about 2.6)")

    // End to end: a smooth bass pulse at stream sample N is heard, through the Woofer, when the position reaches N.
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (16000 * Math.exp(-0.5 * (i / 200.0) * (i / 200.0))).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = p }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    var best = 0f; var at = -1
    val buf = FloatArray(480)
    for (k in 0 until 200) {
        r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L)
        for (i in 0 until 240) if (buf[2 * i] > best) { best = buf[2 * i]; at = k * 240 + i }
    }
    check(abs(at - pulseAt) <= 24, "the Woofer's bass pulse is heard within 0.5 ms of its time (${"%.2f".format((at - pulseAt) / 48.0)} ms)")
    check(r.missingFrames == 0L && r.jumps == 0, "reading ahead adds no missing frames or jumps")
}

fun testBassEq() {
    println("Bass equaliser (6 Dec 2026): presets, headroom, high-pass, loudness, protection, harmonics, settings round trip")
    fun run(hz: Double, amp: Double, p: WooferParams, vol: Float = Float.NaN, seconds: Int = 1): FloatArray {
        val w = Woofer(); w.reset(p, vol)
        val out = FloatArray(seconds * 48000)
        for (k in 0 until seconds * 200) {
            w.prepare(p, 240, vol)
            for (i in 0 until 240) { val n = k * 240 + i; out[n] = w.process((amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000)).toFloat()) }
        }
        return out
    }
    fun peak(x: FloatArray, from: Int = x.size / 2) = (from until x.size).maxOf { abs(x[it].toDouble()) }
    fun db(v: Double) = 20 * kotlin.math.log10(v)
    val small = WooferParams.SMALL
    check(small.crossoverHz == 120 && small.protectDb == 9 && small.ceilingDb == -3.0, "small speaker default: crossover 120 Hz, protection 9 dB, ceiling -3 dBFS")
    for (pr in WooferParams.PRESETS) {
        val loud = peak(run(60.0, 0.99, pr.copy(levelDb = 6), 1f))
        check(db(loud) <= pr.ceilingDb + 0.01, "${pr.preset}: +6 dB on a full-scale bass at full volume stays under ${pr.ceilingDb} dBFS (${"%.2f".format(db(loud))})")
    }
    val dry = small.copy(harmonics = 0); val sub30 = peak(run(30.0, 0.5, dry)); val at90 = peak(run(90.0, 0.5, dry))
    check(db(sub30 / at90) < -12, "small speaker: 30 Hz is >12 dB under 90 Hz, so the driver isn't asked for it (${"%.1f".format(db(sub30 / at90))} dB)")
    val quiet = peak(run(60.0, 0.05, small, 0.1f)); val mid = peak(run(60.0, 0.05, small, 0.6f)); val full = peak(run(60.0, 0.05, small, 1f))
    check(db(quiet / mid) > 3, "loudness: low volume gets more 60 Hz than half volume (${"%.1f".format(db(quiet / mid))} dB)")
    check(db(full / mid) < -4, "protection: full volume gets less than half volume (${"%.1f".format(db(full / mid))} dB)")
    // Harmonics: a 40 Hz tone under the 65 Hz high-pass gives energy at 80 and 120 Hz with harmonics on, not off.
    fun band(x: FloatArray, f: Double): Double { var re = 0.0; var im = 0.0; for (n in 24000 until 48000) { re += x[n] * kotlin.math.cos(2 * Math.PI * f * n / 48000); im += x[n] * kotlin.math.sin(2 * Math.PI * f * n / 48000) }; return sqrt(re * re + im * im) / 12000 }
    val withH = run(40.0, 0.3, small, 0.5f); val noH = run(40.0, 0.3, small.copy(harmonics = 0), 0.5f)
    check(band(withH, 80.0) + band(withH, 120.0) > 4 * (band(noH, 80.0) + band(noH, 120.0)) + 1e-4, "harmonic bass adds 80 and 120 Hz overtones of a 40 Hz note")
    val classicA = peak(run(60.0, 0.3, WooferParams.CLASSIC)); val bypassed = peak(run(60.0, 0.3, small.copy(crossoverHz = 120, bypass = true)))
    check(abs(classicA - bypassed) < 1e-3, "A/B bypass plays the classic chain")
    val rt = WooferParams.decode(WooferParams.LOUD_SAFE.copy(flip = true, guard = false).encode())
    check(rt == WooferParams.LOUD_SAFE.copy(flip = true, guard = false), "settings survive encode and decode")
    check(WooferParams.decode("junk") == null && WooferParams.decode(null) == null, "bad saved settings decode to nothing")
    check(!BenchReset.KEYS.contains("wooferEq"), "the reboot reset leaves the bass settings alone")
    val d = Woofer.delayMs(small)
    check(d > 10 && d < 30, "small speaker's compensated delay is plausible (${"%.2f".format(d)} ms)")
    // Timing: a bass pulse through the small-speaker chain is still heard at its time (peak of the response within 1.5 ms).
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (12000 * Math.exp(-0.5 * (i / 300.0) * (i / 300.0)) * kotlin.math.cos(2 * Math.PI * 80 * i / 48000)).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = small.copy(harmonics = 0) }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val buf = FloatArray(480)
    val env = DoubleArray(48000)
    for (k in 0 until 200) { r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L); for (i in 0 until 240) env[k * 240 + i] = abs(buf[2 * i].toDouble()) }
    // The centre of the response's energy, against the pulse's own (an 80 Hz burst, near the band's reference frequency).
    var sw = 0.0; var st = 0.0
    for (n in env.indices) { val e = env[n] * env[n]; sw += e; st += e * n }
    val centre = st / sw
    check(abs(centre - pulseAt) <= 48, "an 80 Hz bass burst through the small-speaker chain is heard within 1 ms of its time (${"%.2f".format((centre - pulseAt) / 48.0)} ms)")
}

fun testLowMid() {
    println("Low-mid / rumble for woofers (6 Dec 2026): band response, no clamp, timing, presets, A/B, auto-protect")
    class Out(val y: FloatArray, val clamps: Long)
    fun run(p: WooferParams, vol: Float, sig: (Int) -> Double): Out {
        val w = Woofer(); w.reset(p, vol)
        val out = FloatArray(48000)
        for (k in 0 until 200) { w.prepare(p, 240, vol); for (i in 0 until 240) { val n = k * 240 + i; out[n] = w.process(sig(n).toFloat()) } }
        return Out(out, w.clamps)
    }
    fun sine(hz: Double, amp: Double): (Int) -> Double = { n -> amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000) }
    fun peak(x: FloatArray) = (24000 until x.size).maxOf { abs(x[it].toDouble()) }
    fun db(v: Double) = 20 * kotlin.math.log10(v.coerceAtLeast(1e-9))
    val small = WooferParams.SMALL.copy(harmonics = 0, lmOn = true)   // the band's own tests: Small's chain with its kept band settings
    val off = small.copy(lmOn = false)
    check(WooferParams.DEFAULT === WooferParams.SMALL && !WooferParams.SMALL.lmOn && WooferParams.SMALL.lmDb == -3 && WooferParams.SMALL.lmLoHz == 120 && WooferParams.SMALL.lmHiHz == 400,
        "Small speaker stays the default, ships with low-mid off, band settings kept at -3 dB, 120-400 Hz")
    check(!WooferParams.CLASSIC.lmOn && !WooferParams.SUB.lmOn && WooferParams.LOUD_SAFE.lmOn && WooferParams.LOUD_SAFE.lmDb < WooferParams.SMALL.lmDb && WooferParams.WARM.lmOn,
        "presets: Classic and Woofer off, Loud-safe lower, Warm on")
    val lv = mutableMapOf<Int, Double>()
    for (hz in listOf(100, 200, 300, 500)) {
        val on = db(peak(run(small, 0.5f, sine(hz.toDouble(), 0.05)).y)); val no = db(peak(run(off, 0.5f, sine(hz.toDouble(), 0.05)).y)); lv[hz] = on
        val gain = on - no
        when (hz) {
            100 -> check(abs(gain) <= 4, "100 Hz (below the band): low-mid changes it by under 4 dB (${"%.1f".format(gain)} dB)")
            200, 300 -> check(gain >= 10, "$hz Hz (in the band): low-mid adds at least 10 dB (${"%.1f".format(gain)} dB)")
            else -> {}
        }
    }
    check(lv[500]!! <= lv[300]!! - 6, "500 Hz (above the 400 Hz edge) is at least 6 dB under 300 Hz (${"%.1f".format(lv[500]!! - lv[300]!!)} dB)")
    val curve300 = Woofer.responseDb(small, 300.0, 0.5f); val meas300 = lv[300]!! - db(0.05)
    check(abs(curve300 - meas300) < 1.0, "the screen's curve matches the band at 300 Hz (${"%.1f".format(curve300)} vs ${"%.1f".format(meas300)} dB)")
    // Full scale: the band at its loudest, punch full, auto-protect off, never clamps and never passes the ceiling.
    val hot = small.copy(levelDb = 6, lmDb = 6, lmPunch = 100, lmAuto = false, lmHiHz = 500)
    for (pr in listOf(WooferParams.SMALL.copy(lmOn = true), WooferParams.LOUD_SAFE, WooferParams.WARM, hot)) for ((name, sig) in listOf<Pair<String, (Int) -> Double>>(
        "250 Hz" to sine(250.0, 0.99),
        "kick-like 55+220 Hz" to { n -> 0.6 * kotlin.math.sin(2 * Math.PI * 55.0 * n / 48000) + 0.39 * kotlin.math.sin(2 * Math.PI * 220.0 * n / 48000) * (if ((n / 12000) % 2 == 0) 1.0 else 0.0) })) {
        val o = run(pr, 1f, sig)
        check(o.clamps == 0L && db(peak(o.y)) <= pr.ceilingDb + 0.01, "${pr.preset}${if (pr === hot) " (+6/+6, punch 100)" else ""}, full-scale $name: no clamp, peak ${"%.2f".format(db(peak(o.y)))} dBFS")
    }
    val cl = Woofer.delayMs(WooferParams.CLASSIC); val clByp = Woofer.delayMs(WooferParams.SMALL.copy(bypass = true, lmOn = true))
    check(abs(cl - Woofer.delayMs(120)) < 0.02 && abs(cl - clByp) < 1e-9, "classic delay unchanged: LR4 at 120 Hz plus 10 ms, and the A/B classic chain the same (${"%.3f".format(cl)} ms)")
    check(abs(Woofer.delayMs(small) - Woofer.delayMs(off)) < 1e-9, "the low-mid band doesn't change the chain's delay compensation")
    val ab = peak(run(small.copy(lmAb = true), 0.5f, sine(300.0, 0.05)).y); val noBand = peak(run(off, 0.5f, sine(300.0, 0.05)).y)
    check(abs(db(ab) - db(noBand)) < 0.1, "band-only A/B mutes just the band")
    val prot = peak(run(small, 1f, sine(300.0, 0.01)).y); val noProt = peak(run(small.copy(lmAuto = false), 1f, sine(300.0, 0.01)).y)
    check(db(noProt / prot) > 4, "auto-protect at full volume turns the band down (${"%.1f".format(db(noProt / prot))} dB)")
    val rt = WooferParams.SMALL.copy(lmDb = 2, lmLoHz = 150, lmHiHz = 300, lmSlope = 12, lmPunch = 70, lmAuto = false, lmAb = true)
    check(WooferParams.decode(rt.encode()) == rt, "low-mid settings survive encode and decode")
    val old = WooferParams.SMALL.copy(preset = "Custom").encode().split(",").filter { !it.startsWith("lm") }.joinToString(",")
    check(WooferParams.decode(old)?.lmOn == false, "settings saved before low-mid decode with the band off")
    check(WooferParams.decode(WooferParams.SMALL.copy(lmOn = true).encode()) == WooferParams.SMALL, "an unedited Small speaker saved with the band on loads with it off (today's Small)")
    check(WooferParams.decode(WooferParams.SMALL.copy(lmOn = true, preset = "Custom").encode())?.lmOn == true, "a Custom band switched on stays on")
    check(small.copy(lmLoHz = 250, lmHiHz = 200).lmHiHz == 300, "the high edge stays 50 Hz above the low edge")
    // Timing: a 250 Hz burst (the band's centre is 219 Hz) through the Woofer is heard within 1 ms of its time.
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (12000 * Math.exp(-0.5 * (i / 300.0) * (i / 300.0)) * kotlin.math.cos(2 * Math.PI * 250 * i / 48000)).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = small.copy(lmPunch = 0) }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val buf = FloatArray(480)
    val env = DoubleArray(48000)
    for (k in 0 until 200) { r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L); for (i in 0 until 240) env[k * 240 + i] = abs(buf[2 * i].toDouble()) }
    var sw = 0.0; var st = 0.0
    for (n in env.indices) { val e = env[n] * env[n]; sw += e; st += e * n }
    check(abs(st / sw - pulseAt) <= 48, "a 250 Hz burst through the low-mid band is heard within 1 ms of its time (${"%.2f".format((st / sw - pulseAt) / 48.0)} ms)")
}

fun testMorePresets() {
    println("More presets (6 Dec 2026): values valid, distinct, named, described, no clamp at full scale, classic delay unchanged")
    fun run(p: WooferParams, vol: Float, sig: (Int) -> Double): Pair<Double, Long> {
        val w = Woofer(); w.reset(p, vol)
        var pk = 0.0
        for (k in 0 until 200) { w.prepare(p, 240, vol); for (i in 0 until 240) { val n = k * 240 + i; val y = abs(w.process(sig(n).toFloat()).toDouble()); if (n >= 24000 && y > pk) pk = y } }
        return pk to w.clamps
    }
    fun sine(hz: Double, amp: Double): (Int) -> Double = { n -> amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000) }
    val kick: (Int) -> Double = { n -> 0.6 * kotlin.math.sin(2 * Math.PI * 55.0 * n / 48000) + 0.39 * kotlin.math.sin(2 * Math.PI * 220.0 * n / 48000) * (if ((n / 12000) % 2 == 0) 1.0 else 0.0) }
    val ps = WooferParams.PRESETS
    check(ps.size == 10 && ps.map { it.preset }.toSet().size == ps.size && ps.map { it.copy(preset = "x").encode() }.toSet().size == ps.size, "${ps.size} presets, every name and every setting distinct")
    for (pr in ps) {
        check(pr.copy() == pr, "${pr.preset}: every value already inside its valid range")
        check(WooferParams.decode(pr.encode()) == pr, "${pr.preset}: survives encode and decode")
        check(WooferParams.preset(pr.preset) === pr, "${pr.preset}: adb name resolves")
        check(WooferParams.DESCRIPTIONS[pr.preset]?.isNotBlank() == true, "${pr.preset}: has a one-line description")
        if (pr !== WooferParams.CLASSIC) { val d = Woofer.delayMs(pr); check(d > 10 && d < 30, "${pr.preset}: compensated delay plausible (${"%.2f".format(d)} ms)") }
        for (vol in listOf(1f, 0.1f)) for ((name, sig) in listOf("60 Hz" to sine(60.0, 0.99), "250 Hz" to sine(250.0, 0.99), "kick 55+220 Hz" to kick)) {
            val hot = pr.copy(levelDb = 6)
            val (pk, cl) = run(hot, vol, sig)
            val db = 20 * kotlin.math.log10(pk.coerceAtLeast(1e-9))
            // Classic (hard knee) and Warm (+6 dB level and +12 dB of shelf and loudness at 10% volume) graze the ceiling: the limiter
            // lands on it and the last clamp trims a few samples by float rounding (peak still at the ceiling). Both are unchanged
            // presets; every new preset must not clamp at all.
            val known = pr === WooferParams.CLASSIC || pr === WooferParams.WARM
            check((cl == 0L || (known && cl <= 8)) && db <= pr.ceilingDb + 0.01, "${pr.preset} +6 dB, full-scale $name at volume ${(vol * 100).toInt()}%: ${if (cl == 0L) "no clamp" else "$cl samples grazed (rounding)"}, peak ${"%.2f".format(db)} dBFS")
        }
    }
    check(abs(Woofer.delayMs(WooferParams.CLASSIC) - Woofer.delayMs(120)) < 0.02, "classic delay unchanged (${"%.3f".format(Woofer.delayMs(WooferParams.CLASSIC))} ms)")
    for (pr in ps) check(abs(Woofer.delayMs(pr.copy(bypass = true)) - Woofer.delayMs(pr.crossoverHz)) < 0.02, "${pr.preset} A/B classic chain has the classic delay")
    check(!WooferParams.TIGHT.lmOn && !WooferParams.NIGHT.lmOn && !WooferParams.SAFE_MAX.lmOn && WooferParams.RUMBLE.lmOn && WooferParams.CLUB.lmOn, "low-mid: off in Tight, Night, Speaker-safe max; on in Rumble and Club")
    check(WooferParams.SAFE_MAX.hpHz == 80 && WooferParams.SAFE_MAX.protectDb >= 9 && WooferParams.TIGHT.hpHz == 60 && WooferParams.TIGHT.protectDb == 9, "Tight is hp60+protection 9; Speaker-safe max is hp80 with at least 9 dB protection")
    check(WooferParams.stepPreset("Classic", -1) === ps.last() && WooferParams.stepPreset(ps.last().preset, 1) === ps.first() && WooferParams.stepPreset("Custom", 1) === ps.first(), "Previous / Next wrap, and start from the ends on Custom")
}

fun testSpeakerGuard() {
    println("Speaker guard (6 Dec 2026): mute on loss, ignore flaps under 1 s, then volume to 20%")
    val g = SpeakerGuardLogic()
    check(!g.onLost(true, Renderer.BOTH, false, 0), "stereo: no action")
    check(!g.onLost(false, Renderer.WOOFER, false, 0), "guard off: no action")
    check(!g.onLost(true, Renderer.WOOFER, true, 0), "another external output still there: no action")
    check(g.onLost(true, Renderer.WOOFER, false, 1000), "woofer losing its speaker: mute now")
    check(g.onLost(true, Renderer.WOOFER, false, 1500) && g.lostAtMs == 1000L, "a second event inside the window keeps the first time")
    check(g.settle(1900, false, 12, 15) == null, "nothing decided before 1 s")
    val o = g.settle(2000, false, 12, 15)
    check(o != null && o.lowerTo == 3 && !o.flap, "after 1 s with no speaker: 12 of 15 goes to 3 (20%)")
    check(g.settle(2100, false, 12, 15) == null, "decided once")
    g.onLost(true, Renderer.WOOFER, false, 5000)
    val flap = g.settle(6000, true, 12, 15)
    check(flap != null && flap.flap && flap.lowerTo == null, "speaker back within 1 s: a flap, volume left alone")
    g.onLost(true, Renderer.WOOFER, false, 9000)
    val low = g.settle(10000, false, 2, 15)
    check(low != null && low.lowerTo == null, "already below 20%: volume left alone")
    check(SpeakerGuardLogic.lowVolume(150) == 30 && SpeakerGuardLogic.lowVolume(3) == 1, "20% rounds, at least 1")
}

fun testNotOnAir() {
    println("Library: nothing on air yet, and zero in µs")
    val a = LibraryItem("a", "Set A", "", 100, 1, ""); val b = LibraryItem("b", "Set B", "", 50, 1, "")
    val ed = Edition(1_000_000_000_000L, listOf(a, b)); val d = 60_000L
    fun utc(sec: Long) = ed.startNs + sec * 1_000_000_000L
    check(silentForSeconds(listOf(ed), d, utc(-30)) == 90L, "before the edition starts, its first sound is the delay plus the wait away")
    check(silentForSeconds(listOf(ed), d, utc(10)) == 50L, "after it starts, the playout delay is still silent")
    check(silentForSeconds(listOf(ed), d, utc(60)) == 0L, "music is on air once the delay has passed")
    check(shownAt(listOf(ed), d, utc(10))?.first === a, "while silent the first set is shown, not a made-up one")
    check(shownAt(listOf(ed), d, utc(60 + 110))?.first === b, "once on air the set at the ear is shown")
    // Hand-off 41: a new running order takes over inside the one stream, at its start plus D at the ear, with no silent gap.
    val nx = Edition(ed.startNs + 120 * 1_000_000_000L, listOf(b, a), number = 2)
    val eds = listOf(ed, nx)
    fun seg(t: Long) = Math.floorDiv(t - STREAM_EPOCH_NS, 1_000_000_000L)
    check(segmentAt(eds, seg(nx.startNs) - 1)?.first === b && segmentAt(eds, seg(nx.startNs) - 1)?.second == 19L, "the second before the switch is the old order's")
    check(segmentAt(eds, seg(nx.startNs))?.first === b && segmentAt(eds, seg(nx.startNs))?.second == 0L, "the switch second starts the new order's first set")
    check(segmentAt(eds, seg(ed.startNs) - 1) == null, "before the first edition, silence")
    check(silentForSeconds(eds, d, nx.startNs + 30 * 1_000_000_000L) == 0L && playingAt(eds, d, nx.startNs + 30 * 1_000_000_000L)?.first === a, "no silence while the switch is on its way to the ear")
    check(playingAt(eds, d, nx.startNs + d * 1_000_000L)?.first === b, "the ear hears the new order at its start plus D")
    check(upcomingEdition(eds, d, nx.startNs + 59 * 1_000_000_000L) === nx && upcomingEdition(eds, d, nx.startNs + d * 1_000_000L) == null, "the change counts down until it's heard")
    val ups = upNextAt(eds, d, ed.startNs + d * 1_000_000L + 10 * 1_000_000_000L, 3)
    check(ups.size == 3 && ups[0].item === b && !ups[0].newOrder && ups[0].heardNs == ed.startNs + (100 + 60) * 1_000_000_000L, "up next: B after A, at its time at the ear")
    check(ups[1].item === b && ups[1].newOrder && ups[1].was == null && ups[1].heardNs == nx.startNs + d * 1_000_000L, "then the new order at its set time, marked; no \"was\" when the old order had the same set there")
    check(ups[2].item === a && !ups[2].newOrder, "and on through the new order")
    check(fmtDuration(0.0) == "0 µs" && fmtMillis(0.0) == "0 µs", "zero reads in µs")
    check(fmtMicros(18.4899) == "18,490 µs" && fmtMicros(-0.3541) == "-354 µs" && fmtMicros(0.0) == "0 µs" && fmtMicros(Double.NaN) == "—", "calibration results read in whole µs")
    check(fmtMillis(0.4) == "400 µs" && fmtMillis(-0.4) == "-400 µs" && fmtMillis(3.0) == "3.0 ms", "under 1 ms in µs, 1 ms and up in ms")
}

fun testEvents() {
    println("Event log: one event per change, not one per second a state lasts")
    val s = 1_000_000_000L
    fun reading(
        t: Long, source: Source? = null, gps: Long = 0L, underruns: Int = 0, jumps: Int = 0, missing: Long = 0L,
        fetch: String? = null, fetchErrors: Int = 0, ntp: String? = null, route: String? = null,
    ) = Reading(t * s, null, source, 2e6, gps * s, underruns, jumps, missing, fetch, fetchErrors, ntp, route, null)
    check(shownMode(ClockMode.HOLD, Source.GPS, true) == ClockMode.GPS && shownMode(ClockMode.HOLD, Source.GPS, false) == ClockMode.HOLD, "satellites that pause stay in charge on the screens, lost ones don't")
    check(shownMode(ClockMode.HOLD, Source.NTP, true) == ClockMode.HOLD && shownMode(ClockMode.NTP, Source.NTP, true) == ClockMode.NTP && shownMode(null, null, true) == null, "and nothing else is relabelled")
    val d = EventDetector()

    check(d.update(reading(100)).isEmpty(), "a quiet start logs nothing")
    val first = d.update(reading(101, Source.NTP))
    check(first.size == 1 && first[0].lane == Lane.CLOCK && first[0].text.startsWith("Time source is internet time"), "first time source is logged")
    check(d.update(reading(102, Source.NTP)).isEmpty(), "no change logs nothing")
    check(d.update(reading(103, Source.NTP, gps = 78)).single().text.startsWith("First GPS time report"), "first GPS report is logged")
    check(d.update(reading(108, Source.NTP, gps = 78)).isEmpty(), "30 s without GPS isn't yet a loss")
    check(d.update(reading(109, Source.NTP, gps = 78)).single().text.startsWith("GPS lost"), "31 s without GPS is a loss")
    check(d.update(reading(110, Source.NTP, gps = 78)).isEmpty(), "a loss is logged once")
    check(d.update(reading(130, Source.NTP, gps = 130)).single().text.startsWith("GPS back after 52 s"), "GPS return gives the gap")
    check(d.update(reading(131, Source.GPS, gps = 131)).single().text.startsWith("Time source changed from internet time to GPS"), "a source change is logged")

    check(d.update(reading(132, Source.GPS, gps = 132, underruns = 3)).single().text.contains("×3"), "underruns are logged with their count")
    check(d.update(reading(133, Source.GPS, gps = 133, underruns = 3)).isEmpty(), "unchanged underruns log nothing")
    check(d.update(reading(134, Source.GPS, gps = 134, underruns = 3, jumps = 1)).single().text.startsWith("Audio was more than 20 ms out"), "a jump is logged")
    check(d.update(reading(135, Source.GPS, gps = 135, underruns = 3, jumps = 1, missing = 4800)).single().text.contains("100 ms"), "missing audio is logged in ms")

    fun later(t: Long, fetch: String? = null, fetchErrors: Int = 0, ntp: String? = null, route: String? = null) =
        reading(t, Source.GPS, gps = t, underruns = 3, jumps = 1, missing = 4800, fetch = fetch, fetchErrors = fetchErrors, ntp = ntp, route = route)
    check(d.update(later(140, fetch = "timeout", fetchErrors = 1)).single().text.startsWith("Can't reach the station: timeout"), "fetch failure is logged")
    check(d.update(later(141, fetch = "timeout", fetchErrors = 2)).isEmpty(), "ongoing fetch failure is logged once")
    check(d.update(later(150, fetchErrors = 5)).single().text == "Station reachable again after 10 s: 5 requests failed meanwhile", "fetch recovery gives time and count")
    check(d.update(later(151, ntp = "no reply")).single().lane == Lane.NET, "NTP failure is logged")
    check(d.update(later(155)).single().text.startsWith("Internet time reachable again after 4 s"), "NTP recovery is logged")
    check(d.update(later(156, route = "USB headset")).single().text.startsWith("Output is USB headset"), "first output route is logged")
    check(d.update(later(157)).isEmpty(), "losing the route reading logs nothing")
    check(d.update(later(158, route = "speaker")).single().text.startsWith("Output changed to speaker"), "route change is logged")

    println("Event log: a long silence is two lines, not one a second")
    val q = EventDetector()
    check(q.update(reading(10, missing = 48000)).single().text.contains("1.00 s"), "the start of a silence is logged")
    check((11L..59L).all { q.update(reading(it, missing = 48000 * (it - 9))).isEmpty() }, "the rest of it logs nothing")
    val r = EventDetector()
    r.update(reading(10, missing = 48000))
    for (t in 11L..20L) r.update(reading(t, missing = 48000 * (t - 9)))
    check(r.update(reading(21, missing = 48000 * 11)).isEmpty(), "1 s without loss doesn't end a silence")
    check(r.update(reading(22, missing = 48000 * 12)).isEmpty(), "more loss carries the same silence on")
    check(r.update(reading(25, missing = 48000 * 12)).single().text == "Audio back after 12 s: 12.0 s of sound was missing", "the end gives its length and the audio lost")
    check(r.update(reading(26, missing = 48000 * 12)).isEmpty(), "the end is logged once")

    println("Durations: adaptive units at three significant figures")
    for ((ns, want) in listOf(70.0 to "70 ns", 3_000.0 to "3.00 µs", 38_400.0 to "38.4 µs", 800_000.0 to "800 µs", 3_200_000.0 to "3.20 ms", 1_400_000_000.0 to "1.40 s", -5_000_000.0 to "5.00 ms", Double.NaN to "—")) {
        check(fmtDuration(ns) == want, "$ns ns reads as ${fmtDuration(ns)}")
    }
    check(fmtSigned(-1_200_000.0) == "−1.20 ms" && fmtSigned(3_000.0) == "+3.00 µs", "signed durations show their sign")
    val gpsErr = EventDetector().update(Reading(s, null, Source.GPS, 70.0, 0L, 0, 0, 0L, null, 0, null, null, null))
    check(gpsErr.single().text == "Time source is GPS (±70 ns): this is what playback now follows", "a GPS error no longer reads as ±0.0 ms")

    println("GPS: a report with no real date is refused")
    check(!gpsDateValid(315_964_002_822_084_299L + 793_181_674_796L), "the Pixel's first report, which reads as 1980, is refused")
    check(gpsDateValid(1_793_626_846_987_839_256L + 827_012_160_925L), "its first good report is accepted")

    println("Event log: a failure logs each distinct message once")
    val fd = EventDetector()
    fun ntpFail(t: Long, error: String?) =
        fd.update(Reading(t * s, null, null, Double.NaN, 0L, 0, 0, 0L, null, 0, error, null, null)).filter { it.text.contains("internet time", ignoreCase = true) }.map { it.text }
    check(ntpFail(1, "ntp1: timed out") == listOf("Can't reach internet time: ntp1: timed out. Using satellites if they are on"), "the first error logs as failing")
    check(ntpFail(17, "ntp2: timed out") == listOf("Still can't reach internet time: ntp2: timed out"), "a new message logs as still failing")
    check(ntpFail(33, "ntp1: timed out").isEmpty() && ntpFail(49, "ntp2: timed out").isEmpty(), "cycling back through the servers logs nothing")
    check((0 until 20).sumOf { ntpFail(65L + it, "varying $it").size } == 6, "messages that vary each time stop at the cap")
    check(ntpFail(100, null).single().startsWith("Internet time reachable again"), "recovery logs once")
    check(ntpFail(101, "ntp2: timed out") == listOf("Can't reach internet time: ntp2: timed out. Using satellites if they are on"), "a new failure starts afresh")

    println("Event log: tightening needs a real, lasting improvement")
    val td = EventDetector()
    fun tight(t: Long, err: Double, sats: Int = 9) =
        td.update(Reading(t * s, null, Source.GPS, err, t * s, 0, 0, 0L, null, 0, null, null, null, sats)).filter { it.text.startsWith("Timing tightened") }
    check(tight(200, 3.2e6).isEmpty(), "the first estimate is only a baseline")
    check(tight(201, 0.8e6).isEmpty() && td.tighteningFromNs.isNaN(), "an improvement doesn't show while it's being confirmed")
    check(tight(205, 0.8e6).isEmpty(), "and isn't logged before 10 s")
    check(tight(211, 0.8e6).single().text == "Timing tightened from ±3.20 ms to ±800 µs, 9 satellites: keeping the better time", "after 10 s it's logged once, with the figures")
    check(td.tighteningFromNs == 3.2e6, "and the screens show it from then, with the figure it improved on")
    check(tight(212, 0.8e6).isEmpty() && td.tighteningFromNs == 3.2e6, "it isn't repeated, and still shows")
    check(tight(213, 0.75e6, sats = 14).isEmpty() && tight(230, 0.75e6, sats = 14).isEmpty(), "more satellites with little improvement log nothing")
    check(td.tighteningFromNs.isNaN(), "and the screens stop showing it after 10 s")
    check(tight(231, 5e6).isEmpty(), "getting worse logs nothing here")
    check(tight(232, 2e6).isEmpty() && tight(240, 5e6).isEmpty() && tight(251, 2e6).isEmpty(), "a brief improvement that doesn't last logs nothing")
    val quiet = EventDetector()
    fun routine(t: Long, err: Double) = quiet.update(Reading(t * s, null, Source.GPS, err, t * s, 0, 0, 0L, null, 0, null, null, null, 9)).filter { it.text.startsWith("Timing tightened") }
    routine(300, 90_000.0)
    check(routine(301, 40_000.0).isEmpty() && routine(320, 40_000.0).isEmpty(), "changes below 0.1 ms are routine and log nothing")

    var sunk = 0
    val log = EventLog(keep = 2) { sunk++ }
    for (i in 1..3) log.add(Event(i.toLong(), null, Lane.AUDIO, "e$i"))
    check(log.total == 3 && sunk == 3, "every event reaches the file, even past the screen limit")
    check(log.latest()?.text == "e3" && log.recent(10).map { it.text } == listOf("e3", "e2"), "the screen gets the newest first, within its limit")
    log.add(Event(4, null, Lane.NET, "Mesh: conn {\"peer\":\"ce19\"}"))
    check(log.latest()!!.text.startsWith("Mesh: ") && log.told()?.text == "e3", "Home shows no line of the engine's own, the log does")
}

/**
 * Plays [seconds] of stream after an outage that left the buffer empty, on a link where each fetch takes [fetchS].
 * Returns (seconds until the first sound, the share of the stream heard). Fetches one at a time, as StreamClient does.
 */
fun recovery(fetchS: Double, seconds: Int, skipAhead: Boolean): Pair<Double, Double> {
    val arrived = HashMap<Long, Double>()
    var t = 0.0
    while (t < seconds) {
        val heard = kotlin.math.floor(t).toLong()
        val useful = if (skipAhead) kotlin.math.floor(t + 1.5 * fetchS).toLong() else heard - 1
        val n = FetchPlan.next(heard - 1, heard + 60, useful) { arrived.containsKey(it) } ?: break
        t += fetchS
        arrived[n] = t
    }
    var heardS = 0.0
    var firstSound = Double.NaN
    for (n in 0 until seconds.toLong()) {
        val at = arrived[n] ?: continue
        val part = (n + 1 - maxOf(n.toDouble(), at)).coerceAtLeast(0.0)
        if (part > 0 && firstSound.isNaN()) firstSound = maxOf(n.toDouble(), at)
        heardS += part
    }
    return firstSound to heardS / seconds
}

fun testFetchPlan() {
    println("Fetching: skip what can't arrive in time, so the audio comes back soon after the link does")
    val have = setOf(10L, 11L, 12L, 14L)
    check(FetchPlan.next(9, 20, 10) { it in have } == 13L, "fills the first hole it can still reach")
    check(FetchPlan.next(9, 20, 15) { it in have } == 15L, "skips holes that will have passed")
    check(FetchPlan.next(9, 15, 15) { it in have + 15 } == 9L, "then goes back for the rest of the window")
    check(FetchPlan.next(10, 12, 10) { it in have } == null, "nothing to do when the window is full")

    val (oldFirst, _) = recovery(0.9, 300, skipAhead = false)
    val (newFirst, newShare) = recovery(0.9, 300, skipAhead = true)
    println("         link at 0.9 s a segment: sound after %.1f s, was %.1f s".format(newFirst, oldFirst))
    check(newFirst <= 3.0, "a link just above real time is heard again within 3 s")
    check(oldFirst > 5.0, "starting from the second being heard took far longer (why this exists)")
    check(newShare > 0.95, "and then plays with almost nothing missing")
    val (slowFirst, slowShare) = recovery(1.1, 300, skipAhead = true)
    val (_, oldSlowShare) = recovery(1.1, 300, skipAhead = false)
    println("         link at 1.1 s a segment: heard %.0f%%, was %.0f%%".format(slowShare * 100, oldSlowShare * 100))
    check(slowFirst <= 3.0 && slowShare > 0.75, "a link below real time still plays most of the stream")
    check(oldSlowShare < 0.05, "where starting from the second being heard played almost nothing")
}

fun testLibrary() {
    println("Library")
    check(tooFastNote(5_000_000L, 5.6).contains("0.1% rate limit") && tooFastNote(-5_000_000L, 5.6).contains("5.6 s"), "the rate limit note, with its percent sign, doesn't crash")
    check(gapWord(5L) == "Dragging" && gapWord(-5L) == "Rushing" && gapWord(0L) == "In step", "a held gap means dragging, its opposite rushing")
    check(nudgeWord(0.001) == "Catching-up" && nudgeWord(-0.001) == "Slowing-down", "a faster nudge is catching-up, a slower one slowing-down")
    val a = LibraryItem("a", "A", "", 3, 0, ""); val b = LibraryItem("b", "B", "", 2, 0, "")
    val e = Edition(1000L, listOf(a, b))
    check(e.at(0)!!.first === a && e.at(0)!!.second == 0L && e.at(2)!!.second == 2L, "segments fall in the first set")
    check(e.at(3)!!.first === b && e.at(3)!!.second == 0L, "the next set starts straight after")
    check(e.at(5)!!.first === a && e.at(5)!!.second == 0L && e.at(-1)!!.first === b, "and the library loops")
    check(e.dueOrder(3).map { it.id } == listOf("b", "a"), "what plays soonest downloads first")
    val next = Edition(5000L, listOf(b))
    check(editionAt(listOf(e, next), 4999L) === e && editionAt(listOf(e, next), 5000L) === next, "a new edition takes over exactly on time")
    check(editionAt(listOf(next), 10L) === next && editionAt(emptyList(), 10L) == null, "before the first edition starts, it's still the one to prepare")
    check(Edition(0L, emptyList()).at(4) == null, "an empty library has nothing to play")
    check(Edition(1000L, listOf(a, b), fromS = 3).at(0)!!.first === b && Edition(1000L, listOf(a, b), fromS = 3).at(2)!!.first === a, "an edition can start part-way round its loop, at the set after the one that ended")
    // Ogg pages with a packet running across two of them.
    fun page(body: ByteArray, lacing: List<Int>) = "OggS".toByteArray() + ByteArray(22) + byteArrayOf(lacing.size.toByte()) + lacing.map { it.toByte() }.toByteArray() + body
    val tmp = java.io.File.createTempFile("opus", ".ogg")
    try {
        val head = "OpusHead".toByteArray() + ByteArray(11)
        val tags = "OpusTags".toByteArray()
        val big = ByteArray(300) { 7 }
        tmp.writeBytes(page(head + tags, listOf(head.size, tags.size)) + page(big.copyOf(255), listOf(255)) + page(big.copyOfRange(255, 300) + byteArrayOf(9), listOf(45, 1)))
        OpusFile(tmp).use { f ->
            val spans = OpusBlock.spans(f.block(0))
            check(spans != null && spans[0].second == 300 && spans[1].second == 1 && spans[2].second == 3, "a packet across two pages joins up, and silence fills the block")
            check(OpusBlock.spans(f.block(5)) != null, "past the end of the file there's still a whole block")
        }
    } finally { tmp.delete() }
}

fun testOpusBlock() {
    println("Opus blocks")
    val out = java.io.ByteArrayOutputStream()
    for (i in 0 until OpusBlock.PACKETS) { val size = 3 + i; out.write(size and 255); out.write(size shr 8); repeat(size) { out.write(i) } }
    val block = out.toByteArray()
    val spans = OpusBlock.spans(block)
    check(spans != null && spans.size == OpusBlock.PACKETS && spans[7].second == 10 && block[spans[7].first].toInt() == 7, "a block splits into its packets")
    check(OpusBlock.spans(block.copyOf(block.size - 1)) == null, "a cut-off block is refused")
    check(OpusBlock.spans(block + byteArrayOf(1, 0, 9)) == null, "a block with too many packets is refused")
    val head = OpusBlock.head()
    check(String(head, 0, 8) == "OpusHead" && head.size == 19 && head[9].toInt() == 2 && head[10].toInt() == 0 && head[11].toInt() == 0, "the decoder's header has stereo and no skipped samples")
}

fun testOutputKinds() {
    println("What a Bluetooth output is, and why a calibration test stopped")
    check(bluetoothKindOf(0x0408) == OutputKind.CAR && bluetoothKindOf(0x0420) == OutputKind.CAR, "a car is a car, also when it says hands-free")
    check(bluetoothKindOf(0x0418) == OutputKind.HEADPHONES && bluetoothKindOf(0x0404) == OutputKind.HEADPHONES && bluetoothKindOf(null) == OutputKind.HEADPHONES, "headphones and headsets, and anything unknown")
    check(listOf(0x0414, 0x041C, 0x0428).all { bluetoothKindOf(it) == OutputKind.PORTABLE_SPEAKER }, "speakers and a hi-fi")
    val said = EarcupStop.entries.map { it.words("My Car") }
    check(said.none { "error" in it.lowercase() || "null" in it } && EarcupStop.OUTPUT_ROUTE.words("My Car").contains("My Car"), "each reason has plain words")
    check(EarcupStop.entries.none { ',' in it.log } && EarcupStop.entries.map { it.log }.toSet().size == EarcupStop.entries.size, "and its own line in the file")
}

fun testEarcupAnalysis() {
    println("Earcup analysis")
    val rnd = Random(7)
    val click = Earcup.click()
    fun recording(lagMs: Double, gain: Float, noise: Float, wobbleMs: Double = 0.0): Pair<FloatArray, LongArray> {
        val rec = FloatArray(Earcup.RATE * 7) { (rnd.nextFloat() - 0.5f) * 2 * noise }
        val expected = LongArray(Earcup.CLICKS) { (Earcup.RATE + it * Earcup.SPACING_S * Earcup.RATE).toLong() }
        for ((i, e) in expected.withIndex()) {
            val wobble = if (i % 2 == 0) wobbleMs else -wobbleMs
            val at = e.toInt() + ((lagMs + wobble) * Earcup.RATE / 1000).toInt()
            for (j in click.indices) rec[at + j] += click[j] * gain
        }
        return rec to expected
    }
    fun leg(lagMs: Double, gain: Float = 0.5f, noise: Float = 0.002f, wobbleMs: Double = 0.0): EarcupLeg? {
        val (rec, expected) = recording(lagMs, gain, noise, wobbleMs)
        return analyseLeg(rec, expected, click)
    }
    val pass = earcupVerdict(leg(40.0), leg(220.0))
    check(pass is EarcupOutcome.Pass && abs(pass.laterMs - 180.0) < 0.1, "finds how much later the headphones are: ${(pass as? EarcupOutcome.Pass)?.laterMs}")
    val quiet = earcupVerdict(leg(40.0, 0.002f, 0.0005f), leg(220.0, 0.002f, 0.0005f))
    check(quiet is EarcupOutcome.Fail && quiet.fault == EarcupFault.TOO_QUIET, "a quiet recording says too quiet")
    val noisy = earcupVerdict(leg(40.0, 0.05f, 0.6f), leg(220.0, 0.05f, 0.6f))
    check(noisy is EarcupOutcome.Fail && noisy.fault == EarcupFault.TOO_NOISY, "a click lost in noise says too noisy: ${(noisy as? EarcupOutcome.Fail)?.fault ?: "passed"}")
    val wobbly = earcupVerdict(leg(40.0), leg(220.0, wobbleMs = 4.0))
    check(wobbly is EarcupOutcome.Fail && wobbly.fault == EarcupFault.DISAGREE, "clicks that won't hold still say readings disagree")
    check(earcupVerdict(null, leg(220.0)) is EarcupOutcome.Fail, "a leg with nothing to search gives no value")
    // Headphones that take a moment: the delay starts long and comes down over [start], or the first clicks are swallowed (NaN).
    fun settling(start: List<Double>): EarcupLeg? {
        val rec = FloatArray(Earcup.RATE * 11) { (rnd.nextFloat() - 0.5f) * 0.004f }
        val expected = LongArray(Earcup.ALL) { (Earcup.RATE + it * Earcup.SPACING_S * Earcup.RATE).toLong() }
        for ((i, e) in expected.withIndex()) { val ms = 220.0 + (start.getOrNull(i) ?: 0.0); if (!ms.isNaN()) for (j in click.indices) rec[(e + ms * Earcup.RATE / 1000).toInt() + j] += click[j] * 0.5f }
        return analyseLeg(rec, expected, click, Earcup.PRACTICE)
    }
    settling(listOf(35.0, 12.0, 4.0)).let { l -> check(l!!.practice == 3 && abs(l.peakMs - 220) < 0.1 && l.readingsMs.size == 13 && abs(l.firstMs - 35) < 0.1, "headphones that settle after three clicks: counting starts at the fourth (first was ${"%.1f".format(l.firstMs)} ms out)") }
    settling(listOf(Double.NaN, Double.NaN)).let { l -> check(l!!.practice == 2 && abs(l.peakMs - 220) < 0.1 && l.readingsMs.size == 14, "a speaker that sleeps through two clicks: they don't count") }
    settling(emptyList()).let { l -> check(l!!.practice == 1 && l.readingsMs.size == 15, "steady from the start: only the first is left out") }
    warmUp().let { w -> check(w.maxOf { abs(it) } < 0.03f && abs(w[0] - w.last()) < 0.003f && kotlin.math.sqrt(w.sumOf { (it * it).toDouble() } / w.size) in 0.002..0.01 && warmGain(0) == 0f && warmGain(24000) == 1f, "the warm-up sound is quiet, has no seam and fades in") }
}

fun testCalibration() {
    println("Calibration arithmetic")
    fun near(a: Double, b: Double) = abs(a - b) < 1e-9
    fun steady(ms: Double) = summarise(DoubleArray(9) { ms + (it - 4) * 0.01 })

    // Output latencies and mic latencies the test knows, and the handshake isn't told.
    val outA = 45.0; val outB = 25.0; val micA = 80.0; val micB = 33.0; val dist = 1.2
    val atA = steady((outA + micA) - (outB + dist + micA))
    val atB = steady((outA + dist + micB) - (outB + micB))
    val h = handshake(atA, atB, 0.2)!!
    check(near(h.laterMs, 20.0), "handshake finds the output difference, whatever the mics and distance: ${h.laterMs}")
    check(near(h.distanceMs, dist), "handshake also recovers the distance: ${h.distanceMs}")
    check(handshake(null, atB, 0.2) == null, "a phone that heard nothing gives no handshake")
    check(handshake(summarise(doubleArrayOf(20.0, 20.0)), atB, 0.2) == null, "too few readings give no handshake")
    check(handshake(summarise(DoubleArray(9) { 20.0 + it * 3 }), atB, 0.2) == null, "scattered readings give no handshake")
    check(handshake(steady(0.0), steady(40.0), 0.2) == null, "phones too far apart give no handshake")

    check(LatencyTable.lookup(RouteKey("SM-A166B", "speaker")).source == CalSource.TABLE, "a listed route comes from the table")
    val unknown = LatencyTable.lookup(RouteKey("SM-A166B", "Bluetooth"))
    check(unknown.source == CalSource.NONE && unknown.lagMs == 0.0 && unknown.plusMinusMs >= 100.0, "an unlisted route claims nothing")
}

fun testParty() {
    println("Party here")
    fun card(playing: Boolean = true, clock: Double = 0.3, delay: Double = 2.4, test: Int = 7, joined: Boolean = true) = PartyCard("moto g32", joined, playing, PartyOut.SPEAKER, clock, delay, test)
    val back = PartyWire.read(PartyWire.pack(PartyCard("Bad\u0007 name\u202E of forty letters and then a good many more", true, true, PartyOut.PORTABLE, 0.35, Double.NaN, -9, 51234)))!!
    check(back.joined && back.playing && back.out == PartyOut.PORTABLE && abs(back.clockMs - 0.35) < 1e-6 && !back.measured && back.test == -9 && back.port == 51234 && back.model.length <= 40 && back.model.all { it in ' '..'~' }, "a phone's word on itself survives the trip, with plain letters only")
    check(PartyWire.read(SpeakerWire.wrap(null, byteArrayOf(10, 0, 0, 5), 47813, SpeakerWire.plain(SpeakerWire.STOP, 7))) == null && SpeakerWire.unwrap(PartyWire.pack(card()))?.let { SpeakerWire.read(it.packet, it.packet.size) } == null, "the party's messages and the speaker test's aren't taken for each other")
    val rnd = Random(5); var fine = true
    repeat(20_000) { val b = PartyWire.pack(card()); repeat(rnd.nextInt(1, 6)) { b[rnd.nextInt(b.size)] = rnd.nextInt().toByte() }
        try { PartyWire.read(b.copyOf(rnd.nextInt(b.size + 9)))?.let { c -> guestWords(c, null); if (c.clockMs < 0 || c.delayMs < 0 || c.model.isEmpty()) fine = false } } catch (e: Exception) { fine = false } }
    check(fine, "20,000 broken messages do no harm")
    val l = PartyList()
    l.take("a", "SAND COCONUT CRANE", card(), 1000); l.take("b", null, card(playing = false), 1500); l.take("a", "SAND COCONUT CRANE", card(playing = false), 3000)
    check(l.here(3000).map { it.key } == listOf("a", "b") && !l.here(3000)[0].card.playing, "phones keep the order they came in, and their latest word counts")
    check(l.here(11_000).map { it.key } == listOf("a"), "one that says nothing for 9 s has gone")
    l.take("a", null, card(joined = false), 11_100); check(l.here(11_100).isEmpty(), "and one that says goodbye goes at once")
    repeat(300) { l.take("k$it", null, card(), 20_000) }; check(l.here(20_000).size == PartyList.MOST, "a crowd of strangers is cut at ${PartyList.MOST}")
    val g = listOf(PartyGuest("a", "SAND COCONUT CRANE", card(), 0), PartyGuest("b", null, card(delay = 3.0), 0))
    partyFace(true, card(), g, 2).let { check(it.chip == "3 HERE" && it.headline == "All 3 playing" && it.detail == "In step to ±3,865 µs", "three playing: ${it.headline}. ${it.detail}") }
    check(partyFace(true, card(playing = false), g, 2).headline == "2 of 3 playing" && partyFace(true, card(), g.take(1), 1).headline == "Both playing", "some playing; both playing")
    check(partyFace(true, card(delay = Double.NaN), g, 2).detail == "1 of 3 not measured yet", "a speaker nobody measured: no figure is claimed")
    check(partyFace(true, card(clock = Double.NaN), g.take(1), 1).detail == "Getting the time", "nor without the time")
    check(partyFace(false, null, emptyList(), 0).chip == "NOBODY YET" && partyFace(false, null, emptyList(), 1).headline == "1 phone on this Wi-Fi" && partyFace(false, null, g, 2).headline == "A party of 2 is on here" && partyFace(true, card(), emptyList(), 0).chip == "WAITING", "nobody; someone near; a party without this phone; the first one here")
    // Clocks measured against each other.
    fun gap(ahead: Double, mine: Double, theirs: Double, up: Double = 1.2, down: Double = 1.6): PartyGap? {
        val g = GapLimits()
        val t0 = 1_798_000_000_000_000_000L
        repeat(24) { i ->
            val t = t0 + i * 6_000_000L
            fun u(x: Double) = t + ((x + ahead) * 1e6).toLong()
            val a = up + rnd.nextDouble() * 4; val b = down + rnd.nextDouble() * 4
            g.add(t, u(a), u(a + 0.05), t + ((a + 0.05 + b) * 1e6).toLong(), theirs) }
        return g.gap(0, mine)
    }
    gap(-3.2, 1.0, 26.0)!!.let { check(abs(it.ms + 3.2) <= it.pmMs && it.pmMs < 2.0 && it.count == 24, "another phone's clock, 3,200 µs behind: found ${fmtMicros(it.ms)} ±${fmtMicros(it.pmMs)}") }
    check(GapLimits().apply { repeat(3) { add(0, 10, 20, 30, 0.1) } }.gap(0, 1.0) == null && GapLimits().apply { add(0, 1000, 1010, 2000, 0.1); repeat(4) { add(0, 900_000_000, 900_000_010, 2000, 0.1) } }.gap(0, 1.0) == null, "too few answers, or a clock moved meanwhile: no figure")
    fun with(vararg gs: PartyGap?) = gs.mapIndexed { i, x -> PartyGuest("$i", null, card(), 0, "10.0.0.$i", x) }
    val near = with(gap(-3.2, 1.0, 26.0), gap(0.4, 1.0, 0.9))
    partySpreadMs(card(), near).let { check(it in 6.0..10.0 && partyFace(true, card(), near, 2).detail != "", "measured, three sounds are within ${fmtMicros(it)}, though one clock claims only ±26 ms") }
    check(partySpreadMs(card(), with(gap(1.0, 1.0, 1.0), null)).isNaN() && partySpreadMs(null, near).isNaN(), "not all measured yet: no such figure")
    check(oddClock(near) == null && oddClock(with(gap(-20.0, 1.0, 26.0), gap(0.4, 1.0, 0.9))) == null, "clocks that differ by no more than they claim: nothing to say")
    oddClock(with(gap(27.4, 0.5, 0.2), gap(0.4, 0.5, 0.9)))!!.let { check(it.who == 0 && abs(it.offMs - 27.4) < 3, "a phone 27 ms out that claims ±0.2: named, ${fmtMicros(it.offMs)} ahead") }
    oddClock(with(gap(-27.0, 0.2, 0.3), gap(-27.6, 0.2, 0.9)))!!.let { check(it.who == -1 && it.offMs in 24.0..30.0, "this phone the odd one out: it says so, ${fmtMicros(it.offMs)} ahead") }
    check(oddClock(with(gap(27.4, 0.5, 0.2)))!!.who == null && oddClock(with(gap(27.4, 0.5, 0.2), null))!!.who == null && oddClock(emptyList()) == null, "only two phones: they disagree, and there's no telling which is wrong")
    val pl = PartyList(); pl.take("a", null, card().let { PartyCard(it.model, true, true, it.out, 1.0, 1.0, 0, 5000) }, 100, "10.0.0.2"); pl.take("b", null, card(), 100, "10.0.0.3")
    check(pl.next(100, 10_000)?.key == null && pl.next(20_000, 10_000) == null, "nobody to ask yet, or gone")
    pl.take("a", null, PartyCard("x", true, true, PartyOut.SPEAKER, 1.0, 1.0, 0, 5000), 30_000, "10.0.0.2"); val asked = pl.next(30_000, 10_000); pl.measured("a", PartyGap(1.0, 1.0, 1.0, 1.0, 30_000, 24)); pl.take("a", null, PartyCard("x", true, true, PartyOut.SPEAKER, 1.0, 1.0, 0, 5000), 32_000, "10.0.0.2")
    check(asked?.key == "a" && pl.next(33_000, 10_000) == null && pl.here(33_000)[0].gap?.ms == 1.0, "each is asked in turn, not too often, and keeps its figure")
    check(heardHere(7, card()) && !heardHere(0, card(test = 0)) && !heardHere(7, card(test = 8)), "heard here: only after the same speaker test")
    partyPlaces(5).let { p -> check(p[0].second > 0.99f && p.all { abs(it.first * it.first + it.second * it.second - 1) < 1e-5 }, "you stand nearest in the circle") }
}

/** A made-up track at a known tempo: kick on beats 1 and 3 (1 louder), snare on 2 and 4, hi-hats on the off-beats, a little timing jitter, and a bass line. */
fun beatTrack(bpm: Double, secs: Int, seed: Int, firstBeatS: Double): Pair<FloatArray, DoubleArray> {
    val rate = 48000
    val rnd = Random(seed)
    val pcm = FloatArray(rate * secs)
    for (i in pcm.indices) pcm[i] = (rnd.nextFloat() - 0.5f) * 0.01f + 0.03f * sin(2 * Math.PI * 55.0 * i / rate).toFloat()
    val period = 60.0 / bpm
    val onsets = ArrayList<Double>()
    var k = 0
    while (firstBeatS + k * period < secs - 1.0) {
        val t = firstBeatS + k * period
        onsets.add(t)
        val at = ((t + (rnd.nextFloat() - 0.5) * 0.003) * rate).toInt()
        val bar = k % 4
        if (bar == 0 || bar == 2) for (j in 0 until 7000) if (at + j < pcm.size) pcm[at + j] += ((if (bar == 0) 0.9f else 0.6f) * sin(2 * Math.PI * 60.0 * j / rate) * Math.exp(-j / 1500.0)).toFloat()
        else {
            var lp = 0f; var lp2 = 0f
            for (j in 0 until 7000) if (at + j < pcm.size) {
                val x = rnd.nextFloat() - 0.5f
                lp += 0.35f * (x - lp); lp2 += 0.35f * (lp - lp2)
                pcm[at + j] += (3.0f * (lp - lp2) * Math.exp(-j / 2200.0)).toFloat()
            }
        }
        val hat = at + (period * rate / 2).toInt()
        for (j in 0 until 500) if (hat + j < pcm.size) pcm[hat + j] += (rnd.nextFloat() - 0.5f) * 0.2f * Math.exp(-j / 150.0).toFloat()
        k++
    }
    return pcm to onsets.toDoubleArray()
}

fun blocks(pcm: FloatArray, from: Int, count: Int): List<ShortArray> = (from until from + count).map { sec ->
    val b = ShortArray(48000 * 2)
    for (i in 0 until 48000) { val v = (pcm[sec * 48000 + i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); b[2 * i] = v; b[2 * i + 1] = v }
    b
}

fun testBeatGrid() {
    println("Beat grid (tempo, where the beats fall, which starts the bar)")
    val bpm = 126.0
    val (pcm, onsets) = beatTrack(bpm, 48, 11, 0.37)
    val grid = BeatGrid()
    val period = 60.0 / bpm * 48000
    var windows = 0; var good = 0; var worstPhaseMs = 0.0; var worstTempo = 0.0; var barOk = 0
    val barStarts = ArrayList<Double>()
    for (w in 0..2) {
        val r = grid.analyse(8L * w, blocks(pcm, 8 * w, 16))
        if (r == null) { println("   window $w: no grid (${grid.lastNote})"); continue }
        windows++
        // Where the true beats fall, relative to the grid's beat.
        val offs = onsets.map { t -> val d = (t * 48000 - r.phaseSample) / r.periodSamples; (d - Math.round(d)) * r.periodSamples }
        val tempoErr = abs(r.periodSamples - period) / period
        val phaseMs = offs.sortedBy { abs(it) }.take(offs.size / 2).map { abs(it) }.average() * 1000 / 48000
        worstPhaseMs = maxOf(worstPhaseMs, phaseMs); worstTempo = maxOf(worstTempo, tempoErr)
        if (tempoErr < 0.003 && phaseMs < 5.0) good++
        // The bar starts on the beats that carry the loud kick: onsets 0, 4, 8, ...
        val k0 = Math.round((onsets[0] * 48000 - r.phaseSample) / r.periodSamples).toInt()
        if (Math.floorMod(k0 - r.barOffset, 4) == 0) barOk++
        val barStart = (r.phaseSample + r.barOffset * r.periodSamples) / 48000.0 % (4 * r.periodSamples / 48000.0)
        barStarts.add(barStart)
        println("   window $w: ${"%.2f".format(60 * 48000 / r.periodSamples)} per minute, beats within ${"%.1f".format(phaseMs)} ms, confidence ${"%.2f".format(r.confidence)}, bar start ${if (Math.floorMod(k0 - r.barOffset, 4) == 0) "on the loud kick" else "elsewhere"}")
    }
    check(windows == 3 && good == 3, "tempo within 0.3% and beats within 5 ms, in every window (worst ${"%.2f".format(worstTempo * 100)}%, ${"%.1f".format(worstPhaseMs)} ms)")
    val barSpan = 4 * period / 48000.0
    val spread = barStarts.maxOf { b -> barStarts.maxOf { c -> val d = Math.abs(b - c); minOf(d, barSpan - d) } }
    check(barOk >= windows - 1, "the bar starts on the loud kick in all but at most one window ($barOk of $windows)")
    check(spread < 0.01, "the windows agree on where bars start, to within 10 ms (spread ${"%.1f".format(spread * 1000)} ms)")
    // The same blocks give the same grid however they are reached: no state is kept between calls.
    val a = grid.analyse(8, blocks(pcm, 8, 16)); val b = BeatGrid().analyse(8, blocks(pcm, 8, 16))
    check(a != null && b != null && a.periodSamples == b.periodSamples && a.phaseSample == b.phaseSample && a.barOffset == b.barOffset, "two analysers given the same blocks agree exactly")
    // Resolving: a window without a beat borrows the next good grid; the bar start is a vote.
    val g0 = grid.analyse(0, blocks(pcm, 0, 16)); val g1 = grid.analyse(8, blocks(pcm, 8, 16)); val g2 = grid.analyse(16, blocks(pcm, 16, 16))
    val map = mapOf<Long, BeatGrid.Result?>(0L to g0, 1L to null, 2L to g2, 3L to g1, 4L to g1, 5L to g1)
    val res = BeatGrid.resolve(1, map)
    check(res != null && g2 != null && res.phaseSample == g2.phaseSample, "a window with no beat borrows the next good grid")
    check(BeatGrid.resolve(0, mapOf(0L to g0)) == null, "nothing is resolved until the windows it needs are analysed")
    // Noise alone has no beat.
    val rnd = Random(3)
    val noise = FloatArray(48000 * 18) { (rnd.nextFloat() - 0.5f) * 0.2f }
    check(BeatGrid().analyse(0, blocks(noise, 0, 16)) == null, "steady noise has no clear beat")
    // A different tempo is followed.
    val (pcm2, _) = beatTrack(100.0, 20, 5, 0.2)
    val r2 = BeatGrid().analyse(0, blocks(pcm2, 0, 16))
    check(r2 != null && abs(60 * 48000 / r2.periodSamples - 100.0) < 0.5, "a track at 100 per minute is found at 100 per minute")
}

/** GPS against internet time: only a gap beyond internet time's own error counts, and only after 10 s. */
fun testClockCheck() {
    println("Clock check (GPS against internet time)")
    val s = 1_000_000_000L
    fun reading(t: Long, diffMs: Double, ntpErrMs: Double) =
        Reading(t * s, null, Source.GPS, 2e5, t * s, 0, 0, 0L, null, 0, null, null, null, 0, diffMs * 1e6, ntpErrMs * 1e6)
    val a = EventDetector()
    val noisy = (1..40L).flatMap { a.update(reading(it, if (it % 2 == 0L) 70.0 else -60.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(!a.clockCheckFailed && noisy.isEmpty(), "normal internet-time noise (±70 ms against ±150 ms) never fails the check")
    val b = EventDetector()
    val early = (1..6L).flatMap { b.update(reading(it, 1000.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(!b.clockCheckFailed && early.isEmpty(), "a 1 s gap isn't flagged until it has lasted 10 s")
    val later = (7..20L).flatMap { b.update(reading(it, 1000.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(b.clockCheckFailed && later.size == 1 && later[0].text.contains("1.00 s"), "a 1 s gap that lasts fails the check, with one event naming the size")
    val back = (21..40L).flatMap { b.update(reading(it, -44.0, 260.0)) }.filter { it.text.contains("clock check passed") }
    check(!b.clockCheckFailed && back.size == 1, "and passes again, once, when the clocks agree for 10 s")
    val c = EventDetector()
    (1..30L).forEach { c.update(reading(it, 120.0, 400.0)) }
    check(!c.clockCheckFailed, "a gap inside internet time's own error (120 ms against ±400 ms) is not a failure")
    val d = EventDetector()
    (1..30L).forEach { d.update(Reading(it * s, null, Source.GPS, 2e5, it * s, 0, 0, 0L, null, 0, null, null, null)) }
    check(!d.clockCheckFailed, "with no internet-time reading there is nothing to check against")
}

fun testLibraryNow() {
    println("Library: what's playing, and how far the downloads reach")
    val a = LibraryItem("a", "Set A", "Artist A", 100, 1, ""); val b = LibraryItem("b", "Set B", "", 50, 1, ""); val c = LibraryItem("c", "Set C", "", 30, 1, "")
    val ed = Edition(1_000_000_000_000L, listOf(a, b, c))
    val d = 60_000L
    fun utc(sec: Long) = ed.startNs + (sec * 1_000_000_000L) + d * 1_000_000L
    check(playingAt(listOf(ed), d, utc(10))?.let { it.first === a && it.second == 10L } == true, "10 s in plays the first set at 10 s")
    check(playingAt(listOf(ed), d, utc(100))?.first === b, "after the first set's length the second is playing")
    check(playingAt(listOf(ed), d, utc(180))?.first === a, "the library loops back to the first set")
    check(playingAt(emptyList(), d, utc(0)) == null, "no edition, nothing playing")
    check(aheadSeconds(ed, a, 10) { true } == null, "with every file here the music never runs out")
    check(aheadSeconds(ed, a, 10) { it !== c } == 140L, "ahead counts whole files in play order up to the first missing one")
    check(aheadSeconds(ed, a, 10) { it === a } == 90L, "only the current file is here")
    check(aheadSeconds(ed, a, 10) { it !== a } == 0L, "the file due now is missing")
}

fun testNtpRound() {
    println("NTP round: Marzullo intersection, then IQR, then mean (web/test/ensemble.test.ts cases)")
    fun near(a: Double, b: Double) = abs(a - b) < 1e-12
    fun iv(vararg p: Pair<Double, Double>) = p.map { RoundAnswer(100.0, it.first, it.second) }
    val a = intersectRound(iv(0.0 to 0.1, 0.1 to 0.1, 0.0 to 0.05, 0.03 to 0.01))
    check(a != null && near(a.off, 0.03) && near(a.bound, 0.01), "the intersection is where the intervals overlap, at its midpoint")
    val far = iv(0.0 to 0.09, 0.15 to 0.2, -0.15 to 0.2, 0.1 to 0.2, -0.12 to 0.2)
    val b = intersectRound(far); val bm = combineRound(far)
    check(b != null && bm != null && b.bound < 0.09 && bm.bound > 0.15 && listOf(-0.01, 0.0, 0.01).all { abs(it - b.off) <= b.bound + 1e-12 },
        "far servers with wide bounds narrow the result rather than widen it")
    val c = intersectRound(iv(0.0 to 0.02, 0.01 to 0.02, -0.01 to 0.02, 0.005 to 0.02, 5.0 to 0.01))
    check(c != null && abs(c.off) < 1e-12 && near(c.bound, 0.01), "a falseticker outside the rest is left out")
    check(intersectRound(iv(0.0 to 0.01, 1.0 to 0.01, 2.0 to 0.01, 3.0 to 0.01)) == null &&
        intersectRound(iv(0.0 to 0.01, 0.0 to 0.01, 0.0 to 0.01, 3.0 to 0.01, 4.0 to 0.01, 5.0 to 0.01)) == null &&
        intersectRound(iv(0.0 to 0.1, 0.0 to 0.1, 0.0 to 0.1)) == null, "no majority, or fewer than four agreeing, gives no intersection")
    val e = intersectRound(iv(0.0 to 0.01, 0.02 to 0.01, 0.01 to 0.01, 0.015 to 0.005))
    check(e != null && e.bound == MIN_BOUND_S && near(e.off, 0.01), "a cut never claims less than a millisecond")
    val f = intersectRound(listOf(RoundAnswer(0.0, 0.0, 0.01), RoundAnswer(0.0, 0.019, 0.01), RoundAnswer(100.0, 0.019, 0.01), RoundAnswer(100.0, 0.0, 0.01)))
    check(f != null && near(f.bound, (0.001 + 0.005) / 2), "answers far from the round's mean time are widened by the worst drift")

    // IQR after intersection. Spreads here are 100x the old sub-ms ones, so the 5 ms minimum fence half-width (BL-104) stays inside them.
    fun nr(a: Double, b: Double) = abs(a - b) < 1e-9
    val offs = listOf(0.0, 0.1, 0.2, 0.15, 0.05, 0.1, 0.12, 900.0)
    val r = decideRound(offs.map { RoundAnswer(1.0, it, 2.0) })!!
    check(r.method == "intersection" && r.fate[7] == NtpFate.REJECTED_BY_INTERSECTION && r.agreeing == 7, "intersection rejects the falseticker: 7 of 8 agree")
    // The fences come from the seven survivors only: sorted 0, .05, .1, .1, .12, .15, .2 -> Q1 .075, Q3 .135.
    check(r.fences != null && nr(r.fences.first, 0.075) && nr(r.fences.second, 0.135), "IQR fences are taken over the survivors, not all answers")
    check(listOf(0, 2, 3, 4).all { r.fate[it] == NtpFate.REJECTED_BY_IQR } && listOf(1, 5, 6).all { r.fate[it] == NtpFate.KEPT }, "survivors outside the fences are rejected by IQR")
    check(r.used == 3 && nr(r.sample.off, (0.1 + 0.1 + 0.12) / 3), "the round's offset is the mean of what remains")
    val o = r.overlap!!
    check(near(r.sample.bound, maxOf(r.sample.off - o.lo, o.hi - r.sample.off, MIN_BOUND_S)) && r.sample.off - r.sample.bound <= o.lo + 1e-12 &&
        r.sample.off + r.sample.bound >= o.hi - 1e-12, "the bound reaches the overlap's far edge, so it covers the whole overlap")
    // Three falsetickers would drag an IQR over all eight answers; intersecting first keeps them out.
    val gIn = listOf(0.0, 0.02, 0.04, 0.06, 0.08, 500.0, 600.0, 700.0).map { RoundAnswer(1.0, it, 0.2) }
    val g = decideRound(gIn)!!
    val gAll = combineRound(gIn)!!
    check(g.method == "intersection" && g.agreeing == 5 && nr(g.sample.off, 0.04) && gAll.off > 100.0,
        "3 falsetickers in 8: intersection then IQR gives 40 ms, IQR alone ${"%.3f".format(gAll.off)} s")
    check((5..7).all { g.fate[it] == NtpFate.REJECTED_BY_INTERSECTION } && g.fate[0] == NtpFate.REJECTED_BY_IQR && g.fate[4] == NtpFate.REJECTED_BY_IQR,
        "falsetickers rejected by intersection, the survivors' extremes by IQR")
    // No majority: IQR and mean over all answers, as before.
    val h = decideRound(listOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0).map { RoundAnswer(1.0, it, 0.01) })!!
    check(h.method == "mean" && h.overlap == null && h.agreeing == 0 && h.used == 4 && near(h.sample.off, 3.5) && near(h.sample.bound, 0.01) &&
        h.fate.count { it == NtpFate.REJECTED_BY_IQR } == 4 && h.fate.none { it == NtpFate.REJECTED_BY_INTERSECTION },
        "no majority: IQR fences on all answers, mean of the 4 kept, bound the mean of theirs")
    val th = decideRound(listOf(RoundAnswer(1.0, 0.0, 0.02), RoundAnswer(1.0, 0.01, 0.005)))!!
    check(th.method == "single" && near(th.sample.bound, 0.005) && th.fate == listOf(NtpFate.REJECTED_THIN_ROUND, NtpFate.KEPT),
        "under four answers: the narrowest stands in")
    check(r.widened.size == 8 && near(r.widened[0], 2.0), "each answer's widened half-width is given for its interval")
}

fun testIqrMinWidth() {
    println("NTP IQR minimum fence width (BL-104)")
    // 6 Dec Galaxy rounds (logcat, ms relative to ntp1.npl.co.uk; order: npl1, nist-d, usno tick, usno tock, ptb1, ptb2, npl3,
    // nist-b, nist-c, nist-a, npl2). All 11 overlapped; [Q1, Q3] alone kept 5 every round.
    val rounds = listOf(
        listOf(0.0, 1.2, 8.8, 8.9, 1.5, 2.1, 0.3, -0.0, -0.8, 0.4, 0.9),
        listOf(0.0, -0.4, 8.3, 8.8, 0.9, 3.6, 0.3, -4.1, -1.2, 4.2, -0.6),
        listOf(0.0, -0.4, 8.3, 8.8, 0.9, 0.9, 0.3, -1.2, -1.2, -2.2, -0.6),
        listOf(0.0, 1.3, 9.5, 11.5, 3.5, 4.4, 2.2, -1.7, 2.1, 0.1, 2.6),
        listOf(0.0, -1.0, 7.9, 8.2, -0.8, 2.9, 0.4, -0.2, -1.2, 0.6, -0.3),
        listOf(0.0, 1.3, 8.0, 8.8, 3.8, 1.4, 2.4, -3.3, 1.5, -1.5, 0.8),
        listOf(0.0, -0.9, 8.6, 7.5, 1.4, 3.6, 0.9, 0.4, -1.3, 0.7, -1.2),
        listOf(0.0, -0.9, 8.6, 7.5, 1.4, 3.6, 0.0, 0.4, -1.3, -1.3, -1.2),
        listOf(0.0, -1.1, 8.6, 7.5, 1.4, 3.6, 0.2, -0.6, -1.3, -1.1, 0.4))
    val res = rounds.map { ms -> decideRound(ms.map { RoundAnswer(1.0, it / 1000, 0.045) })!! }
    val oldKept = rounds.map { ms -> val f = iqrFences(ms.map { it / 1000 }, minHalf = 0.0)!!; ms.count { it / 1000 >= f.first && it / 1000 <= f.second } }
    check(oldKept.all { it <= 6 }, "logged rounds: [Q1, Q3] alone keeps 5-6 of 11 (phone kept 5; the log rounds to 0.1 ms, making a tie): $oldKept")
    check(res.all { it.method == "intersection" && it.used == 9 && it.fate[2] == NtpFate.REJECTED_BY_IQR && it.fate[3] == NtpFate.REJECTED_BY_IQR },
        "logged rounds: 9 of 11 kept, every server within a few ms of the cluster; USNO (+7.5 to +11.5 ms) still out: ${res.map { it.used }}")
    // A true outlier 40 ms off a tight cluster is still rejected (bounds wide enough that intersection keeps it).
    val t = decideRound(listOf(0.0, 0.001, -0.001, 0.002, -0.002, 0.0005, 0.04).map { RoundAnswer(1.0, it, 0.05) })!!
    check(t.agreeing == 7 && t.fate[6] == NtpFate.REJECTED_BY_IQR && t.used == 6, "a server 40 ms off a 4 ms cluster is still rejected by IQR")
    // A wide spread: the minimum width changes nothing.
    val wide = listOf(0.0, 0.01, 0.02, 0.03, 0.04, 0.05, 0.06, 0.07)
    val fw = iqrFences(wide)!!; val f0 = iqrFences(wide, minHalf = 0.0)!!
    check(fw == f0 && abs(fw.first - 0.0175) < 1e-12 && abs(fw.second - 0.0525) < 1e-12, "wide spread: fences unchanged [Q1, Q3] = [17.5, 52.5] ms")
}

/** Replays the moto g32's synthetic-stamp pattern (6 Dec run 183310 and 3/6 Dec runs) and real Gold stamps through StampLink + GpsFitter. */
fun testStampLink() {
    println("GPS synthetic chip stamp (moto g32 root cause)")
    val ms = 1_000_000L
    val truth = 1_796_603_924_159_000_000L          // true UTC minus boot at boot 0
    val ppm = 3.0                                      // the boot clock's real drift against GPS
    fun trueOff(b: Long) = truth + (b * ppm / 1e6).toLong()
    val rnd = java.util.Random(7)
    // errMs: the chip's start-up time error. Rough phase: stamp latched from rough time, so ER is right and UTC is wrong.
    // After the chip corrects its time, UTC is right and ER moves by the same amount: UTC-ER stays at the latch value (flat to 1 ns).
    fun replay(errMs: Long, synthetic: Boolean): Pair<Double, Double> {
        val link = StampLink(); val fitter = GpsFitter(); var fit: ClockFit? = null; var naive: ClockFit? = null; val nf = GpsFitter()
        var latch = 0L
        for (i in 0 until 300) {
            val b = 4_587_000_000_000L + i * 1_000_000_000L       // true boot instant of the measurement
            val arrival = b + 607 * ms + ((rnd.nextGaussian() * 6.0) * ms).toLong()
            val rough = i < 30
            val utc = trueOff(b) + b + (if (rough) errMs * ms else 0L)
            val er: Long
            if (synthetic) { if (i == 0) latch = utc - b; er = utc - latch + (if (i % 2 == 0) 0 else 1) }
            else er = b + ((rnd.nextGaussian() * 2000.0)).toLong()
            val k = link.add(utc - er, arrival - er, rough)
            if (k == StampLink.Kind.PROBING || rough) continue
            val boot = if (k == StampLink.Kind.SYNTHETIC) link.bootOf(arrival) else er
            fitter.add(boot, utc - boot, 5e6, fit, 5e6)?.let { fit = it }
            nf.add(er, utc - er, 5e6, naive, 0.0)?.let { naive = it }
        }
        val b = 4_587_000_000_000L + 299 * 1_000_000_000L
        return ((fit!!.utcAt(b) - b - trueOff(b)) / 1e6) to ((naive!!.utcAt(b) - b - trueOff(b)) / 1e6)
    }
    for (e in listOf(-197L, -570L, -495L, -720L, 68L)) {
        val (fixed, old) = replay(e, true)
        check(abs(fixed) < 5.0 && abs(old - e) < 1.0, "synthetic stamp, start-up error $e ms: old pairing ${"%.1f".format(old)} ms off, new ${"%.2f".format(fixed)} ms")
    }
    val (real, _) = replay(-197L, false)
    check(abs(real) < 0.1, "real Gold stamps (3 ppm drift, 2 us noise) stay on the chip stamp: ${"%.3f".format(real)} ms")
    val rl = StampLink()
    // Galaxy holdover (3 Dec 190510): UTC-ER moves 20-60 ns over 8 reports, with 250 ns quantum steps: must stay REAL.
    var k = StampLink.Kind.PROBING
    for (i in 0 until 40) k = rl.add(29_014_406L + i * 30L + (if (i % 5 == 4) 250L else 0L), 110 * ms)
    check(k == StampLink.Kind.REAL, "Galaxy holdover stamps (tens of ns per report) stay real")
    val pl = StampLink(); for (i in 0 until 7) pl.add(0L, 607 * ms)
    check(pl.kind == StampLink.Kind.PROBING && pl.dRef == null, "the first 7 reports only probe (nothing reaches the fitter)")
    pl.add(1L, 607 * ms)
    check(pl.kind == StampLink.Kind.SYNTHETIC && pl.dRef == 607 * ms, "hot start, 8 flat fine reports: synthetic, delivery 607 ms")
    val rp = StampLink(); for (i in 0 until 20) rp.add(0L, (605 + i % 3 * 5) * ms, rough = true)
    check(rp.kind == StampLink.Kind.PROBING, "rough reports alone only probe")
    for (i in 0 until 8) rp.add(1L, 414 * ms)
    check(rp.kind == StampLink.Kind.SYNTHETIC && rp.dRef == 610 * ms, "6 Dec 183310: delivery from the rough reports (610 ms), not the 414 ms after the correction")
    pl.add(500 * ms, 414 * ms)
    check(pl.kind == StampLink.Kind.SYNTHETIC && pl.dRef == 607 * ms, "a later latch change or d step keeps it synthetic with the start-up delivery")
}

fun testStampGuard() {
    println("GPS stamp guard (BL-001)")
    val ms = 1_000_000L
    val g = StampGuard()
    var v = StampGuard.Verdict.OK
    for (i in 0 until 10) { val d = 613 * ms + (i % 3) * 4 * ms; v = g.check(d); if (v == StampGuard.Verdict.OK) g.accepted(d) }
    check(v == StampGuard.Verdict.OK && g.band != null && abs(g.band!! - 617 * ms) <= 4 * ms, "steady 613-621 ms builds a band near 617 ms")
    check(g.check(700 * ms) == StampGuard.Verdict.OUT && g.check(614 * ms) == StampGuard.Verdict.OK && g.triggers == 0, "one late report is skipped, no trigger")
    check(g.check(1333 * ms) == StampGuard.Verdict.OUT && g.check(1334 * ms) == StampGuard.Verdict.OUT && g.check(1332 * ms) == StampGuard.Verdict.STEP,
        "a +720 ms step triggers on the third report in a row")
    check(g.check(1333 * ms) == StampGuard.Verdict.HOLDING && g.holding, "holds while still out of band")
    check(g.check(615 * ms) == StampGuard.Verdict.RECOVERED && !g.holding, "back in band: recovered")
    check(g.check(-107 * ms) == StampGuard.Verdict.NEGATIVE && g.triggers == 2, "the 3 Dec -107 ms stamp (before arrival) triggers at once")
    check(g.check(-106 * ms) == StampGuard.Verdict.HOLDING, "and holds")
    check(g.check(612 * ms) == StampGuard.Verdict.RECOVERED, "recovers in band")
    // Scattered out-of-band reports that disagree with each other are jitter, not a step.
    check(listOf(700, 800, 900, 1000).map { g.check(it * ms) }.none { it == StampGuard.Verdict.STEP }, "inconsistent late reports never trigger")
    val fresh = StampGuard()
    check(fresh.check(-107 * ms) == StampGuard.Verdict.NEGATIVE, "with no band yet, a negative stamp still triggers")
    check(fresh.check(-50 * ms) == StampGuard.Verdict.HOLDING && fresh.check(-5 * ms) == StampGuard.Verdict.RECOVERED, "no band: recovers once the stamp is not before arrival")
    val silverish = StampGuard()
    for (i in 0 until 10) { silverish.check(0L); silverish.accepted(0L) }
    check(silverish.check(5 * ms) == StampGuard.Verdict.OK && silverish.triggers == 0, "a ~0 ms band (fast delivery) passes small jitter")
    // 5 Dec balcony: stamp jitter (252-432 ms vs a ~250 ms band) with UTC-boot steady on the fit must not restart or hold.
    val bal = StampGuard()
    for (i in 0 until 10) { val d = (240 + (i % 3) * 10) * ms; bal.check(d, 50_000L); bal.accepted(d) }
    val jv = listOf(400, 410, 405, 420).map { bal.check(it * ms, 100_000L).also { v -> if (v == StampGuard.Verdict.JITTER) bal.accepted(it * ms) } }
    check(jv == listOf(StampGuard.Verdict.OUT, StampGuard.Verdict.OUT, StampGuard.Verdict.JITTER, StampGuard.Verdict.JITTER) && bal.triggers == 0 && !bal.holding,
        "jitter-only excursion with a steady fit: logged as jitter, no step, no hold")
    for (k in 0 until 10) { bal.check(410 * ms, 100_000L).also { v -> if (v == StampGuard.Verdict.OK || v == StampGuard.Verdict.JITTER) bal.accepted(410 * ms) } }
    check(bal.triggers == 0 && bal.band != null && abs(bal.band!! - 410 * ms) <= 15 * ms, "the band follows a lasting jitter shift (no restart)")
    val conf = StampGuard()
    for (i in 0 until 10) { conf.check(250 * ms, 0L); conf.accepted(250 * ms) }
    check(listOf(400, 401, 402).map { conf.check(it * ms, 2_000_000L) }.last() == StampGuard.Verdict.STEP && conf.triggers == 1,
        "the same excursion with UTC-boot 2 ms off the fit is a confirmed step")
    val big = StampGuard()
    for (i in 0 until 10) { big.check(613 * ms, 0L); big.accepted(613 * ms) }
    check(listOf(1333, 1334, 1332).map { big.check(it * ms, 0L) }.last() == StampGuard.Verdict.STEP,
        "the 3 Dec +720 ms step triggers even when the fit agrees (beyond the 300 ms margin)")
    check(big.check(-107 * ms, 0L) == StampGuard.Verdict.HOLDING && StampGuard().check(-107 * ms, 0L) == StampGuard.Verdict.NEGATIVE,
        "a -107 ms stamp is negative whatever the fit says")
}

fun testRttCap() {
    println("NTP round-trip cap")
    val cap = 250_000_000L
    val r = capByRtt(listOf(30L, 446L, 120L, 637L).map { it * 1_000_000L }, cap) { it }
    check(r.kept == listOf(30_000_000L, 120_000_000L) && r.ignored.size == 2 && !r.fellBack, "answers over 250 ms are ignored")
    val all = capByRtt(listOf(446L, 300L, 637L).map { it * 1_000_000L }, cap) { it }
    check(all.kept == listOf(300_000_000L) && all.fellBack && all.ignored.size == 2, "all over the cap: the lowest round trip stands in")
    check(capByRtt(emptyList<Long>(), cap) { it }.kept.isEmpty(), "no answers: nothing kept")
}

fun testNtpRank() {
    println("NTP survey ranking and prior (BL-112)")
    val ms = 1_000_000L
    val probes = listOf(HostProbe("far", true, 1, 240 * ms), HostProbe("dead", false, 0, -1), HostProbe("s2", true, 2, 10 * ms),
        HostProbe("near", true, 1, 20 * ms), HostProbe("mid", true, 1, 90 * ms))
    check(rankSurvey(probes) == listOf("near", "mid", "far"), "ranked by measured RTT, lowest first")
    check("dead" !in rankSurvey(probes) && "s2" !in rankSurvey(probes), "no-answer and stratum 2 hosts are dropped")
    val many = (0 until 24).map { HostProbe("h$it", true, 1, (100 - it) * ms) }
    val keep = rankSurvey(many)
    check(keep.size == SURVEY_KEEP && keep.first() == "h23" && keep.last() == "h12", "nearest 12 of 24 kept")
    val london = 51.5 to -0.1
    val d = greatCircleKm(51.5, -0.1, 40.7, -74.0)
    check(abs(d - 5570) < 30, "great-circle London-New York about 5570 km: ${d.toInt()}")
    NtpServers.setHosts(parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText()))   // run from app
    val tz = NtpServers.candidates("America/New_York", "US")
    check(tz.size == NtpServers.hosts.size && tz.first() == "time-a-g.nist.gov", "time-zone order: all ${tz.size} hosts, NA first")
    check(NtpServers.COORDS.keys == tz.toSet(), "every listed host has coordinates")
    check(NtpServers.prior(null) == NtpServers.candidates(), "no location: time-zone order unchanged")
    val fromLondon = priorOrder(tz, NtpServers.COORDS, london)
    check(fromLondon.take(5).all { it.endsWith(".co.uk") || it == "ntp1.leontp.com" } && fromLondon.last() == "ntp.shoa.cl",
        "London: London-area hosts first, a far host last (${fromLondon.last()})")
    val fromSantiago = priorOrder(tz, NtpServers.COORDS, -33.4 to -70.6)
    check(fromSantiago.first() == "ntp.shoa.cl" && fromSantiago.drop(1).take(5).all { it.endsWith(".br") }, "Santiago: SHOA first, then Brazil")
    check(priorOrder(listOf("x", "ntp.nict.jp", "y"), NtpServers.COORDS, 35.0 to 139.0) == listOf("ntp.nict.jp", "x", "y"), "hosts without coordinates follow in time-zone order")
    val h = 3_600_000L
    check(surveyDue(0, null, 0, false), "first round: survey")
    check(!surveyDue(59 * 60_000L, 0, 12, false) && surveyDue(h, 0, 12, false), "a good survey is redone after 60 min, not before")
    check(!surveyDue(30 * 60_000L, 0, 12, true), "a network change never beats the hourly cap")
    check(!surveyDue(4 * 60_000L, 0, 2, false) && surveyDue(5 * 60_000L, 0, 2, false), "a thin survey (< 4 usable) is retried after 5 min")
    check(surveyDue(0, 1000, 12, false), "wall clock went back: survey due")
    check(probesCsv(listOf(HostProbe("a", true, 1, 23_450_000L), HostProbe("b", false, 0, -1))) == "a:1:1:23.4;b:0:0:" ||
        probesCsv(listOf(HostProbe("a", true, 1, 23_450_000L), HostProbe("b", false, 0, -1))) == "a:1:1:23.5;b:0:0:", "ntp.csv host column")
}

fun testNtpExplore() {
    println("NTP explore slot, RTT drop, 24 h expiry (BL-007)")
    val ms = 1_000_000L
    val h = 3_600_000L
    val t0 = 10 * 24 * h
    val survey = listOf(HostProbe("a", true, 1, 20 * ms), HostProbe("b", true, 1, 25 * ms), HostProbe("c", true, 1, 30 * ms),
        HostProbe("d", true, 1, 35 * ms), HostProbe("e", true, 1, 40 * ms), HostProbe("f", true, 1, 45 * ms),
        HostProbe("g", true, 1, 48 * ms), HostProbe("slow", true, 1, 200 * ms), HostProbe("s2", true, 2, 5 * ms), HostProbe("dead", false, 0, -1))
    var book = recordProbes(emptyMap(), survey, t0, true)
    val ranked = rankBook(book, t0)
    check(ranked == listOf("a", "b", "c", "d", "e", "f", "g"), "survey ranked by RTT; stratum 2, dead and over-3x-best hosts left out: $ranked")
    val prior = listOf("near", "a", "b", "c", "d", "e", "f", "g", "slow", "s2", "dead")
    check(exploreHost(prior, ranked, book, t0) == "near", "explore slot: nearest untried host first")
    check(roundServers(ranked, "near").last() == "near" && roundServers(ranked, "near").size == ranked.size + 1, "explore host takes one slot")
    val twelve = (0 until 12).map { "r$it" }
    check(roundServers(twelve, "x").size == SURVEY_KEEP && roundServers(twelve, "x").last() == "x", "a full ranking gives up its last slot to the explore host")
    book = recordProbes(book, listOf(HostProbe("near", true, 1, 10 * ms)), t0 + 60_000, false)
    check(rankBook(book, t0 + 60_000).first() == "near", "a nearer host found by exploring moves to the top at once")
    val ex2 = exploreHost(prior, rankBook(book, t0 + 60_000), book, t0 + 60_000)
    check(rankBook(book, t0 + 60_000).size == 6, "best now 10 ms: f, g (over 40 ms) drop out beyond the nearest 6")
    check(ex2 == "f", "all tried: the unranked host tried longest ago, nearest first ($ex2)")
    book = recordProbes(book, listOf(HostProbe("a", false, 0, -1)), t0 + 120_000, false)
    check("a" in rankBook(book, t0 + 120_000), "one lost packet between surveys keeps a good host")
    book = recordProbes(book, listOf(HostProbe("b", true, 2, 25 * ms)), t0 + 120_000, false)
    check("b" !in rankBook(book, t0 + 120_000), "a host that turns stratum 2 is dropped at once")
    val resurvey = recordProbes(book, listOf(HostProbe("a", false, 0, -1)), t0 + h, true)
    check("a" !in rankBook(resurvey, t0 + h), "a survey's non-answer removes the host")
    check(rankBook(book, t0 + 25 * h).isEmpty() && exploreHost(prior, emptyList(), book, t0 + 25 * h) == "near", "results expire after 24 h: host untried again")
    check(recordProbes(book, emptyList(), t0 + 25 * h, false).isEmpty(), "expired results are removed from the book")
    val few = recordProbes(emptyMap(), listOf(HostProbe("x", true, 1, 10 * ms), HostProbe("y", true, 1, 200 * ms), HostProbe("z", true, 1, 240 * ms)), t0, true)
    check(rankBook(few, t0) == listOf("x", "y", "z"), "the nearest 6 always stay, however slow")
    check(bookFromString(bookToString(book)).mapValues { it.value.rttNs to it.value.atMs } == book.mapValues { it.value.rttNs to it.value.atMs }, "book survives prefs round trip")
    check(bookFromString("").isEmpty() && bookFromString("bad,a:1").isEmpty(), "bad prefs string: empty book")
    check(exploreHost(listOf("a"), listOf("a"), book, t0) == null, "everything ranked: no explore host")
}

fun testNtpHostList() {
    println("NTP host list and server choice (BL-103)")
    val hosts = parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText())
    check(hosts.size >= 100, "asset lists ${hosts.size} stratum 1 hosts")
    check(hosts.map { it.host }.toSet().size == hosts.size, "no duplicate host names")
    check(hosts.all { it.region in NTP_REGIONS && it.verified.isNotEmpty() && it.operator.isNotEmpty() }, "every host has a known region, operator and verified date")
    val smear = listOf("google", "facebook", "amazonaws", "apple", "windows", "microsoft", "cloudflare")
    check(hosts.none { h -> smear.any { it in h.host } } && hosts.none { it.host == "time.nist.gov" || it.host == "ntp.se" }, "no leap-smearing or site-less round-robin names")
    check(NTP_REGIONS.all { r -> hosts.any { it.region == r } }, "every region has at least one host")
    val js = "{\"hosts\": [ {\"host\": \"A.Example.org\", \"region\": \"eu\", \"lat\": 1.5, \"lon\": -2}, {\"host\": \"nocoords.org\"}, {\"host\": \"a.example.org\", \"lat\": 0, \"lon\": 0} ]}"
    val p = parseNtpHosts(js)
    check(p.size == 1 && p[0].host == "a.example.org" && p[0].region == "EU" && p[0].lon == -2.0, "parser: cleans names, skips no-coordinate and duplicate entries")
    check(parseNtpHosts("not json").isEmpty(), "parser: garbage gives an empty list (the app keeps its fallback)")
    check(tzOrder(hosts, "ASIA").first() == hosts.first { it.region == "ASIA" }.host && tzOrder(hosts, "AFR").take(2) == listOf("time.nmisa.org", "ntp1.npl.co.uk"), "region order: own region first, Africa then Europe")
    check(phoneRegion("Australia/Sydney", "AU") == "ASIA" && phoneRegion("America/Santiago", "CL") == "SA" && phoneRegion("America/Chicago", "US") == "NA", "phone region from time zone")
    val ordered = listOf("a", "b", "c", "d")
    check(ntpPool(ordered, listOf("mine.org"), NtpMode.AUTO, setOf("a")) == listOf("a", "b", "c", "d", "mine.org"), "Auto: every listed host plus added ones, choice ignored")
    check(ntpPool(ordered, listOf("mine.org"), NtpMode.CHOOSE, setOf("c", "mine.org", "gone.org")) == listOf("c", "mine.org"), "Choose: only ticked hosts that still exist")
    check(ntpPool(ordered, emptyList(), NtpMode.CHOOSE, emptySet()) == ordered, "Choose with nothing ticked: falls back to all")
    check(surveyHosts(hosts.map { it.host }).size == SURVEY_ASK && surveyHosts(listOf("x")).size == 1, "a survey asks at most $SURVEY_ASK hosts")
    val ms = 1_000_000L
    val t0 = 1_000_000_000_000L
    val pool = setOf("a", "b")
    val book = recordProbes(emptyMap(), listOf(HostProbe("a", true, 1, 20 * ms), HostProbe("z", true, 1, 5 * ms)), t0, true)
    check(rankBook(book.filterKeys { it in pool }, t0) == listOf("a"), "ranking keeps to the pool: a faster host outside it isn't used")
    check(exploreHost(listOf("a", "b"), listOf("a"), book, t0) == "b", "explore slot stays in the pool")
    val dead = recordProbes(book, listOf(HostProbe("b", false, 0, -1)), t0 + 1000, false)
    check("b" !in rankBook(dead, t0 + 1000) && exploreHost(listOf("a", "b", "c"), listOf("a"), dead, t0 + 1000) == "c", "a host that doesn't answer is skipped; untried hosts come first")
    check(exploreHost(listOf("a", "b"), listOf("a"), dead, t0 + 2000) == "b", "...and it is tried again later")
    check(cleanHostName("  NTP://Time.Example.ORG:123/ ") == "time.example.org" && cleanHostName("time.example.org.") == "time.example.org", "typed host cleaned")
    check(cleanHostName("192.0.2.1") == "192.0.2.1" && cleanHostName("999.1.1.1") == null, "IPv4 accepted, bad IPv4 refused")
    check(cleanHostName("localhost") == null && cleanHostName("bad_name.org") == null && cleanHostName("") == null && cleanHostName("-x.org") == null, "names without a dot or with bad characters refused")
    check(addHostVerdict(HostProbe("x.org", true, 1, 5 * ms)) == null, "stratum 1 answer: added")
    check(addHostVerdict(HostProbe("x.org", true, 2, 5 * ms))?.contains("Not added") == true && addHostVerdict(HostProbe("x.org", false, 0, -1)).orEmpty().let { "didn't answer" in it && "Not added" in it }, "stratum 2 or no answer: warned, not added")
}

fun testNtpShare() {
    val listed = setOf("a.org", "b.org", "c.org", "d.org", "e.org", "f.org", "g.org", "h.org")
    val out = shareHosts(listOf("a.org", "mine.example", "b.org", "c.org", "d.org", "e.org", "f.org", "g.org", "h.org"), listed)
    check(out == "a.org,b.org,c.org,d.org,e.org,f.org", "share: listed hosts only, best first, at most $SHARE_MAX")
    check(shareHosts(emptyList(), listed) == "" && shareHosts(listOf("x.org"), listed) == "", "share: nothing ranked or nothing listed: empty")
    check(shareHosts(List(40) { "h$it.example.org" }, List(40) { "h$it.example.org" }.toSet()).length <= SHARE_MAX_CHARS, "share: capped in size")
    check(parseSharedHosts("A.org, b.org ,192.0.2.7,10.0.0.1:123,bad_name,,a.org,x.y.z") == listOf("a.org", "b.org", "x.y.z"), "parse: cleaned, no IPs, no junk, distinct")
    check(parseSharedHosts("a1.org,a2.org,a3.org,a4.org,a5.org,a6.org,a7.org,a8.org").size == SHARE_MAX && parseSharedHosts("").isEmpty(), "parse: at most $SHARE_MAX")
    check(parseSharedHosts("a.org,\u0000b.org,<script>.org").none { '<' in it || '\u0000' in it }, "parse: no control or markup characters")
    val pool = setOf("a.org", "b.org")
    val shared = listOf("z.org", "b.org")
    check(sharedCandidates(shared, pool, NtpMode.CHOOSE) == listOf("b.org"), "Choose: only the ticked hosts from neighbours")
    check(sharedCandidates(shared, pool, NtpMode.AUTO) == shared, "Auto: all shared hosts are candidates")
    check(withShared(listOf("a.org", "b.org", "c.org"), listOf("z.org", "b.org")) == listOf("z.org", "b.org", "a.org", "c.org"), "shared hosts go first in the prior, no duplicates")
    // A fresh phone: the first survey asks the neighbour's hosts first; they are only candidates, so an unanswering one never ranks.
    val prior = withShared(listOf("a.org", "b.org", "c.org"), listOf("z.org"))
    check(surveyHosts(prior).first() == "z.org", "fresh phone's survey starts with the neighbour's host")
    val ms = 1_000_000L; val t0 = 1_000_000_000_000L
    val book = recordProbes(emptyMap(), listOf(HostProbe("z.org", true, 2, 5 * ms), HostProbe("a.org", true, 1, 9 * ms)), t0, true)
    check(rankBook(book, t0) == listOf("a.org"), "a shared host that isn't stratum 1 is never ranked")
}

fun testNtpSites() {
    println("NTP site spread, labels and re-roll (6 Dec, Pixel in Edmonton all NIST)")
    val hosts = parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText())
    val site = siteKeys(hosts)
    check(listedLabel("time-a-b.nist.gov", hosts) == "NIST · Boulder" && listedLabel("time-d-wwv.nist.gov", hosts) == "NIST · Fort Collins" &&
        listedLabel("time-e-g.nist.gov", hosts) == "NIST · Gaithersburg" && listedLabel("mine.example", hosts) == null, "labels: NIST hosts by their own city, not all Gaithersburg")
    // The Pixel's 16:09 round (RTT ms), plus the rest of the NA survey (USNO hosts left out: no longer in the list, BL-116).
    val ms = 1_000_000L; val t0 = 1_000_000_000_000L
    val rtt = mapOf("time-d-b.nist.gov" to 76, "time-a-wwv.nist.gov" to 77, "time-e-b.nist.gov" to 82, "time-e-wwv.nist.gov" to 83, "time-b-b.nist.gov" to 89,
        "time-b-wwv.nist.gov" to 89, "time-c-wwv.nist.gov" to 90, "time-c-b.nist.gov" to 95,
        "time-a-b.nist.gov" to 96, "time-d-wwv.nist.gov" to 100, "ntp1.net.berkeley.edu" to 105, "ntp.ucsd.edu" to 110, "ntp.your.org" to 112,
        "navobs1.wustl.edu" to 115, "time-e-g.nist.gov" to 122, "time-a-g.nist.gov" to 125, "navobs1.gatech.edu" to 135)
    val book = recordProbes(emptyMap(), rtt.map { HostProbe(it.key, true, 1, it.value * ms) }, t0, true)
    val plain = rankBook(book, t0)
    check(plain.count { it.endsWith("nist.gov") } >= 10, "without sites: ${plain.count { it.endsWith("nist.gov") }} of 12 NIST (Pixel: 11)")
    val spread = rankBook(book, t0, site = site)
    val bySite = spread.groupBy { site.getValue(it) }
    // Every site gets SITE_KEEP hosts before any site gets more; a site's extra hosts only fill the round after that.
    val nSites = rtt.keys.map { site.getValue(it) }.distinct().size
    val capped = { r: List<String> -> r.take(minOf(SURVEY_KEEP, nSites * SITE_KEEP)).groupBy { site.getValue(it) }.values.all { it.size <= SITE_KEEP } }
    check(spread.size == SURVEY_KEEP && capped(spread), "with sites: 12 hosts, at most $SITE_KEEP per site before any fill: ${bySite.mapValues { it.value.size }}")
    check(bySite.size >= 6 && spread.first() == "time-d-b.nist.gov", "with sites: ${bySite.size} sites, nearest host still first")
    check(SITE_KEEP != 1 || bySite.size == minOf(nSites, SURVEY_KEEP), "one per site: every one of the $nSites sites gets a slot (${bySite.size})")
    val few = recordProbes(emptyMap(), (1..8).map { HostProbe("time-$it.example", true, 1, (20 + it) * ms) }, t0, true)
    check(rankBook(few, t0, site = mapOf("time-1.example" to "x", "time-2.example" to "x", "time-3.example" to "x", "time-4.example" to "x", "time-5.example" to "x")).size == 8,
        "one site nearby: its extra hosts still fill the round")
    val r1 = rankBook(book, t0, site = site, seed = 42L); val r2 = rankBook(book, t0, site = site, seed = 7L)
    check(r1 != spread || r2 != spread, "re-roll draws a different set")
    check(r1 == rankBook(book, t0, site = site, seed = 42L), "re-roll is repeatable for one seed (survives a restart)")
    check(listOf(r1, r2).all { r -> r.size == SURVEY_KEEP && r.toSet().all { it in plain || it in rtt } && capped(r) },
        "re-roll: full round, only verified hosts, site cap kept")
    val head = r1.take(minOf(SURVEY_KEEP, nSites * SITE_KEEP))
    check(listOf(r1, r2).all { r -> r.any { site[it] == site.getValue("time-d-b.nist.gov") } } && head == head.sortedBy { rtt.getValue(it) }, "re-roll keeps the nearest site and RTT order")
    val slow = recordProbes(book, listOf(HostProbe("far.example", true, 1, 900 * ms)), t0, true)
    check((1L..20L).none { "far.example" in rankBook(slow, t0, site = site, seed = it) }, "re-roll never brings in a host the RTT rule dropped")
}

fun testSun() {
    // BL-154. References: an independent Python NOAA solar calculator (scratch, 8 Dec 2026, tzdata 2026f), cross-checked with published
    // tables (Toronto 21 Dec 07:48 / 16:43 EST, Sydney 21 Dec 05:40 / 20:05 AEDT). Dates: in DST, not in DST, solstice (La Paz has no DST).
    println("Sunrise and sunset within 2 min of NOAA")
    data class Ref(val city: String, val zone: String, val lat: Double, val lon: Double, val date: String, val rise: Long, val set: Long)
    val refs = listOf(
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-07-15", 1784118211110, 1784175173406),
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-01-15", 1768492922399, 1768524142754),
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-12-21", 1797869113980, 1797898573441),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-07-15", 1784108996354, 1784163402711),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-01-15", 1768481273510, 1768514788927),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-12-21", 1797857272022, 1797889414070),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-07-15", 1784113289281, 1784153738236),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-01-15", 1768471913683, 1768518712050),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-12-21", 1797847031847, 1797894245907),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-07-15", 1784062692032, 1784099056879),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-01-15", 1768417169725, 1768468139975),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-12-21", 1797792038860, 1797843925627),
    )
    var worst = 0.0
    for (r in refs) {
        val date = java.time.LocalDate.parse(r.date)
        val z = java.time.ZoneId.of(r.zone)
        val d = Sun.day(date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), r.lat, r.lon)
        if (d !is Sun.Day.Times) { check(false, "${r.city} ${r.date}: got $d"); continue }
        val er = abs(d.riseMs - r.rise) / 60_000.0; val es = abs(d.setMs - r.set) / 60_000.0
        worst = maxOf(worst, er, es)
        fun hm(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalTime().toString().take(5)
        val sameDay = java.time.Instant.ofEpochMilli(d.riseMs).atZone(z).toLocalDate() == date && java.time.Instant.ofEpochMilli(d.setMs).atZone(z).toLocalDate() == date
        check(er <= 2 && es <= 2 && sameDay, "${r.city} ${r.date}: ${hm(d.riseMs)} / ${hm(d.setMs)} local, off ${"%.2f".format(er)} / ${"%.2f".format(es)} min")
    }
    println("  worst error ${"%.2f".format(worst)} min")
    check(Sun.day(java.time.LocalDate.parse("2026-12-21").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), 78.2, 15.6) == Sun.Day.NeverUp, "Svalbard at midwinter: sun doesn't rise")
    check(Sun.day(java.time.LocalDate.parse("2026-06-21").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), 78.2, 15.6) == Sun.Day.AlwaysUp, "Svalbard at midsummer: sun up all day")
    for ((zone, ll) in listOf("America/Vancouver" to (49.28 to -123.12), "America/Toronto" to (43.65 to -79.38), "America/La_Paz" to (-16.49 to -68.12), "Australia/Sydney" to (-33.87 to 151.21))) {
        val (la, lo) = Sun.zonePlace(java.util.TimeZone.getTimeZone(zone))
        check(abs(la - ll.first) < 0.5 && abs(lo - ll.second) < 0.5, "no-position fallback for $zone is the city ($la, $lo)")
    }
}

/** From the US Naval Observatory (aa.usno.navy.mil, 26 Dec 2026), to the minute, on the hours from UTC given: place, date, latitude, longitude, hours, phase, % lit, rise, set.
 * The phase is theirs for the date a new, half or full moon falls on; on other dates it's their word for the day, which they judge at noon. */
val MOON_DAYS = """
Toronto|2026-12-24|43.6532|-79.3832|-5|Waning Gibbous|99|17:26|08:42|
Toronto|2026-12-31|43.6532|-79.3832|-5|Waning Crescent|41|01:06|11:59|
Toronto|2027-01-07|43.6532|-79.3832|-5|New Moon|0|08:02|16:42|
Toronto|2027-03-15|43.6532|-79.3832|-5|First Quarter|50|10:21|01:57|
Toronto|2027-06-21|43.6532|-79.3832|-5|Waning Gibbous|94|22:06|06:45|
Toronto|2027-10-03|43.6532|-79.3832|-5|Waxing Crescent|16|10:40|19:32|
Sydney|2026-12-24|-33.8688|151.2093|11|Full Moon|100|20:37|05:12|
Sydney|2026-12-31|-33.8688|151.2093|11|Last Quarter|48|00:21|13:22|
Sydney|2027-01-07|-33.8688|151.2093|11|Waning Crescent|1|04:50|19:57|
Sydney|2027-03-15|-33.8688|151.2093|11|Waxing Crescent|43|13:49|23:27|
Sydney|2027-06-21|-33.8688|151.2093|11|Waning Gibbous|96|19:45|09:37|
Sydney|2027-10-03|-33.8688|151.2093|11|Waxing Crescent|11|07:56|22:35|
London|2026-12-24|51.5|-0.13|0|Full Moon|100|16:08|08:57|
London|2026-12-31|51.5|-0.13|0|Waning Crescent|43|00:45|11:23|
London|2027-01-07|51.5|-0.13|0|New Moon|0|08:18|15:30|
London|2027-03-15|51.5|-0.13|0|First Quarter|48|09:04|02:11|
London|2027-06-21|51.5|-0.13|0|Waning Gibbous|95|22:12|05:39|
London|2027-10-03|51.5|-0.13|0|Waxing Crescent|14|10:44|18:28|
La Paz|2026-12-24|-16.4897|-68.1193|-4|Waning Gibbous|99|20:05|06:21|
La Paz|2026-12-31|-16.4897|-68.1193|-4|Waning Crescent|41|00:29|13:17|
La Paz|2027-01-07|-16.4897|-68.1193|-4|New Moon|0|05:46|19:17|
La Paz|2027-03-15|-16.4897|-68.1193|-4|First Quarter|50|13:16|-|
La Paz|2027-06-21|-16.4897|-68.1193|-4|Waning Gibbous|94|20:31|09:01|
La Paz|2027-10-03|-16.4897|-68.1193|-4|Waxing Crescent|15|08:38|22:08|
Tromso|2026-12-24|69.6492|18.9553|1|Full Moon|100|-|-|up
Tromso|2026-12-31|69.6492|18.9553|1|Waning Crescent|43|01:20|09:59|
Tromso|2027-01-07|69.6492|18.9553|1|New Moon|0|-|-|down
Tromso|2027-03-15|69.6492|18.9553|1|First Quarter|48|-|-|up
Tromso|2027-06-21|69.6492|18.9553|1|Waning Gibbous|95|-|-|down
Tromso|2027-10-03|69.6492|18.9553|1|Waxing Crescent|14|-|-|down
""".trim().lines()
/** Its phases of 2027, UTC. */
val MOON_PHASES = """
2027-01-07T20:24 New Moon
2027-01-15T20:34 First Quarter
2027-01-22T12:17 Full Moon
2027-01-29T10:55 Last Quarter
2027-02-06T15:56 New Moon
2027-02-14T07:58 First Quarter
2027-02-20T23:23 Full Moon
2027-02-28T05:16 Last Quarter
2027-03-08T09:29 New Moon
2027-03-15T16:25 First Quarter
2027-03-22T10:44 Full Moon
2027-03-30T00:54 Last Quarter
2027-04-06T23:51 New Moon
2027-04-13T22:56 First Quarter
2027-04-20T22:27 Full Moon
2027-04-28T20:18 Last Quarter
2027-05-06T10:58 New Moon
2027-05-13T04:44 First Quarter
2027-05-20T10:59 Full Moon
2027-05-28T13:58 Last Quarter
2027-06-04T19:40 New Moon
2027-06-11T10:56 First Quarter
2027-06-19T00:44 Full Moon
2027-06-27T04:54 Last Quarter
2027-07-04T03:02 New Moon
2027-07-10T18:39 First Quarter
2027-07-18T15:45 Full Moon
2027-07-26T16:55 Last Quarter
2027-08-02T10:05 New Moon
2027-08-09T04:54 First Quarter
2027-08-17T07:29 Full Moon
2027-08-25T02:27 Last Quarter
2027-08-31T17:41 New Moon
2027-09-07T18:31 First Quarter
2027-09-15T23:03 Full Moon
2027-09-23T10:20 Last Quarter
2027-09-30T02:36 New Moon
2027-10-07T11:47 First Quarter
2027-10-15T13:47 Full Moon
2027-10-22T17:29 Last Quarter
2027-10-29T13:36 New Moon
2027-11-06T08:00 First Quarter
2027-11-14T03:26 Full Moon
2027-11-21T00:48 Last Quarter
2027-11-28T03:24 New Moon
2027-12-06T05:22 First Quarter
2027-12-13T16:09 Full Moon
2027-12-20T09:11 Last Quarter
2027-12-27T20:12 New Moon
""".trim().lines()

fun testMoon() {
    println("The moon, against the US Naval Observatory")
    // Meeus, example 47.a: 12 April 1992, 0 h in the planets' time.
    val m = Moon.at(java.time.Instant.parse("1992-04-12T00:00:00Z").toEpochMilli() - 69_184)
    val plain = m.longitude + 0.00478 * sin(Math.toRadians(125.04 - 1934.136 * -0.077221081451))
    check(abs(plain - 133.162655) < 2e-5 && abs(m.latitude + 3.229126) < 2e-5 && abs(m.km - 368_409.7) < 0.2, "the book's worked example: ${"%.6f %.6f %.1f".format(plain, m.latitude, m.km)}")
    var worst = 0.0; var off = 0; var lit = 0.0
    for (r in MOON_DAYS) {
        val c = r.split("|"); val zone = java.time.ZoneOffset.ofHours(c[4].toInt()); val day = java.time.LocalDate.parse(c[1])
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli(); val to = from + 86_400_000
        val got = Moon.riseSet(from, to, c[2].toDouble(), c[3].toDouble())
        fun err(ms: Long?, t: String): Double = if (t == "-") { if (ms == null) 0.0 else 999.0 } else if (ms == null) 999.0 else abs(ms - day.atTime(java.time.LocalTime.parse(t)).toInstant(zone).toEpochMilli()) / 60_000.0
        val e = maxOf(err(got.riseMs, c[7]), err(got.setMs, c[8])); worst = maxOf(worst, e)
        val name = Moon.phase(from, to).words.lowercase(); val always = c[9].isEmpty() || got.up == (c[9] == "up")
        if (e > 2 || name != c[5].lowercase() || !always) { off++; println("    ${c[0]} ${c[1]}: off ${"%.1f".format(e)} min, $name for ${c[5]}, up ${got.up}") }
        lit = maxOf(lit, abs(Moon.at(from + 43_200_000).lit * 100 - c[6].toDouble()))
    }
    check(MOON_DAYS.size == 30 && off == 0, "rise, set and name on ${MOON_DAYS.size} days in five cities, Tromsø's days without either included; worst ${"%.2f".format(worst)} min")
    check(lit < 1.5, "how much is lit, within ${"%.1f".format(lit)} points of theirs, which are whole")
    var t = java.time.Instant.parse("2027-01-01T00:00:00Z").toEpochMilli(); var late = 0.0; var wrong = 0
    for (r in MOON_PHASES) {
        val (p, ms) = Moon.next(t); val ref = java.time.Instant.parse(r.substringBefore(' ') + ":00Z").toEpochMilli()
        late = maxOf(late, abs(ms - ref) / 60_000.0); if (!p.words.equals(r.substringAfter(' '), true)) wrong++; t = ms
    }
    check(MOON_PHASES.size == 49 && wrong == 0 && late < 3, "all ${MOON_PHASES.size} phases of 2027 in order, each asked for from the one before; worst ${"%.1f".format(late)} min")
    // Two days after the first quarter, at its highest: lit on the right from Vancouver, on the left from Sydney.
    fun atTop(lat: Double, lon: Double): Double { val d = java.time.Instant.parse("2027-01-17T00:00:00Z").toEpochMilli(); val top = (0 until 1440).maxBy { Moon.above(d + it * 60_000L, lat, lon) }; return Moon.litSide(d + top * 60_000L, lat, lon) }
    val north = atTop(49.28, -123.12); val south = atTop(-33.87, 151.21)
    check(north in 45.0..135.0 && south in 225.0..315.0, "a waxing moon is lit on the right in Vancouver (${"%.0f".format(north)}°) and on the left in Sydney (${"%.0f".format(south)}°)")
    val t0 = System.nanoTime(); repeat(20) { Moon.riseSet(t + it * 86_400_000L, t + (it + 1) * 86_400_000L, 49.0, -123.0) }
    println("  a day's rise and set: ${"%.2f".format((System.nanoTime() - t0) / 20e6)} ms here")
}

/** From NOAA's tide tables (tidesandcurrents.noaa.gov, 26 Dec 2026): place, latitude, longitude, heights above the tables' level or mean water, year, then date, UTC, High or Low, metres. The last three follow another place. */
val TIDE_TABLES = """
Seattle|47.6026|-122.3393|table|2027|01-10T00:58H2.99 01-10T07:49L-0.26 01-10T15:12H3.69 01-10T20:59L2.03 01-11T01:42H2.90 01-11T08:23L-0.10 01-11T15:36H3.71 01-11T21:35L1.82 01-12T02:28H2.79 01-12T08:58L0.16 01-12T16:02H3.73 01-12T22:15L1.57 01-13T03:20H2.66 01-13T09:33L0.51 01-13T16:29H3.72 01-13T22:58L1.28 01-14T04:20H2.53 01-14T10:10L0.95 01-14T16:58H3.68 01-14T23:45L0.96 01-15T05:33H2.45 01-15T10:49L1.44 01-15T17:28H3.62 01-16T00:36L0.63 01-16T07:03H2.47 01-16T11:38L1.95 01-16T18:03H3.55
Honolulu|21.3033|-157.8645|table|2027|01-10T03:08H0.21 01-10T08:21L-0.01 01-10T15:40H0.61 01-10T22:46L0.03 01-11T03:51H0.22 01-11T08:58L0.04 01-11T16:07H0.57 01-11T23:14L0.02 01-12T04:41H0.25 01-12T09:40L0.09 01-12T16:34H0.52 01-12T23:43L0.02 01-13T05:42H0.28 01-13T10:34L0.15 01-13T17:01H0.46 01-14T00:13L0.01 01-14T06:55H0.33 01-14T11:57L0.21 01-14T17:31H0.38 01-15T00:47L0.00 01-15T08:13H0.39 01-15T14:05L0.24 01-15T18:07H0.30 01-16T01:27L-0.01 01-16T09:23H0.47 01-16T16:27L0.21 01-16T19:05H0.23
New York (The Battery)|40.7006|-74.0142|table|2027|01-10T02:24H1.18 01-10T08:29L0.06 01-10T14:26H1.39 01-10T21:03L-0.07 01-11T03:00H1.17 01-11T09:03L0.09 01-11T14:59H1.34 01-11T21:34L-0.05 01-12T03:35H1.17 01-12T09:36L0.12 01-12T15:33H1.29 01-12T22:04L-0.02 01-13T04:11H1.19 01-13T10:11L0.16 01-13T16:13H1.24 01-13T22:35L0.02 01-14T04:50H1.22 01-14T10:57L0.19 01-14T17:00H1.19 01-14T23:14L0.05 01-15T05:34H1.26 01-15T12:04L0.22 01-15T17:52H1.14 01-16T00:07L0.07 01-16T06:24H1.31 01-16T13:27L0.20 01-16T18:50H1.10
Eastport|44.9046|-66.9829|mean|2031|07-10T01:44L-3.17 07-10T07:46H3.11 07-10T14:10L-3.23 07-10T20:17H3.07 07-11T02:40L-2.98 07-11T08:43H2.82 07-11T15:05L-2.95 07-11T21:13H2.90 07-12T03:38L-2.81 07-12T09:42H2.55 07-12T16:01L-2.68 07-12T22:10H2.76 07-13T04:37L-2.67 07-13T10:42H2.35 07-13T16:58L-2.48 07-13T23:08H2.66 07-14T05:36L-2.59 07-14T11:41H2.23 07-14T17:55L-2.35 07-15T00:04H2.62 07-15T06:33L-2.58 07-15T12:38H2.20 07-15T18:50L-2.32 07-16T00:57H2.64 07-16T07:26L-2.63 07-16T13:30H2.23 07-16T19:42L-2.34
Boston|42.3539|-71.0503|mean|2031|07-10T01:57L-1.63 07-10T08:12H1.65 07-10T14:24L-1.68 07-10T20:46H1.65 07-11T02:57L-1.52 07-11T09:11H1.46 07-11T15:19L-1.51 07-11T21:42H1.57 07-12T03:57L-1.43 07-12T10:11H1.29 07-12T16:15L-1.35 07-12T22:39H1.51 07-13T04:58L-1.36 07-13T11:12H1.16 07-13T17:11L-1.22 07-13T23:35H1.45 07-14T05:58L-1.32 07-14T12:13H1.07 07-14T18:06L-1.13 07-15T00:31H1.43 07-15T06:57L-1.31 07-15T13:12H1.04 07-15T19:01L-1.10 07-16T01:24H1.43 07-16T07:51L-1.34 07-16T14:04H1.06 07-16T19:52L-1.10
Pago Pago Harbor|-14.28|-170.69|mean|2031|07-10T04:44L-0.44 07-10T11:09H0.45 07-10T17:17L-0.39 07-10T23:31H0.41 07-11T05:44L-0.40 07-11T12:11H0.43 07-11T18:23L-0.36 07-12T00:34H0.35 07-12T06:44L-0.37 07-12T13:10H0.41 07-12T19:27L-0.35 07-13T01:33H0.31 07-13T07:41L-0.34 07-13T14:05H0.41 07-13T20:25L-0.35 07-14T02:27H0.28 07-14T08:31L-0.34 07-14T14:55H0.40 07-14T21:15L-0.35 07-15T03:16H0.27 07-15T09:16L-0.34 07-15T15:40H0.39 07-15T21:58L-0.36 07-16T04:00H0.26 07-16T09:56L-0.34 07-16T16:20H0.39 07-16T22:36L-0.37
Nismeni Cove|57.5617|-135.412|table|2027|01-10T05:08L-0.33 01-10T11:32H4.23 01-10T17:22L1.06 01-10T23:02H4.68 01-11T05:38L-0.25 01-11T12:00H4.26 01-11T17:56L1.03 01-11T23:36H4.49 01-12T06:08L-0.08 01-12T12:28H4.27 01-12T18:32L1.01 01-13T00:12H4.23 01-13T06:39L0.17 01-13T12:58H4.27 01-13T19:12L1.01 01-14T00:52H3.91 01-14T07:13L0.51 01-14T13:32H4.26 01-14T20:00L1.02 01-15T01:40H3.56 01-15T07:53L0.91 01-15T14:14H4.24 01-15T20:58L1.01 01-16T02:43H3.22 01-16T08:43L1.34 01-16T15:07H4.24 01-16T22:09L0.92
Great Wicomico River Light|37.805|-76.2683|table|2027|01-10T00:25L-0.02 01-10T06:16H0.25 01-10T12:21L-0.02 01-10T18:34H0.30 01-11T00:56L-0.02 01-11T06:52H0.25 01-11T12:57L-0.01 01-11T19:09H0.29 01-12T01:29L-0.02 01-12T07:31H0.26 01-12T13:38L-0.01 01-12T19:45H0.28 01-13T02:05L-0.02 01-13T08:11H0.26 01-13T14:24L0.00 01-13T20:24H0.26 01-14T02:46L-0.02 01-14T08:54H0.27 01-14T15:15L0.01 01-14T21:07H0.25 01-15T03:31L-0.02 01-15T09:41H0.27 01-15T16:13L0.02 01-15T21:54H0.23 01-16T04:21L-0.02 01-16T10:34H0.28 01-16T17:17L0.02 01-16T22:51H0.22
South Hartford|41.755|-72.6583|table|2027|01-10T04:36L-0.01 01-10T09:05H0.49 01-10T16:39L0.03 01-10T21:17H0.57 01-11T05:14L-0.01 01-11T09:49H0.49 01-11T17:22L0.04 01-11T21:56H0.55 01-12T05:53L-0.01 01-12T10:33H0.50 01-12T18:11L0.05 01-12T22:35H0.52 01-13T06:33L0.00 01-13T11:15H0.51 01-13T19:03L0.05 01-13T23:15H0.49 01-14T07:15L0.01 01-14T11:57H0.52 01-14T19:57L0.05 01-14T23:57H0.46 01-15T07:59L0.03 01-15T12:41H0.53 01-15T20:54L0.04 01-16T00:48H0.43 01-16T08:47L0.03 01-16T13:33H0.55 01-16T21:54L0.02
""".trim().lines()

/** What the app shows against a table: how many of its turns are in the table within the margin given with them, how many it shows, and the largest move it leaves out. */
fun tidesShown(place: Tides.Place, want: List<Triple<Long, Boolean, Double>>): Triple<Int, Int, Double> {
    val shown = place.turns(want.first().first - 1_800_000, want.last().first + 1_800_000)
    val kept = shown.count { g -> want.any { it.second == g.high && abs(it.first - g.ms) <= g.within * 60_000 } }
    val left = want.indices.filter { i -> shown.none { it.high == want[i].second && abs(it.ms - want[i].first) < 5_400_000 } }
    return Triple(kept, shown.size, left.maxOfOrNull { i -> listOf(i - 1, i + 1).filter { it in want.indices }.minOf { abs(want[it].third - want[i].third) } } ?: 0.0)
}

fun testTides() {
    println("Tides, against NOAA's tables")
    val data = java.io.File("android/app/src/main/assets/tides.bin").readBytes()
    fun utc(s: String) = java.time.Instant.parse(s).toEpochMilli()
    var inside = 0; var all = 0
    for (r in TIDE_TABLES) {
        val c = r.split("|"); val near = Tides.near(data, c[1].toDouble(), c[2].toDouble(), 1.0); val place = near.place
        if (place == null) { check(false, "${c[0]}: no place found, mixed ${near.mixed}"); continue }
        val want = c[5].split(' ').map { Triple(utc("${c[4]}-${it.take(11)}:00Z"), it[11] == 'H', it.drop(12).toDouble()) }
        val got = place.turns(want.first().first - 7_200_000, want.last().first + 7_200_000, 0.0)
        // Mean water: only how far apart highs and lows are can be compared, so the average is taken off both.
        val pairs = want.mapNotNull { w -> got.filter { it.high == w.second && abs(it.ms - w.first) < 5_400_000 }.minByOrNull { abs(it.ms - w.first) }?.let { w to it } }
        val off = if (c[3] == "mean") pairs.map { (w, g) -> g.metres - w.third }.average() else 0.0
        val mins = pairs.maxOf { (w, g) -> abs(g.ms - w.first) / 60_000.0 }; val metres = pairs.maxOf { (w, g) -> abs(g.metres - off - w.third) }
        val (kept, n, left) = tidesShown(place, want); inside += kept; all += n
        check(place.name == c[0] && pairs.size == want.size && kept >= n * 0.8 && left < 0.2 && metres <= 0.08, "${c[0]} ${c[4]}: $kept of $n shown within their margin (middle one ${pairs.map { it.second.within }.sorted()[pairs.size / 2]} min); all ${want.size}: worst ${"%.0f".format(mins)} min and ${"%.2f".format(metres)} m")
    }
    check(inside >= all * 0.93, "$inside of $all times within the margin given with them")
    fun at(lat: Double, lon: Double) = Tides.near(data, lat, lon)
    check(at(49.274, -123.154).place?.name == "Kitsilano" && at(50.819, -0.137).place?.name == "Brighton" && at(-33.891, 151.277).place?.country == "AU", "Kits Beach, Brighton (called Teignmouth Pier at the source) and Bondi have one")
    check(listOf(48.857 to 2.352, 43.65 to -79.38, -16.5 to -68.15, 15.573 to 73.741).all { (a, b) -> at(a, b).let { it.place == null && !it.mixed } }, "Paris, Toronto on its lake, La Paz and Goa have none")
    check(at(45.262, -66.075).let { it.place == null && it.mixed }, "between Saint John's harbour and the river above it: no guess")
    val kits = at(49.274, -123.154).place!!; val from = utc("2027-01-10T08:00:00Z")
    val day = kits.turns(from, from + 86_400_000)
    check(day.size in 3..4 && day.zipWithNext().all { (a, b) -> a.high != b.high && a.ms < b.ms && (a.metres > b.metres) == a.high }, "Kits, a day: " + day.joinToString { (if (it.high) "high " else "low ") + java.time.Instant.ofEpochMilli(it.ms).toString().substring(11, 16) + " %.1f m".format(it.metres) })
    val times = LongArray(145) { from + it * 600_000L }; val curve = kits.heights(times); val follower = Tides.near(data, 37.8045, -76.2683, 5.0).place
    check(curve.max() <= kits.turns(from - 86_400_000, from + 2 * 86_400_000L).maxOf { it.metres } + 0.01 && day.all { d -> abs(curve[((d.ms - from) / 600_000).toInt()] - d.metres) < 0.05 }, "the curve goes through its highs and lows")
    check(follower != null && follower.heights(times).let { h -> follower.turns(from, from + 86_400_000, 0.0).all { d -> abs(h[((d.ms - from) / 600_000).toInt()] - d.metres) < 0.02 } }, "so does one that follows another place")
    check(kits.turns(from, from + 7 * 86_400_000L, 0.5).zipWithNext().all { (a, b) -> a.high != b.high && abs(a.metres - b.metres) >= 0.5 }, "small ones are left out in pairs, so high and low still take turns")
    check(kits.credit.contains("CC BY 4.0") && kits.credit.contains("TICON-4"), "the credit comes with the place")
    // Canada's own tables may not be passed on, so they stay outside this public repo (backlog/tide-reference) and this only runs where they are.
    val chs = java.io.File("../backlog/tide-reference/chs.txt")
    inside = 0; all = 0
    if (chs.exists()) for (r in chs.readLines().filter { it.isNotBlank() }) {
        val c = r.split("|"); val place = Tides.near(data, c[1].toDouble(), c[2].toDouble(), 2.0).place ?: continue
        val want = c[3].split(' ').map { Triple(utc(it.substringBefore('=').dropLast(1)), it.substringBefore('=').last() == 'H', it.substringAfter('=').toDouble()) }
        val got = place.turns(want.first().first - 7_200_000, want.last().first + 7_200_000, 0.0)
        val pairs = want.mapNotNull { w -> got.filter { it.high == w.second && abs(it.ms - w.first) < 5_400_000 }.minByOrNull { abs(it.ms - w.first) }?.let { w to it } }
        val mins = pairs.map { (w, g) -> abs(g.ms - w.first) / 60_000.0 }; val m = pairs.maxOf { (w, g) -> abs(g.metres - w.third) }
        val (kept, n, left) = tidesShown(place, want); inside += kept; all += n
        check(kept >= n * 0.8 && left < 0.2 && m <= 0.2, "${c[0]}: $kept of $n shown within their margin, nothing over ${"%.2f".format(left)} m left out; all by ${place.name}: ${mins.count { it <= 10 }} of ${want.size} within 10 min, worst ${"%.0f".format(mins.max())}; heights within ${"%.2f".format(m)} m")
    }
    if (chs.exists()) check(all == 0 || inside >= all * 0.93, "Canada: $inside of $all times within the margin given with them")
    val t0 = System.nanoTime(); at(49.274, -123.154); val t1 = System.nanoTime(); repeat(10) { kits.turns(from, from + 2 * 86_400_000L) }
    println("  finding the place ${"%.1f".format((t1 - t0) / 1e6)} ms, two days of tides ${"%.1f".format((System.nanoTime() - t1) / 1e7)} ms here")
}
/**
 * BL-170. simtest/orbits: the record of 19 December 2026 as the station packs it, and what phones in six places would hear by the PRECISE orbits and clocks of
 * ESA (that day) and the IGS (one, three and six days later), worked out apart from this code by gen.py: place, arrival, satellite, the reading of its clock.
 */
fun testOrbits() {
    println("Satellite orbits, and the time from a few of them")
    val dir = java.io.File("orbits").takeIf { it.exists() } ?: java.io.File("simtest/orbits")
    val raw = java.io.File(dir, "2026-12-19.bin").readBytes()
    val o = Orbits.read(raw)
    check(o != null && o.size == 57 && o.leap == 18 && o.has(1001) && o.has(6002) && !o.has(6014) && !o.has(5001), "orbits: the record is read"); o!!
    fun bent(at: Int, v: Int) = Orbits.read(raw.copyOf().also { it[at] = v.toByte() })
    check(Orbits.read(raw.copyOf(1000)) == null && Orbits.read(ByteArray(0)) == null && bent(0, 0) == null && bent(4, 2) == null && bent(6, 56) == null && bent(12, 5) == null &&
        bent(13, 33) == null && bent(12 + 78 + 1, raw[13].toInt()) == null && bent(12 + 10 + 4 * 5 + 3, 0) == null && bent(5, 0) == null, "orbits: cut short, bent or doubled, it isn't")
    val places = listOf(Orbits.Place(51.5074, -0.1278, 40.0), Orbits.Place(39.9076, 1.4, 5.0), Orbits.Place(-33.8688, 151.2093, 30.0), Orbits.Place(15.5524, 73.7517, 3.0), Orbits.Place(69.6492, 18.9553, 10.0), Orbits.Place(-22.9711, -43.1822, 8.0))
    class Row(val place: Int, val at: Long, val key: Int, val clock: Long)
    val rows = java.io.File(dir, "heard.txt").readLines().filter { it.isNotBlank() }.map { l -> l.split(' ').let { Row(it[0].toInt(), it[1].toLong(), it[2].toInt(), it[3].toLong()) } }
    // The distance, one satellite at a time.
    // Hours from the record's making: close to it, the satellites' own accuracy; further off, 4.5 us a day.
    for ((h, most) in listOf(3 to 300.0, 10 to 1_875.0, 18 to 3_375.0, 9 to 1_687.0, 57 to 10_690.0, 129 to 24_190.0)) {
        val e = rows.filter { val s = it.at / 1_000_000_000L - o.made; (if (h == 9 || h > 18) s else -s) / 3600.0 in h - 0.6..h + 0.6 && o.has(it.key) }.map { abs(o.signal(it.key, it.at, places[it.place])!!.clockNs - it.clock).toDouble() }.sorted()
        println("orbits, $h h off: ${e.size} signals, timing error median %.0f ns, 95%% %.0f ns, worst %.0f ns".format(e[e.size / 2], e[e.size * 95 / 100], e.last()))
        check(e.size > 40 && e.last() <= most, "orbits: $h h off, every signal timed to $most ns")
    }
    val near = rows.filter { r -> o.setFor(r.key)?.let { abs(it - r.at) < 3700 * 1_000_000_000L } == true }.map { abs(o.signal(it.key, it.at, places[it.place])!!.clockNs - it.clock) }
    check(near.size > 40 && near.max() <= 12, "orbits: within an hour of a satellite's own set, to 12 ns (${near.size} signals, worst ${near.max()})")
    val some = rows.first(); val sky = o.overhead(some.at, places[some.place], 10.0).map { it.key }.toSet()
    check(rows.filter { it.place == some.place && abs(it.at - some.at) < 100_000_000L }.map { it.key }.filter { o.has(it) }.let { h -> h.size > 5 && h.count { it in sky } >= h.size - 1 }, "orbits: the satellites overhead are those that are heard")

    // The time, from a few. The chip's clock is off GPS time by an amount of its own; each phone is 100 m from where it thinks it is.
    val rnd = java.util.Random(170); val chip = 1_234_567_890_123L; val ms = 1_000_000L
    fun heard(r: Row, cycle: Long, noise: Double = 30.0, late: Long = 0) = FewSats.Heard(r.key, r.at - chip, Math.floorMod(r.clock - late + Math.round(rnd.nextGaussian() * noise), cycle), cycle, noise)
    val groups = rows.filter { o.has(it.key) }.groupBy { it.place to it.at / 1_000_000_000L }.values.filter { it.size >= 4 }
    val moved = places.map { Orbits.Place(it.lat + 0.0009, it.lon, 0.0) }
    for (n in 1..4) {
        var worst = 0.0; var over = 0; var none = 0
        for (g in groups) {
            val pick = g.shuffled(rnd).take(n)
            val a = FewSats.time(o, pick.map { heard(it, FewSats.WEEK) }, chip + 3 * 3600 * 1_000_000_000L, 1e14, moved[pick[0].place], 150.0)
            if (a == null || a.used.size != n) { none++; continue }
            val e = abs(a.offsetNs - chip).toDouble(); worst = maxOf(worst, e); if (e > a.boundNs) over++
        }
        println("few satellites with orbits: $n heard, ${groups.size} tries, worst %.1f us, outside the bound $over, none $none".format(worst / 1000))
        check(groups.size > 40 && over == 0 && none == 0 && worst < 28_000, "orbits: time from $n satellites, no clock to start from, always within its bound")
    }
    val day0 = groups.filter { (o.made - it[0].at / 1_000_000_000L) / 3600.0 in 2.0..4.0 }
    val fresh = day0.maxOf { g -> abs(FewSats.time(o, g.take(3).map { heard(it, FewSats.WEEK) }, chip, 1e14, places[g[0].place], 20.0)!!.offsetNs - chip) }
    check(day0.size == 6 && fresh < 100, "orbits: from three, 3 h off, under 0.1 us")
    // Before any satellite has given the time: flowtime's own, 6 ms out, is enough for satellites that give 20 ms cycles, and those let the 1 ms ones in.
    var worst = 0L; var all = 0
    for (g in day0) {
        val h = g.take(4).mapIndexed { i, r -> heard(r, if (i < 2) 20 * ms else if (r.key > 6000) 4 * ms else ms) }
        val a = FewSats.time(o, h, chip + 6 * ms, 7e6, places[g[0].place], 20.0)!!
        worst = maxOf(worst, abs(a.offsetNs - chip)); if (a.used.size == 4 && a.whole == 0) all++
    }
    check(worst < 100 && all == day0.size, "orbits: from 20 ms and 1 ms cycles and a clock 6 ms out, under 0.1 us")
    val g = day0.first { it.size >= 6 }; val at = places[g[0].place]
    check(FewSats.time(o, g.take(4).map { heard(it, 20 * ms) }, chip, 9e6, at, 20.0) == null, "orbits: with a clock 9 ms uncertain the cycle can't be told, so nothing is said")
    check(FewSats.time(o, g.take(4).map { heard(it, ms) }, chip, 1e3, at, 200_000.0) == null, "orbits: nor a 1 ms cycle when the phone may be 200 km off")
    val odd = FewSats.time(o, g.take(5).mapIndexed { i, r -> heard(r, FewSats.WEEK, late = if (i == 2) 700_000 else 0) }, chip, 1e14, at, 20.0)!!
    check(odd.left == listOf(g[2].key) && odd.used.size == 4 && abs(odd.offsetNs - chip) < 200, "orbits: one of five that was moved is left out")
    val pair = FewSats.time(o, g.take(2).mapIndexed { i, r -> heard(r, FewSats.WEEK, late = if (i == 1) 700_000 else 0) }, chip, 1e14, at, 20.0)!!
    check(pair.used.size == 2 && pair.spreadNs > 690_000 && pair.boundNs > 345_000 && abs(pair.offsetNs - chip) <= pair.boundNs, "orbits: of two that disagree neither is believed, and the bound says so")
    val under = o.signal(o.overhead(g[0].at, Orbits.Place(-at.lat, at.lon + 180, 0.0), 60.0)[0].key, g[0].at, at)!!
    check(under.elevation < 0 && FewSats.time(o, listOf(FewSats.Heard(under.key, g[0].at - chip, under.clockNs, FewSats.WEEK, 30.0)), chip, 1e14, at, 20.0) == null, "orbits: a satellite under the ground isn't used")
    check(FewSats.time(o, emptyList(), chip, 1e6, at, 20.0) == null, "orbits: no satellites, no time")
    check(FewSats.cycle(1, 8 or 1) == FewSats.WEEK && FewSats.cycle(1, 7) == 6000 * ms && FewSats.cycle(1, 3) == 20 * ms && FewSats.cycle(1, 1) == ms && FewSats.cycle(1, 16 or 3) == ms &&
        FewSats.cycle(6, 16384) == FewSats.WEEK && FewSats.cycle(6, 4096 or 1024) == 2000 * ms && FewSats.cycle(6, 2048) == 100 * ms && FewSats.cycle(6, 1024) == 4 * ms && FewSats.cycle(6, 1) == 0L && FewSats.cycle(3, 8) == FewSats.WEEK && FewSats.cycle(5, 1) == 0L, "orbits: what a signal's state gives")
}


fun testSkyDay() {
    println("The Sky tile's figures")
    val data = java.io.File("android/app/src/main/assets/tides.bin").readBytes(); val van = java.time.ZoneId.of("America/Vancouver")
    fun utc(s: String) = java.time.Instant.parse(s).toEpochMilli()
    val now = utc("2027-01-10T20:00:00Z"); val s = SkyDay.at(now, van, 49.274, -123.154, true, data); val t = s.tide
    check(t != null && t.place.name == "Kitsilano" && t.turns.size == SkyDay.TURNS && t.turns.all { it.ms > now } && t.rising == t.turns[0].high && t.now in 0.45f..0.55f && t.curve.size == 49, "Kits at noon: the next four turns, and the day's curve")
    check(s.moon == Moon.Phase.WAXING_CRESCENT && s.lit in 0.02..0.2 && s.nextPhase == Moon.Phase.FIRST_QUARTER && s.moonRiseMs != null && s.moonSetMs != null, "a thin moon, three days old")
    check(s.until > now && s.until <= now + 3_600_000, "good for an hour at most")
    val far = SkyDay.at(now, van, 49.28, -123.12, false, data)
    check(far.tide == null && !far.tideMixed && far.sun is Sun.Day.Times, "without the phone's own position: sun and moon, no tide")
    val spring = SkyDay.at(utc("2026-03-08T20:00:00Z"), java.time.ZoneId.of("America/Los_Angeles"), 34.009, -118.497, true, data)
    check(spring.tide!!.curve.size == 47, "the day the clocks go forward has 23 hours")
    val pole = SkyDay.at(utc("2027-01-07T11:00:00Z"), java.time.ZoneId.of("Europe/Oslo"), 69.6492, 18.9553, true, data)
    check(pole.sun == Sun.Day.NeverUp && !pole.moonUp && pole.moonRiseMs == null && pole.moon == Moon.Phase.NEW, "Tromsø on 7 January: no sun, no moon")
    val clock = { ms: Long -> java.time.Instant.ofEpochMilli(ms).toString().substring(11, 16) }
    check(tideTime(Tides.Turn(utc("2027-01-10T16:03:20Z"), 4.8, true, 9), clock) == "16:05" && tideTime(Tides.Turn(utc("2027-01-10T21:42:00Z"), 3.4, false, 22), clock) == "about 21:40", "times to five minutes, and \"about\" when unsure")
}

// Start a station (BL-025, hand-off 72): the names and colours suggested, the order, the three-word check, and the sample-rate converter for picked files.
/** A made-up set at 120 beats a minute, as a grid in 4 and its sound: [bars] are the lengths of its real bars, one after another from the first beat. */
class BarSet(bars: List<Int>, seed: Int, quiet: IntRange = IntRange.EMPTY, moveAt: Int = -1, moveBy: Int = 0) {
    val inBar = bars.flatMap { n -> List(n) { it to n } }
    private val barOf = bars.flatMapIndexed { j, n -> List(n) { j } }
    val windows = (inBar.size / 2 - 16) / 8 + 1
    // Window w is used from beat 16w + 8. From window [moveAt] the grid's bars start [moveBy] beats later.
    val grid = SetBeats(List(windows) { w ->
        val i = 16 * w + 8; val by = if (moveAt in 0..w) moveBy else 0; val down = i - Math.floorMod(i - by, 4)
        SetBeats.Win(24000.0, down * 24000.0, Math.floorDiv(down - by, 4).toLong(), 0.9f, w == moveAt)
    })
    val feat: FloatArray; val bass: FloatArray
    init {
        val rnd = Random(seed)
        // Each beat of the bar has its own sound, each bar its own chord on top, and everything some noise. The low bands go away in [quiet].
        val part = (3..7).associateWith { n -> List(n) { b -> FloatArray(BeatFeatures.BANDS) { k -> if (k < 4) (if (b == 0) 6f else 5f) else 2f + 3f * rnd.nextFloat() } } }
        val chord = List(bars.size) { FloatArray(BeatFeatures.BANDS) { k -> if (k < 4) 0f else 1.5f * rnd.nextFloat() } }
        val root = List(bars.size) { rnd.nextInt(12) }
        feat = FloatArray(inBar.size * 16 * BeatFeatures.BANDS) { x ->
            val i = x / (16 * BeatFeatures.BANDS); val k = x % BeatFeatures.BANDS; val (b, n) = inBar[i]
            (if (k < 4 && i in quiet) 0f else part.getValue(n)[b][k] + chord[barOf[i]][k]) + 0.5f * rnd.nextFloat()
        }
        bass = FloatArray(inBar.size * 4 * BassChroma.PCS) { x ->
            val g = x / BassChroma.PCS; val i = (((g + 1) * 500 - 1024) / 2000).coerceIn(0, inBar.lastIndex)
            (if (x % BassChroma.PCS == root[barOf[i]]) 1f else 0f) + 0.1f * rnd.nextFloat()
        }
    }
    fun find() = SetBars.find(grid, feat, bass).also { grid.bars = it }
    /** Beats of [r] where the count isn't the real one. */
    fun wrong(r: IntRange) = r.count { i -> grid.at(i * 24000.0 + 9000, true, true)?.let { it.beatInBar to it.beats } != inBar[i] }
}

fun testBars() {
    println("Bars that aren't 4 beats long")
    val four = BarSet(List(300) { 4 }, 1); val none = four.find()
    check(none.spans.isEmpty() && none.unsure.isEmpty() && four.wrong(0 until 1190) == 0, "a set in 4 is left alone")
    for (n in intArrayOf(3, 5, 6, 7)) {
        // 4 min in 4, 3 to 4 min in n, then 4 again.
        val m = BarSet(List(120) { 4 } + List(420 / n) { n } + List(120) { 4 }, 10 + n); val f = m.find()
        val a = 480; val b = a + 420 / n * n
        check(f.spans.size == 1 && f.spans[0].metre == n && f.spans[0].confidence >= 0.5f, "a stretch in $n is found, once")
        check(m.wrong(a + 32 until b - 32) == 0 && m.wrong(16 until a - 32) == 0 && m.wrong(b + 32 until b + 440) == 0, "its beats are counted right, and so are those round it")
        val num = (16 until b + 440).map { m.grid.at(it * 24000.0 + 9000, true, true)!!.bar }
        check(num.zipWithNext().all { (x, y) -> y - x in 0..1 }, "the bar numbers run on through it")
        check((0 until b).all { i -> val x = m.grid.at(i * 24000.0 + 9000, true, true)!!; val y = m.grid.at(i * 24000.0 + 9000, true, false)!!; x.beatFrac == y.beatFrac && x.bpm == y.bpm && y.beats == 4 }, "the beats themselves stay put, and Always count in 4 still does")
        val back = SetBars.decode(f.encode(m.grid), m.grid)
        check(back != null && back.encode(m.grid) == f.encode(m.grid) && SetBars.decode(f.encode(m.grid), four.grid) == null, "it's read back as it was saved, and not for another grid")
        val mid = (a + b) / 2; val w = m.grid.windowOf(mid * 24000.0)
        m.grid.fixes = listOf(SetBeats.Fix(w, w, 1, n))
        check(m.grid.at(mid * 24000.0 + 9000, true, true)!!.beatInBar == Math.floorMod(m.inBar[mid].first - 1, n) && m.grid.at(mid * 24000.0 + 9000, true, false)!!.beatInBar == Math.floorMod(mid, 4), "a listener's bar 1 there moves only that count")
    }
    // One bar of 5 before the drop at beat 485: the grid's bars move a beat later from the next window (8 s from beat 488).
    for ((len, by) in listOf(5 to 1, 6 to 2, 3 to 3)) {
        val drop = 480 + len
        val o = BarSet(List(120) { 4 } + listOf(len) + List(120) { 4 }, 30 + len, quiet = drop - 9 until drop, moveAt = 30, moveBy = by); val f = o.find()
        check(f.spans.size == 1 && f.spans[0].odd >= 0 && f.spans[0].beats[f.spans[0].odd] == len && f.spans[0].metre == 0, "one bar of $len is found where the grid's bars move")
        check(o.wrong(16 until drop + 440) == 0 && o.grid.at((drop - 2) * 24000.0 + 9000, true, true)!!.odd && !o.grid.at((drop + 1) * 24000.0 + 9000, true, true)!!.odd, "only that bar is odd, and every beat is counted right")
        o.grid.fixes = listOf(SetBeats.Fix(25, 29, 1))
        check(!o.grid.at((drop - 2) * 24000.0 + 9000, true, true)!!.odd, "not where a listener has said where bar 1 is")
    }
}

fun testJoinPlan() {
    println("Joining a station: Music, Time, Sound")
    fun facts(asked: Boolean = true, since: Double = 3.0, online: Boolean = true, wifi: Boolean = true, found: Boolean = true, list: Boolean = true, ahead: Long = 2, music: Boolean = false, keep: Boolean = false,
              clock: ClockMode? = ClockMode.NTP, ms: Double = 23.2, wait: Double = 3.0, sats: Boolean = false, approx: Boolean = false, volume: Int = 60) =
        joinPlan(JoinFacts(asked, since, online, wifi, found, list, ahead, music, keep, clock, ms, wait, sats, approx, "Headphones", volume))
    val good = facts(music = true)
    check(good.ready && !good.fixing && good.time.figure == "±24 ms" && good.time.text == "From the internet" && good.sound.text == "Headphones, volume 60 %", "all three done: the music can start")
    check(facts(asked = false, found = false, list = false, ahead = 0).let { it.music.state == JoinState.WAITING && !it.ready }, "nothing is fetched before Listen")
    check(facts(found = false, list = false, ahead = 0).music.text == "Finding the station" && facts(list = false, ahead = 0).music.text == "Getting the set list" && facts().music.figure == "40 %", "then each step in turn")
    val apart = facts(since = 21.0, found = false, list = false, ahead = 0)
    check(apart.music.fixes == listOf(JoinFix.USE_MOBILE, JoinFix.KEEP_TRYING) && apart.fixing, "20 s on Wi-Fi with nobody reached")
    check(facts(since = 21.0, found = false, list = false, ahead = 0, keep = true).music.state == JoinState.BUSY && facts(since = 21.0, found = false, list = false, ahead = 0, wifi = false).music.state == JoinState.BUSY, "not once they keep trying, nor on mobile data")
    check(facts(since = 61.0, found = false, list = false, ahead = 0, keep = true).music.fixes == listOf(JoinFix.OTHER_STATIONS) && facts(since = 61.0, ahead = 3).music.state == JoinState.BUSY, "a minute with nothing: nobody has it, unless music is coming")
    val off = facts(online = false, found = false, list = false, ahead = 0, clock = null)
    check(off.music.fixes == listOf(JoinFix.OPEN_WIFI) && off.time.fixes == listOf(JoinFix.USE_SATELLITES) && !off.ready, "no internet: both name their fix")
    check(facts(online = false, music = true, clock = ClockMode.PEER).let { it.ready && it.time.text == "From a phone nearby" }, "music and time from a phone nearby will do")
    val loose = facts(music = true, ms = 140.0)
    check(loose.ready && loose.time.state == JoinState.MISSING && loose.time.figure == "±140 ms" && facts(music = true, ms = 40.0).time.state == JoinState.DONE, "a loose clock is said, and doesn't stop the music")
    check(facts(music = true, volume = 0).let { it.ready && it.sound.fixes == listOf(JoinFix.VOLUME_UP) }, "nor does the volume")
    check(!facts(music = true, clock = null, sats = true).ready && facts(clock = null, approx = true).time.fixes == listOf(JoinFix.PRECISE), "no time at all does; an approximate location is explained")
    val n = { x: Int -> "$x" }
    check(inStepWords(213, 23.1, n) == ("with 213 phones, to within 24 ms" to "In 24 ms, sound travels about 8 metres."), "in step with everyone")
    check(inStepWords(0, 0.4, n) == ("You're the first one here." to "In 1 ms, sound travels about 34 cm.") && inStepWords(null, 24.0, n).first == "to within 24 ms" && inStepWords(1, Double.NaN, n) == ("with 1 phone" to ""), "alone, unknown, and one other")
}

fun testCardPlan() {
    println("Home's one card slot")
    val notes = HashMap<HomeCard, CardNote>()
    fun pick(heard: Double = 30.0, ever: Double = heard, first: Boolean = false, shown: Set<HomeCard> = emptySet(), passed: Set<HomeCard> = emptySet(), cur: HomeCard? = null, curS: Double = 0.0, err: Double? = 24.0, sats: Boolean = false,
             given: Boolean = false, back: Boolean = false, notices: Boolean = false, day: Int = 0, newName: Boolean = false, renamed: Boolean = false, quiet: Boolean = false, now: Long = 1_000_000L) =
        pickCard(CardFacts(now, heard, ever, first, shown, passed, cur, curS, err, sats, given, true, back, notices, true, day, newName, renamed, quiet) { notes[it] ?: CardNote() })
    check(pick(heard = 19.0) == null && pick() == HomeCard.TOGETHER && pick(heard = 0.0, ever = 5000.0, day = 3) == null, "nothing before 20 s of sound, nor while nothing plays")
    check(pick(heard = 90.0, cur = HomeCard.TOGETHER, curS = 70.0) == HomeCard.TOGETHER, "a card keeps its place while another waits")
    check(pick(heard = 400.0, cur = HomeCard.TOGETHER, curS = 301.0) == HomeCard.SATELLITES && pick(heard = 400.0, cur = HomeCard.TOGETHER, curS = 301.0, sats = true) == HomeCard.TOGETHER, "for five minutes, or for good if nothing waits")
    check(pick(heard = 400.0, cur = HomeCard.SATELLITES, passed = setOf(HomeCard.TOGETHER)) == HomeCard.SATELLITES && pick(heard = 400.0, sats = true, passed = setOf(HomeCard.TOGETHER)) == null, "one that was passed over stays away")
    notes[HomeCard.TOGETHER] = CardNote().ended()
    check(pick(heard = 59.0) == null && pick(heard = 61.0) == HomeCard.SATELLITES && pick(heard = 61.0, err = 4.9) == null && pick(heard = 61.0, err = null) == null, "satellites after a minute, only while the time is loose")
    notes[HomeCard.SATELLITES] = CardNote().notNow(1_000_000L)
    val week = CardNote.WAIT_MS
    check(pick(heard = 61.0) == null && pick(heard = 61.0, now = 1_000_001L + week) == HomeCard.SATELLITES, "Not now is seven days")
    check(pick(heard = 61.0, now = -5L) == HomeCard.SATELLITES, "a phone clock that went back doesn't make it longer")
    notes[HomeCard.SATELLITES] = notes[HomeCard.SATELLITES]!!.notNow(1_000_001L + week)
    check(pick(heard = 61.0, now = 9 * week) == null, "twice is never")
    check(pick(heard = 61.0, ever = 600.0) == HomeCard.SHOW_CODE && pick(heard = 61.0, ever = 599.0) == null, "the code after ten minutes in all")
    check(pick(back = true) == HomeCard.KEPT_PLAYING && pick(back = true, notices = true) == null && pick(day = 1) == HomeCard.COUNTRY, "notifications on the first return, the country on day 2")
    val two = setOf(HomeCard.TOGETHER, HomeCard.SATELLITES)
    check(pick(ever = 700.0, first = true, shown = two) == null && pick(ever = 700.0, shown = two) == HomeCard.SHOW_CODE, "two at most in the first session")
    check(pick(first = true, shown = two, newName = true, cur = HomeCard.TOGETHER) == HomeCard.NEW_NAME && pick(heard = 0.0, renamed = true) == HomeCard.RENAMED, "a station's new name comes first and doesn't count")
    check(pick(first = true, shown = two, given = true, sats = true, err = 1.2) == HomeCard.AGAIN && pick(given = true, sats = true, err = 8.0) == null, "satellites in: listen again, once the time is tight")
    check(pick(heard = 0.0, quiet = true) == HomeCard.QUIET, "gone quiet shows with nothing playing")
    val n = CardNote.parse(notes[HomeCard.SATELLITES]!!.toString())!!
    check(n.no == 2 && !n.done && n.untilMs == notes[HomeCard.SATELLITES]!!.untilMs && CardNote.parse("x") == null && CardNote.parse("1:a:2") == null, "answers survive a restart")
    val h = 3_600_000L
    val q = QuietWatch(); q.tick(1000L, true, true)
    for (i in 1..3500) q.tick(1000L + i * 1000L, false, true)
    check(!q.quiet(1000L + 25 * h), "a day without a word, but not an hour online: not quiet")
    for (i in 3501..3700) q.tick(1000L + i * 1000L, false, true)
    check(q.quiet(1000L + 25 * h) && !q.quiet(1000L + 23 * h), "an hour online and a day")
    q.tick(1000L + 25 * h, false, false); check(q.quiet(1000L + 25 * h) && q.onlineS < 3710, "a long gap doesn't count as online")
    q.tick(1000L + 26 * h, true, true); check(!q.quiet(1000L + 26 * h), "and one word from it ends it")
}

/** The user's rule, 31 Dec 2026: Keet is in every look of React, always. It got lost several times when a look was made anew. */
fun testKeet() {
    println("Keet in every look")
    val ui = java.io.File("android/app/src/main/java/org/beachsync/proto/ui")
    fun body(file: String, name: String) = java.io.File(ui, file).readText().substringAfter("fun $name(", "").substringBefore("\n}\n")
    for ((f, n) in listOf("Reactions.kt" to "ReactionTray", "TileStyles.kt" to "ReactLine", "JumboTiles.kt" to "JumboReact", "look/LookPages.kt" to "Emoji", "look/LookPages.kt" to "LookReact", "look/LookHome.kt" to "Figure"))
        check(body(f, n).let { "KeetBird(" in it || "KeetLine(" in it }, "$n has Keet")
    check("KeetLine()" in body("NowPlaying.kt", "NowPlaying"), "V1.0's player has Keet")
    check(LookPlan.withFirstHome("STANDARD", false) == "BEFORE" && LookPlan.withFirstHome("JUMBO", false) == "BEFORE" && LookPlan.withFirstHome("CLEAN", false) == "CLEAN" && LookPlan.withFirstHome("COMPACT", true) == "COMPACT", "New home screen off became the look V1.0")
    check("Emoji(v)" in body("look/LookBlocks.kt", "ReactBlock") && "Word(\"Chat\")" in body("look/LookHome.kt", "PlayerWords") && "KeetChatSaysChat(" in java.io.File(ui, "HomeV2.kt").readText(), "the React card and the player have Keet")
    check(java.io.File(ui, "look/LookHome.kt").readLines().any { "REACTIONS -> LookRow(" in it && "KeetBird(" in it }, "the React line has Keet")
    check(listOf("KeetBird", "KeetLine", "KeetChatSaysChat", "KeetChatChip").none { "chat == null) return" in body("KeetChat.kt", it) }, "it doesn't vanish when the station has no room")
}

fun testSetTile() {
    println("The set list with a screen of its own")
    val saved = listOf("PLAY", "ONAIR", "SYNC"); val now = JumboPlan.withSetList(saved)
    check(now == listOf("PLAY", "ONAIR", "SETLIST", "SYNC") && JumboPlan.withSetList(now) == now && JumboPlan.withSetList(listOf("PLAY")) == listOf("PLAY", "SETLIST"), "added once, after On air today")
    check(LookPiece.SETLIST.sizes == listOf(LookSize.JUMBO) && NamePlan.ofTile("SETLIST", "JUMBO") == NameTag.SET_LIST_FULL && LookPlan.HOME.none { it.piece == LookPiece.SETLIST }, "a whole screen only, with a name")
    check(JumboPlan.rowsIn(640f, 64f) == 10 && JumboPlan.rowsIn(20f, 64f) == 1 && JumboPlan.pages(25, 10) == 3 && JumboPlan.pages(10, 10) == 1 && JumboPlan.pages(0, 10) == 1, "as many as fit, and pages for the rest")
    val v2 = java.io.File("android/app/src/main/java/org/beachsync/proto/ui/HomeV2.kt").readText()
    check("SetListChip(" !in v2.substringAfter("HomeTile.PLAY -> JumboPlay(").substringBefore("LocalJumboTop.current)") && "KeetBird(" in v2.substringAfter("HomeTile.PLAY -> JumboPlay(").substringBefore("LocalJumboTop.current)"), "the full-screen player has no button for it, and keeps Keet")
}

fun testRectangles() {
    println("A card for each set, in the order they play")
    check(JumboPlan.rectangles(listOf("c", "a", "x", "c", "b"), listOf("a", "b", "c", "d")) == listOf("c", "a", "b", "d"), "in the order they play, each once, the rest after them; one that isn't here has no card")
    check(JumboPlan.rectangles(emptyList(), listOf("a")) == listOf("a") && JumboPlan.rectangles(listOf("a"), emptyList()).isEmpty(), "with no order, what's here; with nothing here, none")
    check(JumboPlan.withRectangles(JumboPlan.withTempo(JumboPlan.withSetList(listOf("PLAY", "ONAIR", "SYNC")))) == listOf("PLAY", "ONAIR", "SETLIST", "RECTANGLES", "TEMPO", "SYNC") && JumboPlan.withRectangles(listOf("RECTANGLES", "SETLIST")) == listOf("RECTANGLES", "SETLIST"), "added once, after the set list")
    check(LookPiece.RECTANGLES.sizes == listOf(LookSize.JUMBO) && NamePlan.ofTile("RECTANGLES", "JUMBO") == NameTag.RECTANGLES_FULL && NameTag.RECTANGLES_FULL.text == JumboPlan.RECT_NAME && LookPlan.HOME.none { it.piece == LookPiece.RECTANGLES }, "a whole screen only, by the name on it")
}

fun testTempoTile() {
    println("The tempo map with a screen of its own")
    val now = JumboPlan.withTempo(listOf("PLAY", "ONAIR", "SETLIST", "SYNC"))
    check(now == listOf("PLAY", "ONAIR", "SETLIST", "TEMPO", "SYNC") && JumboPlan.withTempo(now) == now && JumboPlan.withTempo(listOf("PLAY")) == listOf("PLAY", "TEMPO"), "added once, after the set list")
    check(LookPiece.TEMPO.sizes == listOf(LookSize.JUMBO) && NamePlan.ofTile("TEMPO", "JUMBO") == NameTag.TEMPO_FULL && NameTag.TEMPO_FULL.text == JumboPlan.TEMPO_NAME && LookPlan.HOME.none { it.piece == LookPiece.TEMPO }, "a whole screen only, by the name on it")
    check(JumboPlan.tempoRange(118, 126) == (115 to 130) && JumboPlan.tempoRange(120, 120) == (115 to 125) && (60..200).all { b -> JumboPlan.tempoRange(b, b).let { (lo, hi) -> lo < b && b < hi && lo % 5 == 0 && hi % 5 == 0 } }, "the scale holds every bar, in whole fives")
    check(JumboPlan.tempoStep(115, 130, 9f) == 5 && JumboPlan.tempoStep(80, 180, 9f) == 20 && JumboPlan.tempoStep(80, 180, 11f) == 10, "its figures don't run into each other")
}

fun testTalk() {
    println("The station's conversation, read in Brocast")
    val utc = java.time.ZoneId.of("UTC"); val now = java.time.Instant.parse("2027-01-01T20:00:00Z"); fun at(t: String) = java.time.Instant.parse(t).epochSecond
    val all = listOf(Spoken(1, at("2026-12-30T23:59:00Z"), "Ann", "a"), Spoken(2, at("2026-12-31T00:01:00Z"), "Ann", "b"), Spoken(3, at("2026-12-31T00:03:00Z"), "Ann", "c"), Spoken(4, at("2026-12-31T00:20:00Z"), "Ann", "d"), Spoken(5, at("2027-01-01T09:05:00Z"), "", "e", true), Spoken(6, at("2027-01-01T09:05:10Z"), "", "f"))
    val rows = TalkPlan.rows(all, now.toEpochMilli(), utc)
    check(rows.joinToString(" ") { if (it is TalkDay) "[${it.text}]" else (it as TalkLine).let { l -> l.said.text + if (l.head) "*" else "" } } == "[30 Dec 2026] a* [Yesterday] b* c d* [Today] e* f*", "days, and a name once for a run of messages; people without a name are never run together")
    check(rows.map { it.key }.toSet().size == rows.size && TalkPlan.rows(emptyList(), 0, utc).isEmpty(), "every row has a key of its own")
    check(TalkPlan.time(all[4].atS, utc) == "09:05" && TalkPlan.time(all[4].atS, java.time.ZoneId.of("Asia/Tokyo")) == "18:05" && TalkPlan.by("") == "Someone" && TalkPlan.by("Ann") == "Ann", "the phone's own time, and a word for no name")
    check(!TalkPlan.readable(null) && !TalkPlan.readable(Talk(1, emptyList())) && TalkPlan.readable(Talk(1, all)), "an empty or unknown conversation leaves the button as it was")
    val ui = java.io.File("android/app/src/main/java/org/beachsync/proto/ui"); val keet = java.io.File(ui, "KeetChat.kt").readText()
    check("KeetSheet.ROOM -> TalkPage(" in keet && "if (!readable) return joinChat(" in keet, "every Chat button leads to it")
    val roots = ui.walk().filter { it.extension == "kt" && it.name != "KeetChat.kt" && "KeetChatSheets(" in it.readText() }.map { it.name }.toSet()
    check(roots.containsAll(setOf("HomeV2.kt", "LookHome.kt", "LookPages.kt", "NowPlaying.kt", "FindStation.kt", "LookShare.kt")), "and every screen with one can show it ($roots)")
}

fun testMoonAndSun() {
    println("The moon to look around on, and the sun to drag")
    // Meeus, Astronomical Algorithms, example 53.a: 1992 April 12, 0h TD.
    val m = java.time.Instant.parse("1992-04-12T00:00:00Z").toEpochMilli(); val f = Moon.facing(m, 49.0, -123.0)
    check(abs(f.lon + 1.206) < 0.05 && abs(f.lat - 4.194) < 0.05 && abs(f.axis - 15.08) < 0.1 && abs(f.sunLon - 67.89) < 0.1 && abs(f.sunLat - 1.46) < 0.05, "the moon faces us as in Meeus (${f.lat}, ${f.lon}, axis ${f.axis}, sun ${f.sunLat}, ${f.sunLon})")
    val now = java.time.Instant.parse("2026-12-31T20:00:00Z").toEpochMilli(); var worst = 0.0
    for (d in 0 until 29) for ((la, lo) in listOf(49.0 to -123.0, -34.0 to 151.0, 1.0 to 104.0)) {
        val t = now + d * 86_400_000L; val lit = Moon.at(t).lit; if (lit !in 0.05..0.95) continue
        val x = Moon.facing(t, la, lo); val v = MoonPlan.View(x.lat, x.lon, x.north, 0f, 0f, 1f); val s = MoonPlan.point(x.sunLat, x.sunLon)
        worst = maxOf(worst, abs(MoonPlan.turn(Moon.litSide(t, la, lo), Math.toDegrees(kotlin.math.atan2(v.right(s).toDouble(), v.up(s).toDouble())))), 100 * abs((1 + v.z(s)) / 2 - lit))
    }
    check(worst < 1.0, "the ball is lit on the side and as much as the moon is, for a month in three places (worst $worst)")
    val all = MoonPlan.read(java.io.File("android/app/src/main/assets/moon/places.tsv").readText()); fun place(n: String) = all.first { it.name == n }
    check(all.size > 700 && abs(place("Tycho").lat + 43.3) < 0.3 && abs(place("Mare Crisium").lon - 59.1) < 0.5 && place("Mare Crisium").label == "Sea of Crises" && all.count { it.kind == MoonPlan.Kind.LANDING } == 17, "the places are read (${all.size})")
    check(all.all { MoonPlan.about(it).let { a -> a.length in 20..330 && "&" !in a && "  " !in a } } && MoonPlan.about(place("Maginus")) == "A crater 156 km across. Named after Giovanni Antonio Magini, Italian astronomer, mathematician (1555-1617)." && "far side" in MoonPlan.about(all.first { it.kind == MoonPlan.Kind.CRATER && it.fact.isEmpty() && MoonPlan.far(it.lat, it.lon) && abs(it.lon) > 140 && abs(it.lat) < 40 }), "each has something to say (longest ${all.maxOf { MoonPlan.about(it).length }}; ${MoonPlan.about(place("Maginus"))})")
    val up = MoonPlan.View(0.0, 0.0, 0.0, 0f, 0f, 100f); check(up.x(place("Mare Crisium").at) > 70 && up.y(place("Tycho").at) > 60, "with north up, Crisium is on the right and Tycho low")
    for (north in listOf(0.0, 70.0, 200.0)) { val (la, lo) = MoonPlan.dragged(10.0, 20.0, north, 30f, -12f, 1000f); val v = MoonPlan.View(la, lo, north, 0f, 0f, 1000f); val p = MoonPlan.point(10.0, 20.0); check(abs(v.x(p) - 30) < 1.5 && abs(v.y(p) + 12) < 1.5, "the ground stays under the finger with north at $north (${v.x(p)}, ${v.y(p)})") }
    check(MoonPlan.touched(all, up, up.x(place("Tycho").at) + 1, up.y(place("Tycho").at), 3f, MoonPlan.Sights.CRATERS)?.name == "Tycho" && MoonPlan.touched(all, up, 99f, 99f, 3f, null) == null, "a touch finds the place under it, and nothing off the ball")
    val net = MoonPlan.Net(); val sun = MoonPlan.point(0.0, 90.0); var used = 0; var inside = true
    for (p in 0 until MoonPlan.PATCHES) { used += net.lay(p, up, sun, 0f); for (i in 0 until net.corners) if (hypot(net.xy[2 * i], net.xy[2 * i + 1]) > 100.01f) inside = false }
    check(used / 6 in MoonPlan.PATCHES * 648..MoonPlan.PATCHES * 648 + 400 && inside, "half the net is in front, and none of it outside the ball (${used / 6})")
    net.lay(5, up, sun, 0f); val west = net.shade[18 * 37 + 18] ushr 24; net.lay(6, up, sun, 0f); val east = net.shade[18 * 37 + 18] ushr 24; check(west == 255 && abs(east - 255 * (1 - sqrt(0.5))) < 3, "lit from the right: the right is light and the left is dark ($west, $east)")
    val t = MoonPlan.inPicture(6, true, 3072, 1536); check(t[0] == 1536f && t[1] == 768f && MoonPlan.inPicture(6, false, 2048, 2048).let { it[it.size - 1] == 2048f && it[0] == 0f } && MoonPlan.near(-20.0, 45.0, 10.0) == listOf(6) && MoonPlan.near(0.0, 0.0, 90.0).size == 4, "each net has its part of the photograph")
    for (i in 0 until 9) check(java.io.File("android/app/src/main/assets/moon/${if (i == 8) "all" else "$i"}.webp").length() > 100_000, "photograph $i is there")

    val la = 49.28; val lo = -123.12; val noon = java.time.Instant.parse("2026-06-21T20:14:00Z").toEpochMilli(); val clock = { _: Long -> "13:14" }
    check(abs(Sun.azimuth(noon, la, lo) - 180) < 2 && Sun.azimuth(noon - 6 * 3_600_000, la, lo) in 60.0..100.0 && Sun.azimuth(noon + 6 * 3_600_000, la, lo) in 260.0..300.0 && Sun.azimuth(noon, -34.0, lo).let { it < 3 || it > 357 }, "the sun goes from east by south to west, and by north in the south (${Sun.azimuth(noon, la, lo)})")
    check(SunPlan.says(noon, la, lo, clock) == ("13:14, daylight" to "the sun is 64° up, in the south") && SunPlan.does(noon, la, lo) == "Your shadow is 50 % of your height.", "${SunPlan.says(noon, la, lo, clock)}, ${SunPlan.does(noon, la, lo)}")
    check(SunPlan.light(3.0, true) == "golden hour" && SunPlan.light(-3.0, true) == "dawn" && SunPlan.light(-3.0, false) == "dusk" && SunPlan.light(-30.0, false) == "night", "the light has its name")
    val o = SunPlan.outermost(now, java.time.ZoneId.of("America/Vancouver"), la, lo); check(o.size == 2 && abs(o[0].highest - 64.1) < 0.6 && abs(o[1].highest - 17.3) < 0.6, "the year's outermost days (${o.map { it.highest }})")
    check(SunPlan.overhead(now)!!.second > 40 && SunPlan.overhead(now + 8 * 3_600_000)!!.second > 60, "the sun is high somewhere (${SunPlan.overhead(now)})")
}

fun testCablePlan() {
    println("Internet time: the cables")
    val dir = java.io.File("android/app/src/main/assets/cables"); fun text(n: String) = java.io.File(dir, n).readText()
    val w = CablePlan.read(text("route-graph.txt"), text("cables-lines.txt"), text("cables-named.tsv")); val facts = CablePlan.facts(text("facts.tsv"))
    check(w.nodes.size > 1500 && w.edges.size > 2500 && w.cables.size > 500 && w.net.size > 200 && w.cables.count { it.lines.isNotEmpty() } > 560, "the map is whole (${w.nodes.size}, ${w.edges.size}, ${w.cables.size}, ${w.net.size})")
    check((w.net + w.cables.flatMap { it.lines }).all { v -> v.size % 3 == 0 && (0 until v.size / 3).all { abs(sqrt((v[3 * it] * v[3 * it] + v[3 * it + 1] * v[3 * it + 1] + v[3 * it + 2] * v[3 * it + 2]).toDouble()) - 1) < 1e-3 } }, "every point is on the ball")
    check(facts.size == 18 && facts.all { it.text.length in 20..220 && it.place.isNotEmpty() && '.' in it.source }, "18 facts, each with a place and a source")
    val home = 49.28 to -123.12; val at = listOf(51.43 to -0.34, 52.29 to 10.46, 37.87 to -122.27, 49.28 to -123.12, -89.0 to 0.0)
    val r = CablePlan.routes(w, home, at); val london = r[0]!!
    check(london.km in 7500.0..16000.0 && r[1]!!.km > 7500 && r[2]!!.km in 1200.0..3500.0 && r[4] == null, "Vancouver to Teddington, Braunschweig and Berkeley by cable, and no route to the South Pole (${r.map { it?.km?.toInt() }})")
    check(at.indices.all { i -> r[i] == null || r[i]!!.km >= JumboPlan.km(home.first, home.second, at[i].first, at[i].second) * 0.98 - 60 }, "no route is shorter than the straight way")
    check(r.filterNotNull().all { x -> x.legs.first().d0 == 0.0 && x.legs.last().d1 == x.km && x.legs.zipWithNext().all { (a, b) -> a.d1 == b.d0 && (0..2).all { c -> abs(a.line[a.line.size - 3 + c] - b.line[c]) < 1e-4 } } }, "each stretch begins where the last one ended")
    val leg = london.legs.maxBy { it.d1 - it.d0 }; val mid = (leg.d0 + leg.d1) / 2
    check(CablePlan.part(leg, leg.d1, leg.d1 + 10) == null && CablePlan.part(leg, leg.d0 - 5, leg.d1 + 5)!!.size == leg.line.size && CablePlan.part(leg, mid - 1, mid + 1)!!.size >= 6, "the lit part of a stretch")
    check(CablePlan.thereAndBack(0.5, 50_000_000, 20)!!.let { abs(it - 1) < 1e-9 } && abs(CablePlan.thereAndBack(0.25, 50_000_000, 20)!! - 0.5) < 1e-9 && CablePlan.thereAndBack(1.2, 50_000_000, 20) == null, "out with the question, back with the answer, then a pause")
    val say = CablePlan.Route(10_200.0, emptyList())
    check(CablePlan.clock(say, 180_000_000).let { "10,200 km" in it && "at least 100 ms" in it && "took 180 ms: 1.8 times that" in it } && "shorter than our guess" in CablePlan.clock(say, 50_000_000) && "No answer" in CablePlan.clock(say, -1) && "no cable route" in CablePlan.clock(null, 9_000_000), "a clock's card, also where the guess is too long")
    check(w.cables.all { CablePlan.cable(it).let { s -> s.isNotEmpty() && "  " !in s } }, "every cable has something to say")
}

fun testPlacePlan() {
    println("Internet time by place")
    val ms = 1_000_000L
    val list = listOf(NtpHost("a1", "EU", "METAS", "Bern", 46.93, 7.45, ""), NtpHost("a2", "EU", "METAS", "Bern", 46.93, 7.45, ""), NtpHost("b", "EU", "OBSPM", "Paris", 48.84, 2.34, ""),
        NtpHost("c", "NA", "NIST", "Boulder", 39.99, -105.26, ""), NtpHost("d", "ASIA", "NICT", "Tokyo", 35.71, 139.49, ""), NtpHost("e", "EU", "CZ.NIC", "Prague", 50.08, 14.43, ""), NtpHost("f", "EU", "CESNET", "Prague", 50.08, 14.43, ""))
    val places = placesOf(list, listOf("mine.example", "a1"))
    check(places.size == 7 && places[0].hosts == listOf("a1", "a2") && places.last().added && places.count { it.city == "Prague" } == 2, "a place is an operator in a city; the listener's own stand alone")
    val asked = askedOutcomes(listOf("a1", "a2", "b", "c", "d", "e", "f"), mapOf("a1" to (NtpFate.KEPT to 13 * ms), "b" to (NtpFate.REJECTED_BY_IQR to 28 * ms), "e" to (NtpFate.REJECTED_BY_INTERSECTION to 18 * ms), "f" to (NtpFate.KEPT to 11 * ms)),
        mapOf("a2" to 15 * ms), mapOf("c" to 300 * ms), emptyMap(), emptySet())
    val rows = placeRows(places, asked)
    check(rows.map { it.fate } == listOf(PlaceFate.USED, PlaceFate.USED, PlaceFate.OFF, PlaceFate.DISAGREED, PlaceFate.TOO_SLOW, PlaceFate.SILENT), "one fate each, in the page's order")
    check(rows[0].place.operator == "CESNET" && rows[1].servers.map { it.host } == listOf("a1", "a2") && rows[1].rttNs == 13 * ms, "quickest first; the counted server speaks for the place")
    check(placeRows(places, listOf(NtpAsked("a1", NtpOutcome.SILENT, -1, false), NtpAsked("a2", NtpOutcome.COUNTED, 9 * ms, true)))[0].let { it.fate == PlaceFate.USED && it.servers[0].host == "a2" }, "a spare that stood in counts")
    val kept = carryOver(asked, listOf(NtpAsked("b", NtpOutcome.COUNTED, 20 * ms, true)), setOf("c", "b"))
    check(kept.map { it.host } == listOf("b", "c") && kept[0].outcome == NtpOutcome.COUNTED, "resting servers keep what they had, others don't")
    check(abs(bearingDeg(0.0, 0.0, 0.0, 10.0) - 90) < 1e-9 && abs(bearingDeg(10.0, 0.0, 0.0, 0.0) - 180) < 1e-9 && bearingDeg(45.46, 9.19, 39.99, -105.26).let { it > 300 && it < 330 }, "bearings: east, south, and Boulder is north-west of Milan")
    check(abs(dialRadius(25.0) - 0.316) < 0.001 && dialRadius(900.0) == 1.0 && replayMs(0.0) == 0.0 && replayMs(1.7) == 250.0 && replayMs(9.0) == 250.0, "the rings and the replay's ring")
    val here = roughlyHere(rows)!!
    check(here.first in 46.0..51.0 && here.second in 5.0..15.0 && roughlyHere(emptyList()) == null, "roughly here: between the three quickest")
    val crowd = (0 until 54).map { i -> PlaceRow(Place("p$i", "c", "o", "EU", 48.0 + (i % 7) * 0.2, 11.0 + (i / 7) * 0.2, listOf("h$i")), if (i == 53) PlaceFate.TOO_SLOW else PlaceFate.USED, (if (i == 53) 400 else 15 + i % 5) * ms, listOf(NtpAsked("h$i", NtpOutcome.COUNTED, 1, true))) }
    val spots = dialSpots(crowd, 45.46 to 9.19, 133.0)
    var worst = 1e9
    for (i in spots.indices) for (j in 0 until i) worst = minOf(worst, hypot(spots[i].x - spots[j].x, spots[i].y - spots[j].y) - spots[i].r - spots[j].r)
    check(worst > 1.5 && spots.all { hypot(it.x, it.y) <= 133.01 }, "54 places in one corner don't touch (closest gap ${"%.2f".format(worst)} dp) and stay on the dial")
    check(spots.first { it.row.fate == PlaceFate.TOO_SLOW }.let { abs(hypot(it.x, it.y) - 133) < 0.01 } && spots[spotAt(spots, spots[7].x, spots[7].y, 141.0)] === spots[7], "too slow sits on the rim; a touch finds its dot")
    check(pickSpread((0 until 40).map { Place("$it", "", "", "", 0.0, 0.0, listOf("$it")) to it * ms }).let { l -> l.size == 12 && l.first().key == "0" && l.last().key == "39" && l.distinct().size == 12 } && pickSpread(emptyList()).isEmpty(), "12 spread from the nearest to the farthest")
    fun w(b: RoundBoard?, asking: Pair<Int, Int>? = null, net: Boolean = true, err: Double? = 5.9, clock: Double? = 30.2, age: Long = 125_000, next: Int? = 5) = boardWords(b, asking, 54, net, err, clock, age, next)
    val b = RoundBoard(1, 0, "intersection", 36, 44, asked)
    check(w(b) == ("36 places agree" to "to within ±5.9 ms, 2 min ago") && w(b, err = 23.1, age = 5_000).second == "to within ±24 ms, just now", "the headline")
    check(w(b, 33 to 54) == ("33 answers" to "asking all 54 places") && w(b, 1 to 49) == ("1 answer" to "asking 49 places") && w(null) == ("Asking" to "asking all 54 places"), "counting up")
    check(w(RoundBoard(1, 0, "single", 1, 3, asked)) == ("Only 3 answers" to "Too few to be sure. It asks again in 5 minutes."), "too few")
    val none = RoundBoard(1, 0, "none", 0, 0, asked)
    check(w(none).second == "This network may be blocking time servers." && w(none, net = false).second == "No internet. Your clock runs on by itself, ±31 ms by now.", "nothing at all")
    check(checkWords(HostProbe("h", false, 0, -1, dnsFailed = true), null, 0.0).first.startsWith("Can't find that name"), "a misspelt server name isn't called a server that is down")
    check(!checkWords(HostProbe("h", false, 0, -1), null, 0.0).second && !checkWords(HostProbe("h", true, 2, ms), 0.0, 9.0).second && checkWords(HostProbe("h", true, 1, 24 * ms), 4.0, 30.0) == ("It answered in 24 ms and keeps good time." to true) &&
        checkWords(HostProbe("h", true, 1, 24 * ms), -3204.0, 30.0) == ("It answered, but its time is 3.2 s off." to false) && checkWords(HostProbe("h", true, 1, 24 * ms), null, 30.0).first == "It answered in 24 ms.", "adding one")
}

/** The goosebumps log (hand-off 94, BL-168, BL-209): places in a set, rows, the cap, and stretches of watching. */
/** The Enter the set dock (hand-off 80, BL-090): bars from the beat grid, layers, the window of 32 bars, the line to come in on, and the words. */
fun testDock() {
    fun check(what: String, ok: Boolean) = check(ok, what)
    // 120 BPM from 0.5 s: a bar is 2 s. After 40 s the next record's bars start a beat later, at the grid's own mark.
    val per = 24000.0
    fun win(down: Double, bar0: Long, moved: Boolean = false) = SetBeats.Win(per, down, bar0, 1f, moved)
    val steady = SetBeats(List(20) { win(24000.0, 0) })
    val bars = dockBars(steady, 100.0)
    check("dock: 2 s bars from 0.5 s, none missed", (1 until bars.size).all { Math.abs(bars.from[it] - bars.to[it - 1]) < 1e-6 && Math.abs(bars.to[it] - bars.from[it] - 2.0) < 1e-6 } && Math.abs(bars.from[1] - 0.5) < 1e-6)
    check("dock: numbers go up by one", (1 until bars.size).all { bars.number[it] == bars.number[it - 1] + 1 })
    check("dock: half-way through a bar", Math.abs(bars.place(bars.from[7] + 1.0) - 7.5) < 1e-6 && bars.place(-9.0) == 0.0)
    check("dock: the next bar", bars.after(bars.from[7] + 0.1) == 8 && bars.after(1000.0) == null)
    val moved = SetBeats(List(20) { if (it < 5) win(24000.0, 0) else win(48000.0, 0, it == 5) })
    val m = dockBars(moved, 100.0)
    check("dock: where the bars move, they stay in order and never overlap", (1 until m.size).all { m.from[it] > m.from[it - 1] && m.to[it - 1] <= m.from[it] + 1e-6 })
    check("dock: a set with no beats has no bars", dockBars(SetBeats(List(5) { null }), 40.0).size == 0)

    val l = nextBarLine(steady, 10.0, 0.3)!!
    check("dock: the next line is 0.5 s on", Math.abs(l.inS - 0.5) < 1e-6 && Math.abs(l.barS - 2.0) < 1e-6)
    check("dock: a line too close is passed over", Math.abs(nextBarLine(steady, 10.4, 0.3)!!.inS - 2.1) < 1e-6)
    check("dock: no line without beats", nextBarLine(SetBeats(List(5) { null }), 10.0, 0.3) == null)

    check("dock: states", listOf(dockState(true, true, true, 3.0, false), dockState(true, false, true, 210.0, false), dockState(false, false, true, 210.0, false), dockState(false, false, true, 48.6, false), dockState(false, false, true, 3.0, true), dockState(true, false, false, Double.NaN, true)) ==
        listOf(DockState.ENTERING, DockState.PLAYING, DockState.WAITING, DockState.READY, DockState.DOWNLOADING, DockState.WAITING))
    // The Moto g32's speaker, never measured, with its clock at 35 ms: ready, and it says what's in the way (26 Dec).
    check("dock: an unmeasured speaker is not a clock to wait for", dockState(false, false, true, 35.1, false) == DockState.READY && dockBlock(35.1, 300.0, false, "speaker") == "speaker not measured")
    check("dock: in step only when it is", dockStep(0.2, 2.0, true, "speaker", "±2 ms") == "in step with everyone" && dockStep(23.8, 24.0, true, "speaker", "±24 ms") == "within ±24 ms of everyone" && dockStep(0.2, 20.1, true, "speaker", "±20 ms") == "within ±20 ms of everyone")
    check("dock: an output nobody measured", dockStep(0.2, 300.0, false, "headphones", "±300 ms") == "on time · headphones not set" && dockStep(Double.NaN, Double.NaN, false, "headphones", "") == "getting time")
    check("dock: what's in the way", dockBlock(Double.NaN, 3.0, true, "speaker") == "no clock" && dockBlock(35.1, 3.0, true, "speaker") == "sync error above 5 ms" && dockBlock(0.2, 3.0, true, "speaker") == null && dockBlock(210.0, 300.0, false, "speaker") == "sync error above 5 ms" && dockBlock(0.2, 300.0, false, "headphones") == "headphones not measured")
    check("dock: header", dockHead(DockState.PLAYING, 165, 4, 124.2) == "NOW · BARS 166–167 · 4/4 · 124 BPM" && dockHead(DockState.READY, 164, 4, 124.0) == "LIVE · BAR 165 · 4/4 · 124 BPM" && dockHead(DockState.ENTERING, 165, 4, 124.0) == "ENTERING · BAR 166 · 124 BPM" && dockHead(DockState.READY, null, 4, 0.0) == "LIVE")
    check("dock: who sends it and how long", dockWait(3, false, 960_000, 1920) == "3 listeners · about 4 s" && dockWait(0, true, 960_000, 0) == "from the station" && dockWait(0, false, 960_000, 0) == "looking for someone who has it")
}

/** Brocast in Android's own player (BL-020): the state, its words, and when the picture may change. */
fun testPlayerFace() {
    fun check(what: String, ok: Boolean) = check(ok, what)
    fun st(clock: Boolean = true, bad: Boolean = false, music: Boolean = true, sat: Boolean = true, mode: ClockMode? = ClockMode.GPS, src: Source? = Source.GPS) = syncState(clock, bad, music, sat, mode, src)
    check("player: no clock comes before everything", st(clock = false, bad = true, sat = false) == SyncState.NOT_IN_SYNC)
    check("player: a failed clock check comes before Privacy mode", st(bad = true, sat = false) == SyncState.CLOCK_CHECK)
    check("player: satellites off is Privacy mode, also on internet time", st(sat = false, mode = ClockMode.NTP, src = Source.NTP) == SyncState.PRIVACY)
    check("player: holding, borrowed, internet, in sync", listOf(st(mode = ClockMode.HOLD), st(mode = ClockMode.PEER, src = Source.PEER), st(mode = ClockMode.NTP, src = Source.NTP), st()) == listOf(SyncState.HOLDING, SyncState.BORROWED, SyncState.INTERNET, SyncState.IN_SYNC))
    check("player: in sync is amber past 5 ms, Privacy mode never is", lookOf(SyncState.IN_SYNC, 5.1) == SyncLook.WARN && lookOf(SyncState.IN_SYNC, 4.9) == SyncLook.STATION && lookOf(SyncState.PRIVACY, 80.0) == SyncLook.NEUTRAL)
    check("player: album words", albumWords(SyncState.IN_SYNC, "±3.2 ms") == "In sync ±3.2 ms · GPS" && albumWords(SyncState.PRIVACY, "±6.2 ms") == "Privacy mode ±6.2 ms" && albumWords(SyncState.NOT_IN_SYNC, "±9.0 ms") == "Not in sync")
    check("player: names", playerWords("Tide", "Golden Hour", "Mara") == ("Tide" to "Mara · Golden Hour") && playerWords(null, "Golden Hour", "Mara") == ("Golden Hour" to "Mara") && playerWords(null, "", null) == ("Brocast Radio" to ""))
    val r = RedrawRule(); var n = 0
    fun at(s: Int, ms: Double, state: String = "a") { if (r.due(state, ms, s * 1000L)) n++ }
    for (s in 0..60) at(s, 3.0 + 0.01 * s); check("player: drawn once while the ± stays in its step", n == 1)
    for (s in 61..69) at(s, 6.0); check("player: a new step waits", n == 1)
    at(70, 4.0); for (s in 71..80) at(s, 6.0); check("player: and starts again when it goes back", n == 1)
    at(81, 6.0); check("player: redrawn once it has held for 10 s", n == 2)
    at(82, 6.0, "b"); at(83, 6.0, "b"); check("player: another state is drawn at once, and once", n == 3)
}

/** Brocast under a new app id (BL-252): what goes along, and the words. */
fun testMove() {
    println("Moving to another app id")
    val f = MovePlan.Root.FILES; fun go(p: String) = MovePlan.goes(f, p)
    check(listOf("identity.key", "own-station.key", "own-station.key.before", "identity.key.tmp", "mesh-identity.seed", "mesh-identity.tmp").none(::go), "no secret goes as a file")
    check(!go("mesh-store/CORESTORE") && !go("mesh-store/db/LOCK") && go("mesh-store/db/000012.sst") && go("mesh-store/db/CURRENT"), "the mesh store goes, without what ties it to its place")
    check(go("own-station/set-3.opus") && go("own-station/pic-3.jpg") && go("mesh-store.mine/0a/state.json") && go("mesh-store.station.json") && go("hold.bin"), "the station made here goes with its pictures")
    check(listOf("../databases/x", "a/../../x", "/etc/hosts", "a//b", "", "a/./b", "a\\b").none { p -> MovePlan.Root.entries.any { MovePlan.goes(it, p) } }, "nothing outside its own folders")
    check(MovePlan.goes(MovePlan.Root.PREFS, "proto.xml") && MovePlan.goes(MovePlan.Root.PREFS, "hold.xml") && !MovePlan.goes(MovePlan.Root.PREFS, "move.xml") && !MovePlan.goes(MovePlan.Root.PREFS, "proto.xml.bak"), "settings go, and not how far the move is")
    check(MovePlan.goes(MovePlan.Root.KEPT, "goosebumps.csv") && MovePlan.goes(MovePlan.Root.KEPT, "sessions/1/a.csv") && !MovePlan.goes(MovePlan.Root.KEPT, "run-1-status.csv"), "moments and saved tests go, logs stay")
    check(MovePlan.size(2_140_000_000L) == "2.1 GB" && MovePlan.size(61_400_000L) == "61 MB" && MovePlan.size(3) == "1 MB", "sizes")
    val pages = listOf(true, false).flatMap { s -> listOf(MovePlan.offer(s, 12, 2_100_000_000L), MovePlan.offer(s, 1, 5_000_000L), MovePlan.offer(s, 0, 0L), MovePlan.fresh(s)) } + MovePlan.UPDATE + MovePlan.NO_ANSWER + MovePlan.COPYING + MovePlan.PLACING + MovePlan.GOING +
        listOf(MovePlan.music(0, 0), MovePlan.music(3, 12), MovePlan.music(12, 12), MovePlan.gone(3, true), MovePlan.gone(0, true), MovePlan.gone(0, false)) + MovePlan.Cant.entries.flatMap { listOf(MovePlan.cant(it, 400_000_000L), MovePlan.cant(it, 400_000_000L, true)) }
    check(pages.all { it.happened.split(' ').size <= 6 && it.happened.length <= 28 }, "each says what happened in six words at most")
    val texts = pages.flatMap { listOfNotNull(it.happened, it.means, it.first, it.second, it.note) }
    check(texts.none { t -> Regex("(?i)\\b(mesh|keys?|error|app id|package|migrat\\w*|sync\\w*|prototype|beach ?sync)\\b").containsMatchIn(t) }, "in the listener's words")
    check(MovePlan.music(3, 12).means.startsWith("3 of 12 files") && MovePlan.music(12, 12).means.startsWith("All 12 files"), "how far the music is")
    check(MovePlan.gone(3, true).second == null && MovePlan.gone(0, true).second == "Remove this one", "the old one isn't to be removed while it still has music")
}

/** Stations a listener has hidden (question 18). */
fun testHide() {
    println("Hidden stations")
    fun k(n: Int) = "%064x".format(n)
    var all = HidePlan.hide(emptyList(), k(1), "Pier Nine"); all = HidePlan.hide(all, k(2).uppercase(), "Rude Name"); all = HidePlan.hide(all, k(1), "Pier Ten")
    check(all.map { it.name } == listOf("Pier Ten", "Rude Name") && all[1].key == k(2), "each once, the latest first, by its latest name")
    val back = HidePlan.read(HidePlan.write(HidePlan.hide(all, k(3), "Two\nLines  and spaces")))
    check(back.map { it.key to it.name } == listOf(k(3) to "Two Lines  and spaces", k(1) to "Pier Ten", k(2) to "Rude Name"), "kept and read again as it was")
    check(HidePlan.read(null).isEmpty() && HidePlan.read("nonsense\n\n${k(4)}\n${"z".repeat(64)} x").map { it.key to it.name } == listOf(k(4) to ""), "a spoiled line is left out")
    check(HidePlan.show(all, k(2)).map { it.name } == listOf("Pier Ten") && HidePlan.show(all, k(9)).size == 2, "and brought back one by one")
    check((1..600).fold(emptyList<HidePlan.Hidden>()) { l, i -> HidePlan.hide(l, k(i), "S$i") }.let { it.size == HidePlan.MOST && it.first().name == "S600" }, "not without end")
    check(HidePlan.count(1) == "1 hidden station" && HidePlan.count(4) == "4 hidden stations", "counted in words")
}

/** Brocast on a car's screen (question 44): its list, a spoken request, and who may ask. */
fun testCar() {
    println("In the car")
    fun k(c: Char) = c.toString().repeat(64)
    val sunrise = CarPlan.Station(k('a'), "Sunrise Radio", "today"); val pier = CarPlan.Station(k('b'), "Pier Nine", "yesterday"); val classical = CarPlan.Station(k('c'), "Classical Pier", "12 Nov"); val the = CarPlan.Station(k('d'), "The Radio", "today")
    val all = listOf(sunrise, pier, classical, the)
    val l = CarPlan.lines(k('b'), all, "Pier Nine", "Golden Hour" to "Mara")
    check(l.map { it.title } == listOf("Pier Nine", "Sunrise Radio", "Classical Pier", "The Radio") && l[0].under == "Golden Hour · Mara" && l[1].under == "Last heard today", "the station in use comes first, with what's on, and only once")
    check(CarPlan.lines(k('b'), all, "Pier Nine", null)[0].under == "Play" && CarPlan.lines(k('b'), all, "Pier Nine", "" to "")[0].under == "Play" && CarPlan.lines(k('b'), all, "Pier Nine", "Golden Hour" to "")[0].under == "Golden Hour", "and says nothing it doesn't know")
    check(CarPlan.lines("", all, "", null).isEmpty(), "no station, no list")
    check(CarPlan.lines(k('e'), (0..40).map { CarPlan.Station("%064x".format(it), "S$it", "today") }, "Here", null).size == CarPlan.MOST, "a short list only")
    check(l.all { CarPlan.keyOf(it.id) != null } && CarPlan.keyOf(l[0].id) == k('b') && listOf(null, "", "stations", k('b'), "station/", "station/abc", "station/" + "G".repeat(64), "station/station/" + k('b')).all { CarPlan.keyOf(it) == null }, "a line's name gives its station back, and nothing else does")
    fun asked(q: String?) = CarPlan.asked(q, all)?.name
    check(listOf(null, "", "Brocast", "some music", "play some music on Brocast", "Radiohead").all { asked(it) == null }, "a request that names no station means the one in use")
    check(asked("Sunrise Radio") == "Sunrise Radio" && asked("play sunrise") == "Sunrise Radio" && asked("play Pier Nine on Brocast please") == "Pier Nine" && asked("pier") == "Pier Nine" && asked("the classical station") == "Classical Pier", "a station is found by its name, or part of it")
    val auto = "com.google.android.projection.gearhead"; val good = "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf"
    check(CarPlan.allowed(auto, false, false, listOf(good)) && !CarPlan.allowed(auto, false, false, emptyList()) && !CarPlan.allowed(auto, false, false, listOf("00" + good.drop(2))) && !CarPlan.allowed("com.example.nosy", false, false, listOf(good)), "Android Auto may read the list, an app with only its name or only its signature may not")
    check(CarPlan.allowed("x", true, false, emptyList()) && CarPlan.allowed("com.android.systemui", false, true, emptyList()), "Brocast itself and Android may")
    check(CarPlan.waiting(false, false) == "Getting the music" && CarPlan.waiting(false, true) == "Finding the exact time" && CarPlan.waiting(true, true) == null, "what it waits for, until there's a set to name")
    check(CarPlan.heart(0, 500) == "Send love" && CarPlan.heart(1000, 1000) == "Sent" && CarPlan.heart(1000, 3999) == "Sent" && CarPlan.heart(1000, 4000) == "Send love", "the heart says Sent for as long as another would be refused")
    val said = CarPlan.Cant.entries.map { it.say } + CarPlan.DELAY + listOf(CarPlan.waiting(false, false)!!, CarPlan.waiting(false, true)!!)
    check(said.none { Regex("\\b(mesh|key|error|NTP|sync)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) } && said.all { it.length <= 90 }, "short, plain words, and no claim to be in step")
}

/** Run a test (hand-off 79): what each test waits for, its verdict, the checks before it, and what is saved. */
fun testRunATest() {
    fun check(what: String, ok: Boolean, got: Any? = null) = check(ok, if (ok || got == null) what else "$what (got $got)")
    fun clock(upTo: Double, r: (Double) -> TestReading) = ClockTrustJudge().also { j -> var s = 0.0; while (j.verdict == null && s <= upTo) { j.update(r(s)); s += 0.25 } }
    // Internet time at 2 s to ±14 ms, satellites at 48 s, closing in on 3 ms by 112 s.
    val good = clock(400.0) { s -> TestReading(s, s >= 2, if (s < 48) 14.0 else if (s < 112) 6.1 else 3.2, if (s < 48) Source.NTP else Source.GPS, s >= 2, 14.0, s >= 48, 9, 4, if (s >= 48) 0.4 else Double.NaN) }
    check("clock trust: passes, 30 s after the error went under 5 ms", good.verdict == TestVerdict.PASS && good.line == "Trusted clock from GPS at 1:52", good.line)
    check("clock trust: figures", good.figures.map { it.value } == listOf("1:52", "GPS", "±3.2 ms", "+0.4 ms"), good.figures.map { it.value })
    check("clock trust: every step done", good.steps.all { it.state == TestStep.State.DONE } && good.steps.map { it.value } == listOf("0:02", "0:48", "1:52", "30 s"), good.steps.map { it.value })
    val broken = clock(400.0) { s -> TestReading(s, true, if (s in 20.0..30.0) 7.0 else 2.0, Source.GPS, gps = true, seen = 9, used = 5) }
    check("clock trust: a break starts the 30 s again", broken.line == "Trusted clock from GPS at 0:30", broken.line)
    val late = clock(400.0) { s -> TestReading(s, true, if (s < 290) 9.0 else 2.0, Source.GPS, gps = true) }
    check("clock trust: trusted just before the end still passes", late.verdict == TestVerdict.PASS && late.line.endsWith("still settling at the end"), late.line)
    val inside = clock(400.0) { s -> TestReading(s, s > 1, 14.0, Source.NTP, s > 1, 14.0) }
    check("clock trust: fails with the best it had", inside.verdict == TestVerdict.FAIL && inside.line == "No trusted clock in 5 min. The best was ±14 ms, from internet time; no time from satellites", inside.line)
    val nothing = clock(400.0) { TestReading(it) }
    check("clock trust: nothing at all fails, and was said early", nothing.verdict == TestVerdict.FAIL && nothing.early != null && nothing.line.startsWith("Nothing set the clock"), nothing.line)
    check("clock trust: no early word when satellites are in view", clock(60.0) { TestReading(it, seen = 3) }.early == null)

    fun listen(r: (Double) -> TestReading) = FirstListenJudge().also { j -> var s = 0.0; while (j.verdict == null && s < 200) { j.update(r(s)); s += 0.25 } }
    val fine = listen { s -> TestReading(s, true, 1.0, Source.GPS, music = s > 3, aheadS = 60, heardS = if (s > 6) 6.2 else Double.NaN, breaks = if (s < 6) (s * 1000).toLong() else 6000, bytes = 1_400_000) }
    check("first listen: silence before the first sound isn't a gap", fine.verdict == TestVerdict.PASS && fine.line == "First sound after 6.2 s, no gaps", fine.line)
    check("first listen: figures", fine.figures.map { it.value } == listOf("6.2 s", "0", "1.4 MB", "60 s"), fine.figures.map { it.value })
    val gappy = listen { s -> TestReading(s, true, 1.0, Source.GPS, music = true, heardS = if (s > 2) 2.0 else Double.NaN, breaks = if (s < 30) 0 else if (s < 40) 480 else 960) }
    check("first listen: two breaks are two gaps", gappy.verdict == TestVerdict.FAIL && gappy.line == "First sound after 2.0 s, 2 gaps in a minute", gappy.line)
    val slow = listen { s -> TestReading(s, true, 1.0, Source.GPS, music = true, heardS = if (s > 22) 22.0 else Double.NaN) }
    check("first listen: over 15 s fails", slow.verdict == TestVerdict.FAIL && "over the 15 s target" in slow.line, slow.line)
    val mute = listen { s -> TestReading(s, true, 1.0, Source.GPS) }
    check("first listen: gives up after a minute and says why", mute.verdict == TestVerdict.FAIL && mute.line == "No sound in a minute: there's no music ready on this phone" && mute.early != null, mute.line)

    fun facts(on: Boolean = true, fine: Boolean = true, sat: Boolean = true, vol: Int = 40, net: String? = "Wi-Fi", playing: Boolean = false, sets: Int = 3, free: Long = 5000) =
        PhoneFacts(on, fine, true, sat, false, false, true, vol, 14.0, free, net, playing, sets, "the phone's speaker")
    fun red(k: TestKind, f: PhoneFacts) = checksFor(k, f).filter { it.light == Light.STOP }.map { it.label }
    check("before: all well has nothing red", red(TestKind.CLOCK_TRUST, facts()).isEmpty() && red(TestKind.FIRST_LISTEN, facts()).isEmpty())
    check("before: every red row but storage and network has a fix", listOf(facts(on = false), facts(fine = false), facts(sat = false), facts(vol = 0), facts(playing = true)).flatMap { f -> TestKind.entries.take(2).flatMap { checksFor(it, f) } }.none { it.light == Light.STOP && it.fix == null })
    check("before: clock trust minds satellites, not the volume", red(TestKind.CLOCK_TRUST, facts(sat = false, vol = 0)) == listOf("Satellites"))
    check("before: first listen minds the volume, not satellites", red(TestKind.FIRST_LISTEN, facts(sat = false, on = false, vol = 0)) == listOf("Media volume"))
    check("before: no network is fine with music on the phone", red(TestKind.FIRST_LISTEN, facts(net = null)).isEmpty() && red(TestKind.FIRST_LISTEN, facts(net = null, sets = 0)) == listOf("Network"))
    check("before: playing music can't be started past", checksFor(TestKind.CLOCK_TRUST, facts(playing = true)).any { it.hard && it.light == Light.STOP })
    check("before: started anyway says why", startedAnyway(checksFor(TestKind.CLOCK_TRUST, facts(on = false, sat = false))) == "location was off, satellites were off at start (Started anyway)" && startedAnyway(checksFor(TestKind.CLOCK_TRUST, facts())) == null)

    check("conditions read as one line", conditions(mapOf("where" to "By a window", "sky" to "Partly", "network" to "Wi-Fi", "phone" to "On a table"), listOf("late start")) == "By a window · partly blocked sky · Wi-Fi · on a table · late start")
    val r = TestRecord("20261205-234600-clock_trust", "clock_trust", 1L, 142.0, TestVerdict.PASS, "Say \"hi\"\n\\", figures = listOf("1:52" to "to a trusted clock"), note = "tab\there")
    check("saved: quotes, new lines and tabs are escaped", "\"line\":\"Say \\\"hi\\\"\\n\\\\\"" in r.json() && "tab\\u0009here" in r.json(), r.json())
    check("saved: what isn't known is null", "\"rating\":null" in r.json() && TestRecord.json(Double.NaN) == "null")
    check("saved: the summary has the verdict and the folder", r.summary("Sat 5 Dec 23:46").let { it.startsWith("CLOCK TRUST · Sat 5 Dec 23:46") && "PASS" in it && "sessions/20261205-234600-clock_trust/" in it })
    check("saved: the oldest go first, never the newest", testsToDrop(listOf("a" to 8L, "b" to 8L, "c" to 8L), 16) == listOf("a") && testsToDrop(listOf("a" to 8L, "b" to 80L), 16) == listOf("a") && testsToDrop(listOf("a" to 8L), 16).isEmpty())
}

fun testGooseLog() {
    // The label first here: the conditions are long.
    fun check(what: String, ok: Boolean, got: String = "") = check(ok, if (ok || got.isEmpty()) what else "$what (got $got)")
    // A set of 64 beats at 120 bpm: an intro of 4 bars, then a drop; the second track starts at beat 32. The first bar has 3 beats.
    val n = 64
    val bars = IntArray(n) { if (it < 3) 0 else (it + 1) / 4 }
    val inBar = IntArray(n) { if (it < 3) it else (it + 1) % 4 }
    val head = """{"beats":$n,"bpm":120.0,"events":[{"bar":4,"beat":15,"kind":"drop"}],"fields":[{"bytes":${n * 8},"comps":1,"name":"t","offset":0,"type":"f64"},""" +
        """{"bytes":${n * 4},"comps":1,"name":"bar","offset":${n * 8},"type":"i32"},{"bytes":$n,"comps":1,"name":"beatInBar","offset":${n * 12},"type":"u8"}],""" +
        """"sections":[{"bar":0,"bars":4,"beat":0,"kind":"intro"},{"bar":4,"bars":12,"beat":15,"kind":"drop"}],"tracks":[0, 32]}"""
    val h = head.toByteArray()
    val b = java.nio.ByteBuffer.allocate(12 + h.size + n * 13).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    b.put("BVIZ".toByteArray()).putInt(1).putInt(h.size).put(h)
    for (i in 0 until n) b.putDouble(10.0 + i * 0.5)
    for (v in bars) b.putInt(v)
    for (v in inBar) b.put(v.toByte())
    val m = VizMap.parse(b.array())
    check("goose: a .viz file is read", m != null)
    check("goose: anything else isn't", VizMap.parse(ByteArray(40)) == null && VizMap.parse(b.array().copyOf(60)) == null)
    if (m != null) {
        val drop = m.at(17_500)                                            // beat 15, the drop's first
        check("goose: the drop's first bar", drop.barBeat == "4.1" && drop.section == "drop" && drop.barsIn == 0 && drop.track == 1, "${drop.barBeat} ${drop.section} ${drop.barsIn}")
        val later = m.at(10_000 + 32 * 500 + 200)
        check("goose: bars in, and the next track", later.barBeat == "8.2" && later.barsIn == 4 && later.track == 2, "${later.barBeat} ${later.barsIn} ${later.track}")
        check("goose: before the first beat is the first beat", m.at(0).barBeat == "0.1" && m.at(0).section == "intro")
        check("goose: 8 bars back is 32 beats", m.shift(10_000 + 40 * 500 + 120, -32) == 10_000L + 8 * 500 + 120, "${m.shift(10_000 + 40 * 500 + 120, -32)}")
        check("goose: kept inside the set", m.shift(12_000, -32) == 10_000L && m.shift(40_000, 32) == 10_000L + 63 * 500)
        check("goose: words", momentWords(drop) == "First bar of the drop" && momentWords(later) == "Four bars into the drop" && momentWords(null) == "" &&
            momentWords(SetPlace("9.1", "groove", 1, 1)) == "One bar into the groove" && momentWords(SetPlace("40.1", "groove", 31, 1)) == "31 bars into the groove")
    }
    check("goose: time in the set", setClock(317_900) == "5:17" && setClock(3_917_000) == "1:05:17" && setClock(0) == "0:00")

    val row = GooseRow("tap", 1_767_000_000_123, 1_767_000_000_100_000_000, "7f74", 317_000, -1, SetPlace("324.2", "breakdown", 4, 3), "Drift", true, """{"fx":{"pulse":true}}""", """[[-6.2,"scene","Club"]]""",
        "3.4", "high", "412x915", "speaker", "0.4", "1.0")
    val back = GooseRow.parse(row.csv())
    check("goose: a row comes back whole", back != null && back.csv() == row.csv() && back.cfg == row.cfg && back.cfg10s == row.cfg10s && back.place?.barsIn == 4 && back.auto && back.toMs == -1L, row.csv())
    check("goose: as many cells as the header", row.csv().let { GooseRow.parse(it) } != null && GooseRow.HEADER.split(',').size == 20)
    check("goose: a row is one line", '\n' !in GooseRow("seen", 1, 2, "7f74", 3, 4, cfg = "a\nb").csv())
    check("goose: the header, half a row and an unsafe set aren't rows", GooseRow.parse(GooseRow.HEADER) == null && GooseRow.parse(row.csv().take(60)) == null && GooseRow.parse(row.csv().replace("7f74", "../x")) == null)

    val lines = listOf(GooseRow.HEADER) + (1..100).map { "row $it ".padEnd(99, '.') }
    check("goose: under the cap nothing goes", gooseTrim(lines, 20_000) === lines)
    val cut = gooseTrim(lines, 5_000)
    check("goose: over it, the oldest go and the header stays", cut[0] == GooseRow.HEADER && cut.last() == lines.last() && cut.size < 50 && cut.sumOf { it.length + 1 } <= 4_500, "${cut.size}")

    val s = 1_000_000_000L
    val run = SeenRun()
    check("goose: a stretch opens with the button", run.step(true, "a", 5_000, 0) == null && run.open && run.opened == 1)
    run.step(true, "a", 6_000, s)
    val off = run.step(false, "a", 6_400, s + 400_000_000)
    check("goose: and ends when it goes", off?.setId == "a" && off.fromMs == 5_000L && off.toMs == 6_400L && !run.open)
    run.step(true, "a", 60_000, 60 * s); run.step(true, "a", 62_000, 62 * s)
    val next = run.step(true, "b", 0, 63 * s)
    check("goose: a new set ends one and opens the next", next?.setId == "a" && next.toMs == 62_000L && run.open && run.opened == 3)
    run.step(true, "b", 2_000, 65 * s)
    check("goose: a jump in the music does too", run.step(true, "b", 300_000, 66 * s)?.toMs == 2_000L && run.opened == 4)
    check("goose: less than a second isn't kept", run.step(false, "b", 300_500, 66 * s + 500_000_000) == null)
    run.step(true, "b", 400_000, 100 * s); run.step(true, "b", 402_000, 102 * s)
    check("goose: between sets it ends where it was", run.step(true, null, 0, 103 * s)?.toMs == 402_000L && !run.open)
}

fun testMeshFace() {
    println("The compact Mesh card")
    val kinds = Regex("KINDS = \\[(.*?)]").find(java.io.File("pears/engine/cost.js").readText())!!.groupValues[1].split(",").map { it.trim().trim('\'') }
    check(kinds.sorted() == CameFrom.entries.flatMap { it.kinds.toList() }.sorted(), "each of the engine's kinds is in one of the four words")
    fun words(web: Long, vararg k: Pair<String, Long>) = cameWords(cameFrom(mapOf(*k), web))
    check(words(0) == null && words(0, "local" to 5L, "hairpin" to 1L, "station" to 5L) == "Most of your music came from this Wi-Fi.", "most is more than half")
    check(words(0, "station" to 4L, "billed" to 2L) == "All of your music came from the station." && words(9, "station" to 5L) == "Most of your music came from Blossom servers.", "all of it, and the web counted in")
    check(words(0, "local" to 4L, "relayed" to 5L, "station" to 3L) == "Your music came from several places, the most from other listeners." && cameFrom(emptyMap(), 0).size == 4, "no half, and four rows until the web sent something")
    fun p(k: String, path: String?, i: Int = 0, o: Int = 0, st: Boolean = false, rtt: Int? = 50) = MapPeer(k, st, path, i, o, null, rtt, null)
    val five = listOf(p("a", "lan", 9600, rtt = 5), p("b", "direct", 0, 2400), p("c", "punched", 4800, 0), p("d", "relayed", rtt = 200), p("e", "direct", 0, 2400))
    // The board's first card.
    check(rateWords(five.sumOf { it.inKbps }, five.sumOf { it.outKbps }) == "↓ 1.8  ↑ 0.6 MB/s" && peerWords(five) == ("5 peers" to "3 direct · 1 punched · 1 relay"), "rate, peers and paths as drawn")
    check(rateWords(130, 0) == "↓ 16  ↑ 0 kB/s" && rateWords(3, 0) == "↓ 1  ↑ 0 kB/s" && rateWords(0, 0) == "↓ 0  ↑ 0" && rateWords(800, 40) == "↓ 0.1  ↑ 0.0 MB/s", "slow ones in kB/s, and a trickle isn't nothing")
    val place = { c: String -> if (c == "DE") "Germany" else null }
    val finch = Server(Server.Kind.LISTENER, "a", "Opal Jackfruit Finch", "DE", "direct")
    check(serverWords(finch, place) == ("Opal Jackfruit Finch" to "this block, from Germany"), "who sent this block, and from where")
    check(serverWords(Server(Server.Kind.LISTENER, "a", "Opal Jackfruit Finch", "DE", "relayed"), place).second == "this block, via relay" && serverWords(Server(Server.Kind.STATION, "s", path = "direct"), place) == ("The station" to "this block, direct") &&
        serverWords(Server(Server.Kind.LISTENER, "x", null, "ZZ", null), place) == ("A listener" to "this block, from a listener"), "through a relay, from the station, and from who knows whom")
    check(peerWords(listOf(p("s", "direct", st = true), p("b", "lan"), p("c", "punched"))) == ("3 peers" to "including the station") && peerWords(listOf(p("s", "direct", st = true))) == ("1 peer" to "the station") &&
        peerWords(listOf(p("a", "relayed"), p("b", "relayed"))).second == "both through a relay" && peerWords(listOf(p("a", null))).second == "connecting", "with the station, all relayed, and not yet known")
    // News, by what matters most.
    val now = 1_000_000_000L; val clock = { ms: Long -> "t" + (ms - now) / 1000 }
    fun news(l: List<MapPeer> = five, air: StationAir? = null, off: Long? = null, end: Long? = null, re: String? = null) = meshNews(l, air, off, end, re, now, clock)
    check(news(off = now - 60_000, end = now + 90_000, re = "3 ms")!!.let { it.text == "Station offline since t-60 · its order runs to t90" && it.amber }, "the station gone comes first")
    check(news(off = now - 60_000, air = StationAir(OnAir.HEARD, 50)) == null && news(air = StationAir(OnAir.QUIET, 300)) == null, "a station that listeners still hear is not gone")
    check(news(air = StationAir(OnAir.AWAY, 600), end = now - 5)!!.text == "Station offline since t-600 · its last order repeats" && news(air = StationAir(OnAir.OFF, 60, backAtMs = now + 5000))!!.text == "Station off for now · back about t5", "since its last heartbeat; or for as long as it said")
    check(news(listOf(p("a", "relayed")), re = "3 ms")!!.kind == MeshNews.Kind.RELAY && news(re = "3 ms")!!.let { it.kind == MeshNews.Kind.REALIGN && !it.amber } && news(emptyList())!!.kind == MeshNews.Kind.ALONE && news() == null, "then relay only, then realigning, then alone, then nothing")
    // The map.
    for (n in 1..MAP_PEERS) {
        val at = mapPlaces(n)
        val near = at.zipWithNext { a, b -> hypot((a.first - b.first).toDouble(), (a.second - b.second).toDouble()) }.minOrNull() ?: 99.0
        val even = at.indices.all { i -> abs(at[i].second + at[n - 1 - i].second) < 1.1 && abs(at[i].first - at[n - 1 - i].first) < 1.1 }
        check(at.size == n && near > 23 && even && at.all { 34 + it.first + 11.5 <= 150 && abs(it.second) + 11 <= 56.5 }, "$n on the arc: none touch (nearest ${"%.0f".format(near)} dp), and all fit")
    }
    val o = MapOrder(); val many = (0 until 9).map { p("k$it", "direct", rtt = 90 - it * 10) }
    check(o.shown(many, null).map { it.key } == listOf("k8", "k7", "k6", "k5", "k4", "k3"), "the six nearest")
    check(o.shown(many.map { p(it.key, "direct", rtt = 100 - it.rttMs!!) }, null).first().key == "k8", "they keep their places when round trips change")
    check(o.shown(many, "k0").map { it.key } == listOf("k8", "k7", "k6", "k5", "k4", "k0") && o.shown(many, "gone").size == 6, "whoever sends this block is always there")
    check(o.shown(many.take(2) + p("n", "lan", rtt = 1), null).map { it.key } == listOf("n", "k1", "k0"), "somebody new or gone sorts them again")
    check(blocksOn(0) == 0 && blocksOn(20) == 1 && blocksOn(9000) == 2, "at most two blocks on a line")
    check(meshFoot(38_400_000, 30) == ("Passed on 38 MB today" to "30 reactions") && meshFoot(500, 0) == (null to null), "the foot, when there's something to say")
    check(aloneWords(true, 1, true).map { it.second } == listOf("listening from this phone's library", "on the station's topic for 1 min", "nothing to pass on") && aloneWords(false, 0, false)[1].first == "Looking", "alone")
    check(meshTalk("FROM LISTENERS", five, serverWords(finch, place), news(off = now, end = null)) ==
        "Mesh. From listeners. 5 peers, 3 direct, 1 punched, 1 relay. Receiving 1.8 megabytes a second. Opal Jackfruit Finch, this block, from Germany. Station offline since t0.", "said aloud")
}

fun testSourcePlan() {
    println("Home's time sources")
    fun f(mode: ClockMode?, chosen: Source?, gps: Double? = null, ntp: Double? = null, peer: Double? = null, rival: Source? = null, rivalS: Double = 0.0, lost: Source? = null, on: Boolean = true, veto: Boolean = false, gpsLive: Boolean = gps != null,
          used: Int = 0, seen: Int = 0, lastFix: Double? = null, net: Boolean = true, ntpLive: Boolean = ntp != null, mesh: Boolean = true, near: List<String> = emptyList(), age: Double = 0.0, apart: Double? = null) =
        sourceTiles(SourceFacts(mode, chosen, gps, ntp, peer, rival, rivalS, lost, on, veto, gpsLive, used, seen, lastFix, net, ntpLive, 54, 36, 31.0, apart, mesh, "Amber Fig Heron", near, age))
    fun words(t: List<SourceTile>) = t.map { it.word }
    val I = SourceWord.IN_CHARGE; val R = SourceWord.READY; val S = SourceWord.SEARCHING; val O = SourceWord.OFF; val T = SourceWord.TAKING_OVER
    var t = f(ClockMode.GPS, Source.GPS, gps = 0.9e6, ntp = 24e6, used = 4, seen = 9, near = listOf("Amber Fig Heron"), apart = 0.4e6)
    check(words(t) == listOf(I, R, R, R) && t[0].detail == "4 of 9 in use · 3D fix" && t[1].detail.startsWith("agrees") && t[2].detail == "Amber Fig Heron · spare" && t[2].errNs == null, "1: satellites in charge")
    t = f(ClockMode.NTP, Source.NTP, gps = 0.9e6, ntp = 24e6, rival = Source.GPS, rivalS = 4.2, used = 4, seen = 9)
    check(words(t) == listOf(T, I, S, R) && t[0].second == "taking over in 6 s" && t[1].detail == "36 places · quickest 31 ms", "2: satellites taking over")
    check(f(ClockMode.NTP, Source.NTP, gps = 1.0, ntp = 2.0, rival = Source.GPS, rivalS = 0.0)[0].second == "taking over in 10 s" && f(ClockMode.NTP, Source.NTP, gps = 1.0, ntp = 2.0, rival = Source.GPS, rivalS = 10.4)[0].second == "taking over in 1 s", "the countdown stays between 10 and 1")
    t = f(ClockMode.NTP, Source.NTP, gps = 21e6, ntp = 24e6, lost = Source.GPS, used = 3, seen = 7)
    check(words(t)[0] == R && t[0].detail == "3 of 7 in use · 2D fix" && t[0].second == "lead lost · starts again", "3: lead lost")
    t = f(ClockMode.HOLD, Source.GPS, gps = 2.1e6, gpsLive = false, net = false, lastFix = 725.0, age = 725.0)
    check(words(t) == listOf(S, O, S, I) && t[0].detail == "0 in use · last fix 12 min ago" && t[3].detail == "from satellites · 12 min" && t[3].errNs == 2.1e6, "4: holding, offline")
    t = f(ClockMode.PEER, Source.PEER, peer = 3.1e6, net = false, used = 0, seen = 3)
    check(words(t) == listOf(S, O, I, R) && t[0].detail == "3 seen · none strong enough" && t[0].second == "a window helps" && t[2].detail == "from Amber Fig Heron", "5: nearby in charge")
    t = f(null, null)
    check(words(t) == listOf(S, S, S, O) && t[1].detail == "asking 54 places" && t[3].detail == "nothing to hold yet", "6: no time yet")
    check(f(ClockMode.NTP, Source.NTP, ntp = 5e6, on = false)[0].word == O && f(ClockMode.NTP, Source.NTP, gps = 1e6, ntp = 5e6, veto = true)[0].let { it.word == O && it.second!!.startsWith("disagrees") }, "off, and left out by the clock check")
    check(f(ClockMode.HOLD, Source.NTP, ntp = 5e6, ntpLive = false)[1].let { it.word == S && it.detail == "no answer lately" } && f(ClockMode.GPS, Source.GPS, gps = 9e6, ntp = 5e6, rival = Source.NTP, rivalS = 5.0)[1].detail == "in 5 s · 20 % better", "internet silent, and internet taking over")
    check(f(ClockMode.PEER, Source.PEER, peer = 3e6, near = listOf("a", "b"))[2].word == I && f(null, null, near = listOf("a", "b"))[2].detail == "asking 2 phones" && f(null, null, mesh = false)[2].word == O, "nearby is never spare without a fit of our own")
    check(sourceTalk(f(ClockMode.GPS, Source.GPS, gps = 0.9e6, used = 4, seen = 9)[0]) == "Satellites, in charge, plus or minus 900 microseconds, 4 of 9 in use, 3D fix. Opens Satellites.", "said aloud")
    // The getter only reports what reselect() is already doing.
    FlowTime.reset(Policy.AUTO)
    FlowTime.ntp = ClockFit(0L, 0L, 0.0, 20e6, 0.0); FlowTime.reselect(1L)
    check(FlowTime.chosen == Source.NTP && FlowTime.challenger == null, "no challenger alone")
    FlowTime.gps = ClockFit(0L, 0L, 0.0, 1e6, 0.0); FlowTime.reselect(1_000_000_000L)
    check(FlowTime.challenger == Source.GPS && FlowTime.challengerSince == 1_000_000_000L && FlowTime.chosen == Source.NTP, "a better source is the challenger from its first tick")
    FlowTime.gps = ClockFit(0L, 0L, 0.0, 17e6, 0.0); FlowTime.reselect(5_000_000_000L)
    check(FlowTime.challenger == null, "one tick without the 20 % resets it")
    FlowTime.gps = ClockFit(0L, 0L, 0.0, 1e6, 0.0); FlowTime.reselect(6_000_000_000L); FlowTime.reselect(16_000_000_000L)
    check(FlowTime.chosen == Source.GPS && FlowTime.challenger == null, "and after 10 s it's in charge")
    FlowTime.reset(Policy.AUTO)
}

fun testAdjudication() {
    println("Flowtime adjudication")
    val now = 100_000_000_000_000L; val MIN = 60_000_000_000L
    fun fit(errMs: Double, ppm: Double = 5.0, off: Long = 0L) = ClockFit(now, off, 0.0, errMs * 1e6, ppm * 1e-6)
    fun w(f: ClockFit?, live: Boolean = f != null, age: Long = 0L) = Witness(f, live, now - age)
    fun b(chosen: Source?, mode: ClockMode?, gps: Witness = w(null), ntp: Witness = w(null), peer: Witness = w(null), veto: Boolean = false, rival: Source? = null, rivalS: Double = 0.0, policy: Policy = Policy.AUTO,
          on: Boolean = true, net: Boolean = true, near: List<String> = emptyList()) =
        Bench(now, policy, chosen, mode, gps, ntp, peer, veto, rival, if (rival == null) 0L else now - (rivalS * 1e9).toLong(), on, net, true, if (chosen == Source.PEER) "Amber Fig Heron" else null, near, 36)
    val sat = w(fit(0.9)); val net = w(fit(6.0), age = 3 * MIN)
    val day = b(Source.GPS, ClockMode.GPS, sat, net, near = listOf("Amber Fig Heron"))
    var c = court(day)
    check(c.title == "Satellites" && c.under == "set the time, to within ±0.9 ms" && c.rows.map { it.state } == listOf("heard now", "3 min ago", "spare · Amber Fig Heron") && c.ahead && !c.whatIf, "satellites lead")
    check(c.rows[0].lead && c.rows[0].ticks && !c.rows[0].amber && c.rows.all { it.answering } && c.rows[2].errNs == null && c.scaleNs in 6.59e6..6.61e6, "the longest line is just under the tile's width")
    c = court(b(Source.NTP, ClockMode.NTP, w(fit(1.2)), net, rival = Source.GPS, rivalS = 6.2))
    check(c.title == "Internet" && c.under == "Satellites take over in 4 s" && c.why.startsWith("Satellites just answered") && c.rows[0].state == "a fifth shorter" && abs(c.rows[0].fill - 0.62f) < 1e-3 && c.rows[1].amber && !c.ahead, "satellites taking over")
    check(court(b(Source.GPS, ClockMode.GPS, w(fit(8.0)), net, rival = Source.NTP, rivalS = 0.0)).let { it.under == "Internet takes over in 10 s" && it.why.startsWith("The internet’s line is a fifth") }, "internet taking over")
    c = court(b(Source.NTP, ClockMode.NTP, w(fit(3.0, off = 61_000_000L)), w(fit(6.0)), veto = true))
    check(c.title == "Internet" && c.under == "Satellites disagree, so they sit out" && "36 places" in c.why && c.rows[0].state == "61 ms away" && c.rows[0].offNs == 61e6 && c.rows[0].amber && !c.rows[1].ticks && !c.ahead, "they disagree")
    check((c.rows[0].offNs + c.rows[0].errNs!!) / c.scaleNs < 0.93, "and the odd one's line still fits")
    c = court(b(Source.PEER, ClockMode.PEER, peer = w(fit(31.0)), net = false))
    check(c.title == "Amber Fig Heron" && c.under == "lends its time, to within ±31 ms" && c.rows.map { it.state } == listOf("searching", "no network", "heard now") && c.rows[2].lead && !c.ahead, "a borrowed time")
    c = court(b(Source.GPS, ClockMode.HOLD, w(fit(4.5), false, 12 * MIN), net = false))
    check(c.title == "Satellites" && c.under == "from memory, to within ±4.5 ms" && c.rows[0].state == "12 min ago" && !c.rows[0].answering && c.rows[0].lead && c.why.startsWith("Nothing is answering") && c.ahead, "from memory")
    check(court(b(Source.GPS, ClockMode.HOLD, w(fit(4.5), false, 12 * MIN), net)).why.startsWith("Satellites are quiet"), "from memory, while the internet still answers")
    c = court(b(null, null))
    check(c.title == "Nobody yet" && c.under == "The music waits for the time." && c.rows.none { it.lead || it.errNs != null } && !c.ahead, "no source")
    check(court(b(Source.GPS, ClockMode.GPS, sat, net, policy = Policy.GPS_ONLY)).let { it.under == "the only one asked, by your choice" && it.rows[1].errNs == null && it.rows[1].state == "not asked" }, "one source only")
    check(court(b(null, null, on = false)).rows[0].state == "off", "satellites off")

    // Looking ahead: ±0.9 ms growing at 5 ppm is a fifth longer than ±6 ms at 6 / 0.8 = 7.5 ms, after 22 min.
    val q = setOf(Source.GPS)
    c = court(day, q)
    check(c.whatIf && c.title == "Satellites" && c.under == "would still lead, ±0.9 ms" && c.rows[0].state == "silenced" && !c.rows[0].answering && "internet would take over after 22 min" in c.why, "satellites silenced: ${c.why}")
    c = court(day, q, 10 * MIN)
    check(c.title == "Satellites" && c.under == "would still lead after 10 min, ±3.9 ms" && c.rows[0].state == "quiet for 10 min", "ten minutes on")
    c = court(day, q, 23 * MIN)
    check(c.title == "Internet" && c.under == "would set the time after 22 min, ±6.0 ms" && c.rows[1].lead && c.rows[1].amber && c.rows[0].state == "quiet for 23 min" && c.why.startsWith("The satellites’ line grew"), "after it has changed")
    check(court(day, setOf(Source.NTP), 60 * MIN).let { it.title == "Satellites" && it.why.startsWith("Satellites don’t need") } && court(day, setOf(Source.PEER)).why.startsWith("Nearby phones are only asked"), "silencing what isn't in charge")
    c = court(day, setOf(Source.GPS, Source.NTP), 60 * MIN)
    check(c.title == "Satellites" && c.why.endsWith("Both lines grow at the same pace.") && c.rows.take(2).none { it.answering }, "both silent")
    check(court(b(Source.GPS, ClockMode.GPS, sat, w(fit(6.0, 12.0))), setOf(Source.GPS, Source.NTP), MIN).why.endsWith("it had."), "no word on pace when they differ")
    check(court(b(Source.GPS, ClockMode.GPS, sat), q, AHEAD_NS).why.startsWith("Past ±100 ms") && "Nothing else has the time" in court(b(Source.GPS, ClockMode.GPS, sat), q).why, "nothing to take over")
    check("wouldn’t take over within 6 hours" in court(b(Source.GPS, ClockMode.GPS, w(fit(0.9, 0.1)), net), q).why, "a line that hardly grows")
    check(court(day, emptySet(), 60 * MIN).let { it.whatIf && it.under == "would still lead after 1 h, ±0.9 ms" }, "looking ahead with all answering")

    // The same answer as FlowTime itself, run through the same hour with satellites gone.
    for ((g, n, ppm) in listOf(Triple(0.9, 6.0, 5.0), Triple(0.3, 3.0, 5.4), Triple(2.0, 9.0, 11.0))) {
        FlowTime.reset(Policy.AUTO)
        FlowTime.gps = fit(g, ppm); FlowTime.reselect(now)
        var real = 0L; var at = now
        while (at <= now + 60 * MIN && real == 0L) { FlowTime.ntp = ClockFit(at, 0L, 0.0, n * 1e6, 5e-6); FlowTime.reselect(at); if (FlowTime.chosen == Source.NTP) real = at - now; at += 1_000_000_000L }
        val said = lookAhead(b(Source.GPS, ClockMode.GPS, w(fit(g, ppm)), w(fit(n))), q, 60 * MIN)!!.changedAt!!
        check(real > 0 && abs(said - real) <= 20_000_000_000L, "FlowTime changes when the look ahead said: ${real / 1_000_000_000} s, ${said / 1_000_000_000} s")
    }
    FlowTime.reset(Policy.AUTO)
    check(aheadAt(0f) == 0L && aheadAt(1f) == AHEAD_NS && listOf(10L, 60L, 200L).all { abs(aheadAt(knobAt(it * MIN)) - it * MIN) <= 10_000_000_000L }, "the knob and its marks agree")
    check(pmWords(0.9e6) == "±0.9 ms" && pmWords(31e6) == "±31 ms" && pmWords(9.96e6) == "±10 ms" && pmWords(40e3) == "±40 µs" && pmWords(1.24e9) == "±1.2 s" && spanWords(100 * MIN) == "1 h 40 min" && spanWords(20_000_000_000L) == "20 s", "short figures")
    check(aheadTalk(22 * MIN) == "after 22 minutes" && aheadTalk(61 * MIN) == "after 1 hour 1 minute" && aheadTalk(0) == "now", "the knob, said aloud")
    check(courtTalk(court(day).rows[0], court(day)) == "Satellites, heard now, plus or minus 0.9 milliseconds, sets the time.", "a row, said aloud")
}

fun testMessages() {
    println("One thing at a time")
    val now = 1_790_000_000_000L; val day = 24L * 3600 * 1000
    fun pick(withdrawn: Boolean = false, faultNo: Long = 0L, space: String? = "ok", need: Long = 24_000_000_000L, fullNo: Boolean = false, roomNo: Long = 0L) = pickNotice(NoticeFacts(now, withdrawn, faultNo, space, need, fullNo, roomNo))
    check(pick() == null && pick(space = null) == null, "nothing to say")
    check(pick(true, space = "full") == Notice.FAULT && pick(space = "full") == Notice.FULL && pick(space = "limit") == Notice.ROOM, "a fault goes before a full phone")
    check(pick(true, now - day + 1) == null && pick(true, now - day) == Notice.FAULT && pick(true, now + 5000) == Notice.FAULT, "not now is a day, and a clock set back doesn't silence it")
    check(pick(space = "full", fullNo = true) == null && pick(true, now - 1, "full") == Notice.FULL, "answered, or put away for the next one")
    check(pick(space = "limit", roomNo = 24_000_000_000L) == null && pick(space = "limit", need = 35_900_000_000L, roomNo = 24_000_000_000L) == null && pick(space = "limit", need = 36_000_000_000L, roomNo = 24_000_000_000L) == Notice.ROOM, "keep it is an answer until the station has grown by half")
    check(wholeGb(24_400_000_000L) == "24 GB" && wholeGb(600_000_000L) == "0.6 GB" && roomToAsk(24_400_000_000L) == 26_000_000_000L, "whole gigabytes, with one to spare")

    val list = Regex("\"([a-z]+)\"").findAll(java.io.File("pears/engine/recovery-words.json").readText()).map { it.groupValues[1] }.toList()
    val book = WordBook(list)
    check(list.size == 2048 && WordBook.parse(java.io.File("pears/engine/recovery-words.json").readText()).look(list.take(24).joinToString(" ")).good == 24, "the engine's own list, 2,048 words")
    check(list.all { book.wordFor(it) == it } && list.filter { it.length > 4 }.all { book.wordFor(it.take(4)) == it || it.take(4) in list }, "every word, and its first four letters")
    check(list.filter { it.length > 4 }.none { book.wordFor(it.take(3)) == it }, "three letters aren't enough")
    val w = list[700]; val long = list.first { it.length >= 7 }
    val slip = long.dropLast(1) + (if (long.last() == 'q') 'z' else 'q')
    var l = book.look("$w $slip")
    check(l.good == 1 && l.bad == -1, "a word still being typed isn't wrong yet")
    l = book.look("$w $slip ")
    check(l.bad == 1 && long in l.offers && l.typed[1].start == w.length + 1 && l.typed[1].end == w.length + 1 + slip.length, "checked at the space, with the word that was meant")
    check(book.look("$w  1. ${w.uppercase()},\n$w").let { it.good == 3 && it.bad == -1 } && book.look("").let { it.good == 0 && it.bad == -1 }, "any case, commas, numbers and lines")
    check(book.look("xqzvw ").let { it.bad == 0 && it.offers.isEmpty() }, "nothing like it: no offer")
    val r = java.util.Random(7); var one = 0; var n = 0
    repeat(600) {
        val a = list[r.nextInt(list.size)]; val p = r.nextInt(a.length); val c = 'a' + r.nextInt(26)
        val t = when (r.nextInt(4)) { 0 -> a.removeRange(p, p + 1); 1 -> a.substring(0, p) + c + a.substring(p); 2 -> if (p + 1 < a.length) a.substring(0, p) + a[p + 1] + a[p] + a.substring(p + 2) else a + c; else -> a.replaceRange(p, p + 1, c.toString()) }
        if (book.wordFor(t) == null && t.length >= 2) { n++; val o = book.offers(t); if (a in o) one++ else check(o.isEmpty(), "never only wrong offers: $t for $a gave $o") }
    }
    check(one > 0.93 * n, "a slip of one letter is put right: $one of $n")
}

fun testLockFace() {
    println("The page over the lock screen")
    // Two beats a second for 30 min: quiet for the first half, loud for the rest, and one silent bar.
    val t = DoubleArray(3600) { it * 0.5 }; val loud = FloatArray(3600) { if (it < 1800) -20f else -10f }; for (i in 100..103) loud[i] = -90f
    val h = ringHeights(t, loud, 1800.0)
    check(h.size == RING && h.all { it in 0.06f..1f } && h[143] > 0.95f && h[30] < h[100], "a stroke for each part of the set, louder is longer")
    check(ringHeights(DoubleArray(0), FloatArray(0), 1800.0).all { it == FLAT } && ringHeights(doubleArrayOf(0.0), floatArrayOf(-12f), 0.0).all { it == FLAT }, "nothing known: an even ring")
    check(ringHeights(doubleArrayOf(0.0, 900.0), floatArrayOf(-20f, -10f), 1800.0).let { it[10] == it[0] && it[100] == it[72] }, "a gap between beats keeps the last height")
    val parts = listOf(SetPart(0, "intro"), SetPart(60_000, "build"), SetPart(90_000, "drop"), SetPart(150_000, "groove"), SetPart(300_000, "drop"), SetPart(360_000, "outro"))
    fun at(ms: Long) = countdownAt(parts, ms, 400_000).let { "${it.label} ${countText(it.atMs - ms)} ${it.from} ${it.to}" }
    check(at(34_000) == "Drop in 0:56 90000 150000" && at(150_000) == "Drop in 2:30 300000 360000", "to the next drop")
    check(at(90_000) == "Drop, for another 1:00 90000 150000" && at(370_500) == "Set ends in 0:30 -1 -1", "in a drop, and after the last one")
    check(countdownAt(emptyList(), 5000, 65_000).let { it.label == "Set ends in" && it.atMs == 65_000L }, "a set without a picture counts to its end")
    check(countText(-5) == "0:00" && countText(3_600_000) == "1:00:00" && countText(3_599_001) == "1:00:00" && leftText(45_000) == "45 s" && leftText(840_000) == "14 min" && leftText(4_440_000) == "1 h 14" && leftText(7_200_000) == "2 h", "times in words")
    check(sourceLine(Source.GPS, ClockMode.GPS, true, 9, 14) == "Satellites set the time, 9 of 14 in use" && sourceLine(Source.NTP, ClockMode.NTP, false, 0, 0) == "The internet sets the time" &&
        sourceLine(Source.GPS, ClockMode.HOLD, true, 0, 0) == "Keeping time by itself since the satellites went" && sourceLine(null, null, true, 0, 0) == "Getting the time", "who sets the time")
    check(withYou(5, true) == "5 phones with you" && withYou(1, false) == "1 phone with you" && withYou(0, true) == "You and the station" && withYou(0, false) == "Nobody with you yet", "who's with you")

    val g = SoundGaps(); val clock = { ms: Long -> "$ms" }
    g.look(0, 1000); g.look(6, 3000)
    check(g.count == 0 && gapLine(g.count, g.sinceMs, 9000, clock) == "No gaps in the sound since 1000", "starting up isn't a gap")
    g.look(6, 20_000); g.pageOpens(); g.look(6, 21_000)
    check(!g.still && g.pageCloses() == 0, "a visit that did no harm")
    g.look(7, 30_000)
    check(g.count == 1 && !g.still && gapLine(g.count, g.sinceMs, 40_000, clock) == "A gap in the sound just now" && gapLine(g.count, g.sinceMs, 95_000, clock) == "No gaps in the sound since 30000", "a gap with the page away doesn't blame it")
    g.pageOpens(); g.look(9, 41_000)
    check(g.still && g.pageCloses() == 2 && g.still, "one while it's open: the page keeps still, and stays so")

    val hr = 3_600_000L
    val arcs = dayArcs(0, listOf(2 * hr to true, 5 * hr to false, 11 * hr to true, 14 * hr to true), true)
    check(arcs.map { it.fromMs / hr to it.toMs / hr } == listOf(0L to 2L, 2L to 5L, 5L to 11L, 11L to 12L) && arcs[0].now && arcs.count { it.now } == 1 && !arcs[2].here, "twelve hours at most, so the dial never overlaps")
    check(dayArcs(0, emptyList(), true).isEmpty(), "nothing after this: no arcs")
}

fun testCoHost() {
    val link = "brocast://cohost/" + "_-8AAQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0" + "/AAECAwQFBgcICQoLDA0ODw/" + "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    val c = CoHostCode.parse(" $link\n")
    check(c != null && c.phone.startsWith("ffef000102") && c.station == (0..31).joinToString("") { "%02x".format(it) } && c.link == link, "a co-host's code: which phone, and whose station")
    check(listOf(null, "", "brocast://station/" + "ab".repeat(32), link + "A", link.dropLast(1), link.replace("cohost", "pass"), "https://x/$link").all { CoHostCode.parse(it) == null }, "nothing else is taken for one")
    val give = Giving.entries.flatMap { at -> listOf(null, "Teal Plum Otter").flatMap { who -> listOf(null, "late", "tries", "stopped").map { CoHostPlan.giving(at, "Pier Nine", who, 3, it) } } }
    val take = Taking.entries.flatMap { at -> listOf("away", "late", "taken", "tries", "stopped", "wrong", "HAVE_ONE", "SAME", "SAVE").map { CoHostPlan.taking(at, "Pier Nine", "Teal Plum Otter", 3, it) } }
    val all = give + take
    check(all.all { it.happened.split(' ').size <= 6 && it.about.isNotBlank() && it.means.endsWith(".") }, "each page: six words at most for what happened, and what it means")
    check(all.none { s -> listOf("error", "peer", "mesh", "seed", "private", "Keystore").any { it in (s.about + s.happened + s.means) } }, "in plain words")
    check(CoHostPlan.giving(Giving.DIGITS, "", "Teal Plum Otter", 2, null).means == "Those weren’t the digits. Two tries left." && CoHostPlan.taking(Taking.ASK, "", null, 1, null).means == "Not that one. One try left.", "how many tries are left, on both")
    check("Teal Plum Otter" in CoHostPlan.giving(Giving.DIGITS, "", "Teal Plum Otter", 3, null).run { about + means } && "Teal Plum Otter" in CoHostPlan.taking(Taking.ASK, "", "Teal Plum Otter", 3, null).means, "both name the new phone, to compare")
    check(CoHostPlan.clock(120_000) == "2:00" && CoHostPlan.clock(59_001) == "1:00" && CoHostPlan.clock(9_000) == "0:09" && CoHostPlan.clock(-5) == "0:00" && CoHostPlan.apart("0417") == "0 4 1 7", "the time that's left, and digits read one by one")
    check(CoHostPlan.given(0) == "" && CoHostPlan.given(1) == "1 phone" && CoHostPlan.given(3) == "3 phones", "how many phones got it")
}

fun testMeshAir() {
    fun ip(s: String) = s.split('.').map { it.toInt().toByte() }.toByteArray()
    check(wifiNet(ip("192.168.43.17"), 24) == "192.168.43.0/24" && wifiNet(ip("10.119.4.200"), 20) == "10.119.0.0/20" && wifiNet(ip("172.20.10.3"), 28) == "172.20.10.0/28", "a hotspot's network, whatever address the phone has on it")
    check(listOf("8.8.8.8" to 24, "100.70.1.2" to 24, "169.254.1.1" to 16, "172.32.0.1" to 24, "192.169.1.1" to 24, "192.168.1.1" to 32, "10.0.0.1" to 7).all { (a, n) -> wifiNet(ip(a), n) == null } && wifiNet(ByteArray(16), 24) == null, "and nothing else")
    check(listOf("wlan0", "wlan1", "swlan0", "ap0", "softap0", "ap_br_wlan2").all(::wifiName) && listOf("rmnet_data1", "rmnet0", "ccmni1", "v4-rmnet_data1", "clat4", "tun0", "lo", "p2p-wlan0-3", "rndis0", "").none(::wifiName), "the Wi-Fi's names, not the mobile network's")
    println("On air and the count, seen from here")
    val clock = { ms: Long -> "t$ms" }
    fun words(a: StationAir) = airWords(a, clock)
    check(stationAir(false, 40).state == OnAir.HEARD && words(stationAir(false, 40)) == "on air · heard 40 s ago, through a listener", "a heartbeat of 40 s ago, passed on")
    check(stationAir(false, 180).state == OnAir.HEARD && stationAir(false, 181).state == OnAir.QUIET && stationAir(false, 360).state == OnAir.QUIET && stationAir(false, 361).state == OnAir.AWAY, "on air for 3 min, quiet for 3 more, then away")
    check(words(stationAir(false, 240)) == "quiet · not heard for 4 min · may be away" && !stationAir(false, 400).there && stationAir(false, 300).there, "quiet still counts as there, away doesn't")
    check(stationAir(true, 9000).state == OnAir.LINKED && stationAir(false, null).let { it.state == OnAir.UNKNOWN && !it.there && words(it) == null }, "connected beats any heartbeat; no heartbeat says nothing")
    check(words(stationAir(true, 10, off = true, backAtMs = 5)) == "off for now · back about t5" && !stationAir(true, 10, off = true).there, "a planned stop")
    check(countWords(1) { "" } == "Just you, seen from here" && countWords(6) { "" } == "6 listening, seen from here" && countWords(37) { "≈ $it" } == "≈ 37 listening · seen from here", "the count in words")
    check(countRange(9, 3) == null && countRange(1000, 8) == 935..1065 && countRange(12, 14) == 14..14, "its likely range, never fewer than this phone knows of")
}

fun testAskedOutcomes() {
    println("What became of each time server")
    val l = askedOutcomes(listOf("a", "b", "c", "d", "e", "f", "a"), mapOf("a" to (NtpFate.KEPT to 9L), "b" to (NtpFate.REJECTED_BY_IQR to 12L)), mapOf("c" to 20L), mapOf("d" to 900L), mapOf("e" to 30L), setOf("a", "c"))
    check(l.map { it.outcome } == listOf(NtpOutcome.COUNTED, NtpOutcome.OUTVOTED, NtpOutcome.SPARE, NtpOutcome.TOO_SLOW, NtpOutcome.NOT_STRATUM_1, NtpOutcome.SILENT), "each server asked has one outcome, once")
    check(l.map { it.fresh } == listOf(true, false, true, false, true, false) && l[5].rttNs == -1L && l[3].rttNs == 900L, "with its round trip, and whether the answer is this round's")
}

fun testNoise() {
    println("Randomness for a key")
    val still = Noise(); repeat(50) { still.add(floatArrayOf(5f, 0f), 1000L * it) }
    check(still.fault() == "always the same" && still.size == 50 * 16, "a sensor that reads the same every time is dropped, though the times differ")
    val live = Noise(); repeat(50) { live.add(floatArrayOf(5f, if (it == 49) 0.001f else 0f), 1000L * it) }
    check(live.fault() == null && Noise().fault() == "gave nothing", "one changed reading is noise; none at all isn't")
    val small = Noise(100); repeat(50) { small.add(floatArrayOf(it.toFloat()), 1L) }
    check(small.size == 96 && small.full, "it stops when it's full, at a whole reading")
    val b = Noise(4); b.add(byteArrayOf(1, 2, -1, 0, 9))
    check(b.size == 4 && b.takeHex() == "0102ff00" && b.size == 0 && b.fault() == "gave nothing", "bytes in hex, and nothing is left after")
    val f = Noise(); f.add(floatArrayOf(1f), 0x0102L); check(f.takeHex() == "0000803f0201000000000000", "a reading is its bits and its time")
    check(lowBits(byteArrayOf(0x71, 0x42, 0x33, 0x04), 2, 10).toList() == listOf(0b01101100.toByte()) && lowBits(byteArrayOf(0x71, 9, 0x42, 9), 4, 10, 2).toList() == listOf(0x12.toByte()), "only the lowest bits are kept")
}

fun testRound() {
    println("How the clock is set, as a whole screen")
    val n = Double.NaN
    fun row(host: String, at: Double, half: Double, fate: NtpFate = NtpFate.KEPT) = NtpServerRow(host, 1, "GPS", 20_000_000L, 0L, at * 1e6, half * 1e6, half * 1e6, (at - half) * 1e6, (at + half) * 1e6, fate)
    fun round(rows: List<NtpServerRow>, lo: Double, hi: Double, bound: Double = 4.0) = NtpRoundSnapshot(1, 0, 0, if (lo.isNaN()) "mean" else "intersection", rows.size, rows.size, rows, !lo.isNaN(), lo * 1e6, hi * 1e6, rows.count { it.fate != NtpFate.REJECTED_BY_INTERSECTION }, n, n, rows.count { it.fate == NtpFate.KEPT }, rows.size, 0, bound * 1e6)
    // Marzullo's own example: 8 to 12, 11 to 13 and 10 to 12 agree on 11 to 12.
    val s = RoundPlan.steps(listOf(8.0 to 12.0, 11.0 to 13.0, 10.0 to 12.0))
    check(s.maxOf { it.second } == 3 && s.first { it.second == 3 }.first == 11.0 && s.first { it.first > 11.0 }.first == 12.0 && s.last() == (13.0 to 0), "the count, in Marzullo's own example: 3 of 3 from 11 to 12")
    check(RoundPlan.steps(listOf(0.0 to 1.0, 1.0 to 2.0)).maxOf { it.second } == 2, "where one ends as another begins, both count")
    val rows = listOf(row("a", 0.0, 5.0), row("b", 1.0, 6.0), row("c", -1.0, 7.0), row("d", 0.5, 30.0), row("e", 200.0, 9.0, NtpFate.REJECTED_BY_INTERSECTION), row("f", 4.0, 8.0, NtpFate.REJECTED_BY_IQR))
    val all = RoundPlan.picture(round(rows, -4.0, 5.0), 10)
    check(all.answers == 6 && all.servers == 6 && all.most == 5 && all.agree(0.0) == 5 && all.agree(200.0) == 1 && all.agree(-29.0) == 1, "the count is over every answer: ${all.most} of ${all.answers}")
    check(all.lines.take(4).all { it.kept } && all.lines.drop(4).none { it.kept } && all.lines[0].to - all.lines[0].from == 10.0, "those that count first, narrowest on top")
    check(all.axis == 40.0 && all.x(0.0) == 0.5f && all.x(40.0) == 1f && abs(all.ms(0.75f) - 20.0) < 1e-6, "as wide as the lines that count, the time Brocast uses in the middle")
    val few = RoundPlan.picture(round(rows, -4.0, 5.0), 3, 0.2 to 0.1)
    check(few.lines.size == 3 && few.lines[0].gps && few.servers == 2 && few.answers == 6 && few.most == 5, "little room: fewer lines, satellites first, the count is still of all")
    check("2 of 6 drawn" in RoundPlan.over(few) && "All 6 drawn" in RoundPlan.over(all), "it says how many lines are drawn")
    val six = RoundPlan.picture(round(List(30) { row("h$it", 0.0, 3.0 + it) } + List(9) { row("x$it", 90.0, 2.0, NtpFate.REJECTED_BY_INTERSECTION) }, -3.0, 3.0), 9)
    check(six.lines.size == 9 && six.lines.count { !it.kept } == 3, "some of those left out always show")
    val none = RoundPlan.picture(round(rows.take(3), n, n), 8)
    check(none.band == null && RoundPlan.foot(none, null).startsWith("No stretch"), "no majority: no overlap is drawn, and it says so")
    check(RoundPlan.foot(all, 1.0).startsWith("At +1 ms, 5 of 6 answers agree: this is in the overlap.") && RoundPlan.foot(all, 20.0).startsWith("At +20 ms, 1 of 6 answers agree."), "under a finger: ${RoundPlan.foot(all, 1.0)}")
    check(RoundPlan.signed(-12.4) == "\u221212" && RoundPlan.signed(3.25).startsWith("+3.") && RoundPlan.signed(0.01) == "0", "figures with their sign")
    check(RoundPlan.withTile(listOf("PLAY", "PLACES", "HOLD")) == listOf("PLAY", "PLACES", "ROUND", "HOLD") && RoundPlan.withTile(listOf("PLAY")) == listOf("PLAY", "ROUND") && RoundPlan.withTile(listOf("ROUND", "PLACES")) == listOf("ROUND", "PLACES"), "added once, after Internet time")
    check(LookPiece.ROUND.sizes == listOf(LookSize.JUMBO) && RoundPlan.NAME == NameTag.ROUND_FULL.text, "a whole screen only, by the name on it")
    // A way in from Time signals in every look (user, 31 Dec 2026).
    val ui = java.io.File("android/app/src/main/java/org/beachsync/proto/ui")
    check("ClockSheetLink()" in java.io.File(ui, "InternetTime.kt").readText() && "ClockSheet.open = true" in java.io.File(ui, "look/LookTime.kt").readText(), "Time signals leads to it in every look")
}

fun testFirefly() {
    println("Firefly: any beats, each its colour")
    val palette = List(21) { it * 1000 + 7 }; val four = listOf(palette[3], palette[3], palette[20], palette[0])
    check(FireflyPlan.colours(four, palette[1], palette) == four, "the station's own four, also two alike")
    val made = FireflyPlan.colours(null, palette[18], palette)
    check(made == listOf(18, 2, 7, 12).map { palette[it] } && made.toSet().size == 4, "none given: four apart from the station's own, the same on every phone")
    check(listOf(four.take(3), four + four, listOf(1, 2, 3, 4), emptyList()).all { FireflyPlan.colours(it, palette[18], palette) == made } && FireflyPlan.colours(null, 5, palette)[0] == palette[0], "not four, or not of the palette: as if none were given")
    val dark = FireflyPlan.DARK; val own = FireflyPlan.STATION
    check(FireflyPlan.read(null, 2) == listOf(dark, dark, own, dark) && FireflyPlan.read(null, 9) == listOf(dark, dark, dark, own), "before anything is picked: the one beat it had, in the station's colour")
    val kept = listOf(own, dark, 20, 0)
    check(FireflyPlan.read(FireflyPlan.store(kept), 1) == kept && listOf("", "1,2,3", "21,0,0,0", "-3,0,0,0").all { FireflyPlan.read(it, 0) == listOf(own, dark, dark, dark) }, "kept and read back; nonsense counts as nothing kept")
    check(FireflyPlan.numbers(kept, listOf(5, 6, 7, 8)) == listOf(5, dark, 20, 0), "the station's colour as a number")
    fun of(vararg on: Int) = List(4) { if (it + 1 in on) 3 else dark }
    check(listOf(of(), of(2), of(1, 3), of(1, 2, 4), of(1, 2, 3, 4)).map { FireflyPlan.headline(it) } == listOf("Pick a beat", "Beat 2", "Beats 1 and 3", "Beats 1, 2 and 4", "Beats 1, 2, 3 and 4"), "the headline")
    fun l(p: Float) = FireflyPlan.light(p)
    check(l(0f) == 1f && l(0.29f) == 1f && l(0.65f) in 0.2f..0.3f && l(0.99f) < 0.01f && l(1f) == 0f, "full as the beat falls, gone before the next, so two in a row are both seen")
    // Every pattern, tempo and bar, drawn 60 times a second for 6 s behind the guard: the flashes counted, and the most in any second.
    var most = 0; var lost = 0; var runs = 0; var fewer = 0; var wrong = 0
    for (bits in 0..15) for (bpm in 40..400) for (beats in 1..8) {
        val pattern = List(4) { if (bits shr it and 1 == 1) it else dark }; val on = FireflyPlan.flashing(pattern, bpm.toDouble(), beats); val wanted = (0..3).filter { pattern[it] != dark && it < beats }
        runs++; if (on.size < wanted.size) fewer++
        if (!wanted.containsAll(on) || (0 in wanted && on.isNotEmpty() && 0 !in on) || (on.isEmpty() && wanted.isNotEmpty() && 3 * beats * 60_000.0 / bpm >= FireflyPlan.FOURTH_MS)) wrong++
        val g = FlashGuard(); val rises = ArrayList<Long>(); var asked = 0; var was = 0f; var last = -1
        for (f in 0 until 360) {
            val ns = f * 16_666_667L; val at = ns / 60e9 * bpm; val b = (at.toLong() % beats).toInt(); val w = if (b in on) l((at % 1).toFloat()) else 0f
            val got = g.give(w, if (b in on) pattern[b] else 0, ns); val beat = at.toInt()
            if (w > 0f && beat != last) { last = beat; asked++; if (got > 0f) rises.add(ns) }; was = got
        }
        lost += asked - rises.size
        for (i in rises.indices) most = maxOf(most, rises.count { it >= rises[i] && it - rises[i] < 1_000_000_000L })
    }
    check(most == 3 && wrong == 0 && fewer > 0, "$runs patterns, tempos and bars: never more than $most flashes in any second, beat one kept first; $fewer had to leave some out")
    check(lost == 0, "and the guard never has to take one of those away ($lost)")
    // Everything changes while it plays: the pattern, the tempo, the bar and the time itself.
    val r = Random(7); val g = FlashGuard(); val rises = ArrayList<Long>(); var ns = 0L; var before = 0f; var tint = -1; var shut = 0
    repeat(4000) {
        val pattern = List(4) { if (r.nextBoolean()) r.nextInt(21) else dark }; val bpm = 40 + r.nextDouble() * 360; val beats = 1 + r.nextInt(8); val from = r.nextDouble() * 8; val on = FireflyPlan.flashing(pattern, bpm, beats)
        repeat(1 + r.nextInt(40)) { f ->
            ns += 16_666_667L; val at = from + f / 3600.0 * bpm; val b = (at.toLong() % beats).toInt(); val lit = b in on; val c = if (lit) pattern[b] else 0; val w = if (lit) l((at % 1).toFloat()) else 0f
            val got = g.give(w, c, ns); if (w > 0f && got == 0f) shut++
            if (got > 0f && (got > before + 0.06f || c != tint)) rises.add(ns)
            before = got; if (got > 0f) tint = c
        }
    }
    check(rises.size > 500 && shut > 0 && (0 until rises.size - 3).all { rises[it + 3] - rises[it] >= 1_000_000_000L }, "with everything changing under it, still never a fourth within a second (${rises.size} flashes)")
    fun w(p: List<Int>, bpm: Double?, beats: Int = 4, calm: Boolean = false, playing: Boolean = true) = FireflyPlan.word(p, bpm, beats, calm, playing)
    val all = of(1, 2, 3, 4)
    check(FireflyPlan.flashing(all, 174.0, 4) == listOf(0, 1, 2, 3) && FireflyPlan.flashing(all, 200.0, 4) == listOf(0, 1, 2) && FireflyPlan.flashing(all, 300.0, 4) == listOf(0, 2) && FireflyPlan.flashing(all, 400.0, 4) == listOf(0) && FireflyPlan.flashing(all, 400.0, 1).isEmpty(), "fast music: all four up to 176, then fewer")
    check(w(all, 300.0) == "This music is fast, so only beats 1 and 3 flash" && w(all, 400.0) == "This music is fast, so only beat 1 flashes" && w(of(1), 400.0, 1) == "This music is too fast to flash to", "and it says so")
    check(w(of(), 128.0) == null && w(all, null, playing = false) == "It comes with the music" && w(all, 128.0, calm = true)!!.startsWith("No flashing") && w(all, 128.0) == null, "why it's still")
    check(w(of(1, 4), 128.0, 3) == "This music has 3 beats in a bar" && w(of(3, 4), 128.0, 2) == "This music has 2 beats in a bar" && w(all, 128.0, 7) == null, "bars of other lengths")
    // Several beats, each with its colour: a tap turns one on or off and its colour is still there.
    val two = listOf(5, dark, own, dark); val colours = FireflyPlan.coloursKept(null, two)
    check(colours == listOf(5, own, own, own) && FireflyPlan.tap(two, colours, 0) == listOf(dark, dark, own, dark) && FireflyPlan.tap(FireflyPlan.tap(two, colours, 0), colours, 0) == two && FireflyPlan.tap(two, colours, 1) == listOf(5, own, own, dark), "several beats with their colours, tapped off and on")
    check(FireflyPlan.tap(FireflyPlan.tap(two, colours, 0), colours, 2) == List(4) { dark } && FireflyPlan.numbers(two, listOf(1, 2, 3, 4)) == listOf(5, dark, 3, dark), "none at all can be on")
    check(FireflyPlan.coloursKept("7,8,9,10", List(4) { dark }) == listOf(7, 8, 9, 10) && FireflyPlan.coloursKept("7,8,9,10", two) == listOf(5, 8, own, 10), "colours of beats that are off are kept")
    // Settings carried over: 0.2.1 kept one beat; the build of 31 Dec kept the pattern alone.
    val old = FireflyPlan.read(null, 1); check(old == listOf(dark, own, dark, dark) && FireflyPlan.coloursKept(null, old) == List(4) { own }, "from 0.2.1: the one beat, in the station's colour")
    val today = FireflyPlan.read("3,-1,-2,20", 0); check(today == listOf(3, dark, own, 20) && FireflyPlan.coloursKept(null, today) == listOf(3, own, own, 20), "from the build of 31 December: the beats and their colours")
    // The ring runs from the last picked beat to the next one.
    check(FireflyPlan.toNext(listOf(0, 2), 0, 0.0, 4) == (2 to 0f) && FireflyPlan.toNext(listOf(0, 2), 1, 0.0, 4) == (2 to 0.5f) && FireflyPlan.toNext(listOf(0, 2), 3, 0.5, 4) == (0 to 0.75f) && FireflyPlan.toNext(listOf(1), 3, 0.0, 4) == (1 to 0.5f) && FireflyPlan.toNext(emptyList(), 0, 0.0, 4) == null, "the next picked beat")
    check(FireflyPlan.round(0, 0.0, 4) == 0f && FireflyPlan.round(1, 0.0, 4) == 0.25f && FireflyPlan.round(3, 0.5, 4) == 0.875f && FireflyPlan.round(1, 0.5, 3) == 0.5f && FireflyPlan.round(0, 0.0, 0) == 0f, "the hand goes round once for one bar")
    check(FireflyPlan.nextMs(listOf(0, 2), 2, 0.5, 4, 120.0) == 750.0 && FireflyPlan.nextMs(listOf(1), 1, 0.25, 4, 60.0) == 3750.0 && FireflyPlan.nextMs(emptyList(), 0, 0.0, 4, 60.0) == null, "how long until the next one")
    check(LookPiece.FIREFLY.sizes == listOf(LookSize.JUMBO) && LookPlan.HOME.none { it.piece == LookPiece.FIREFLY } && LookPlan.read(LookPlan.store(listOf(LookItem(LookPiece.FIREFLY))))!!.first().piece == LookPiece.FIREFLY, "a whole screen, there when it's chosen")
}

fun testBtc() {
    println("BTC Map")
    check(LookPiece.BTC.sizes == listOf(LookSize.JUMBO) && LookPlan.HOME.none { it.piece == LookPiece.BTC }, "a whole screen, there when it's chosen")
    check(BtcPlan.url(BtcPlan.cell(49.27412, -123.15423)) == "https://api.btcmap.org/v4/places/search?lat=49.3&lon=-123.2&radius_km=35" && "lat=-0.3&lon=0.0&" in BtcPlan.url(BtcPlan.cell(-0.31, 0.01)), "only the tenth of a degree is asked about")
    check(listOf(49.274 to -123.154, -33.87 to 151.21, 0.0 to 0.0).all { (a, o) -> abs(BtcPlan.lat(BtcPlan.y(a)) - a) < 1e-9 && abs(BtcPlan.lon(BtcPlan.x(o)) - o) < 1e-9 }, "onto the map and back")
    // OpenStreetMap's own example of the numbering: zoom 14, Vancouver.
    fun at(z: Int, la: Double, lo: Double) = MapSquare(z, (BtcPlan.x(lo) * (1 shl z)).toInt(), (BtcPlan.y(la) * (1 shl z)).toInt())
    val w = BtcPlan.world(13.0, 3f); val lv = BtcPlan.level(13.0, 3f); val sq = BtcPlan.squares(BtcPlan.x(-123.154), BtcPlan.y(49.274), w, lv, 540f, 1200f, 1080f, 2400f)
    check(lv == 14 && sq.first() == at(14, 49.274, -123.154) && sq.size in 20..50 && sq.toSet().size == sq.size, "a screenful of squares, the middle one first (${sq.size}, ${sq.first()})")
    check(BtcPlan.squares(0.00001, 0.3, w, lv, 540f, 1200f, 1080f, 2400f).all { it.x in 0 until (1 shl 14) } && BtcPlan.squares(0.00001, 0.3, w, lv, 540f, 1200f, 1080f, 2400f).any { it.x > 16000 }, "round the back of the world")
    check(BtcPlan.zoom(3.0) == BtcPlan.LEAST && BtcPlan.zoom(30.0) == BtcPlan.MOST && BtcPlan.far(0.0) == "10 m" && BtcPlan.far(0.42) == "420 m" && BtcPlan.far(0.999) == "1.0 km" && BtcPlan.far(12.4) == "12 km", "zoom and distances")
    fun p(id: Long, la: Double, icon: String = "local_cafe") = BtcPlace(id, la, -123.154, icon, "Place $id", "", "", null)
    val near = BtcPlan.nearest(listOf(p(1, 49.374), p(2, 49.284), p(3, 49.294, "local_atm")), 49.274, -123.154)
    check(near.map { it.first.id } == listOf(2L, 3L, 1L) && BtcPlan.says(near, false, true) == ("2 places" to "for bitcoin within 5 km, 1 of them ATMs. Nearest: Place 2, 1.1 km"), "the nearest first (${BtcPlan.says(near, false, true)})")
    check(BtcPlan.says(near.takeLast(1), false, true).second.startsWith("for bitcoin within 27 km") && BtcPlan.says(emptyList(), false, true).first == "None here yet" && BtcPlan.says(null, true, true).first.startsWith("Can’t reach") && BtcPlan.says(null, false, true).first == "One moment", "further out, none, no answer, not yet")
    check(BtcPlan.kind("local_atm") == "Bitcoin ATM" && BtcPlan.kind("local_florist") == "Florist" && BtcPlan.kind("") == "Place", "what kind of place, in words")
    val today = java.time.LocalDate.of(2027, 1, 1); fun q(checked: String?, icon: String = "local_cafe") = BtcPlace(1, 0.0, 0.0, icon, "Q", "1 Main St", "", checked)
    fun d(l: String = "", t: String = "", o: String = "", b: String = "", s: String = "", through: String = "", app: String = "", bitcoin: String? = null, notes: List<Pair<String, String>> = emptyList()) = BtcDetail(BtcPlan.yes(l), BtcPlan.yes(t), BtcPlan.yes(o), BtcPlan.yes(b), BtcPlan.yes(s), through, "", app, bitcoin, notes)
    check(BtcPlan.accepts(q(null), d("yes", "no")).map { it.sign + it.what } == listOf("✓Lightning", "✕Lightning by tap", "?On-chain"), "yes, no, and what nobody has said")
    check(BtcPlan.accepts(q(null, "local_atm"), d(o = "yes", b = "yes", s = "no")).map { it.sign + it.what } == listOf("✓Buy with cash", "✕Sell for cash", "✓On-chain"), "an ATM: bought and sold, and only the ways that are known")
    check(BtcPlan.verified(q("2026-09-01"), d(bitcoin = "2026-09-01"), today) == "Verified 1 Sept 2026, 4 months ago".let { w -> BtcPlan.verified(q("2026-09-01"), null, today).also { check(it.startsWith("Verified 1 Sep") && it.endsWith("2026, 4 months ago"), "a fresh one ($it, like $w)") } }, "the same day for its bitcoin isn't said twice")
    check(BtcPlan.verified(q("2025-03-13"), d(bitcoin = "2024-12-03"), today) == "Last verified 13 Mar 2025, over a year ago. Its bitcoin: 3 Dec 2024" && BtcPlan.verified(q(null), null, today).startsWith("Never verified"), "an old one, its bitcoin older still, and never")
    check(BtcPlan.fresh("2026-01-01", today) && !BtcPlan.fresh("2025-12-31", today) && !BtcPlan.fresh(null, today) && !BtcPlan.fresh("soon", today), "fresh is within a year")
    check(BtcPlan.how(d(through = "square,coinos", app = "https://www.moneybadger.co.za/pay")) == "Paid through Square or Coinos. Needs an app: moneybadger.co.za" && BtcPlan.how(d()) == "" && BtcPlan.note(d(notes = listOf("2025-05-12" to "Paid in sats"))) == "“Paid in sats”, a visitor, 12 May 2025", "who handles it, which app, what a visitor wrote")
    check(BtcPlan.legend(listOf(q("2026-09-01") to 1.0, q("2024-09-01") to 2.0), today).endsWith("1 of 2 within 27 km verified in the last year.") && "osm:payment:lightning," in BtcPlan.detail(7), "the legend counts them")
}

fun testJumboMore() {
    println("Sun, moon, tide, location, who sent it, your sound")
    val new = listOf(LookPiece.SUN, LookPiece.MOON, LookPiece.TIDE, LookPiece.HERE, LookPiece.WHERE, LookPiece.SOUND)
    check(new.all { p -> p.sizes == listOf(LookSize.JUMBO) && LookPlan.HOME.none { it.piece == p } } && LookPlan.read(LookPlan.store(new.map { LookItem(it) }))!!.take(6).map { it.piece } == new, "whole screens only, not on Home by themselves, and stored by name")
    val data = java.io.File("android/app/src/main/assets/tides.bin").readBytes(); val van = java.time.ZoneId.of("America/Vancouver"); fun utc(s: String) = java.time.Instant.parse(s).toEpochMilli()
    fun clock(z: java.time.ZoneId) = { ms: Long -> java.time.Instant.ofEpochMilli(ms).atZone(z).toString().substring(11, 16) }
    fun date(z: java.time.ZoneId) = { ms: Long -> java.time.Instant.ofEpochMilli(ms).atZone(z).toString().substring(0, 10) }
    // The sun's height agrees with its rise and set, everywhere.
    check(listOf(49.27 to -123.15, -33.87 to 151.21, 1.35 to 103.82, 59.9 to 10.75).all { (la, lo) -> listOf("2026-12-27T00:00:00Z", "2027-06-21T00:00:00Z", "2027-03-20T00:00:00Z").all { d -> (Sun.day(utc(d), la, lo) as Sun.Day.Times).let { t -> abs(Sun.above(t.riseMs, la, lo)) < 0.05 && abs(Sun.above(t.setMs, la, lo)) < 0.05 && Sun.above((t.riseMs + t.setMs) / 2, la, lo) > 5 } } }, "the sun stands on the horizon as it rises and sets")
    val now = utc("2026-12-27T20:00:00Z"); val kits = Spot(49.274, -123.154, 12f, null, now); val h = SkyHere.at(now, van, kits, data); val n = SkyNow.at(now, h, kits); val c = clock(java.time.ZoneOffset.UTC)   // UTC here: British Columbia changed its clocks for good in 2026, and not every computer knows
    check(abs(h.highest - 17.4) < 0.3 && c(h.highestMs).startsWith("20:1") && h.sun.size == 96 + 1 + 24, "Kits, 27 December: the sun gets 17° high, soon after noon (${h.highest}, ${c(h.highestMs)})")
    check(SkyPlan.sun(n, c, date(van)).let { it.first.startsWith("Sunset 00:") && it.second.startsWith("in 4 h ") } && h.suns.size == 2 && !h.suns[0].rise && h.suns[1].rise, "at noon the next is sunset, then sunrise tomorrow (${SkyPlan.sun(n, c, date(van))})")
    val late = utc("2026-12-28T04:00:00Z"); check(SkyPlan.sun(SkyNow.at(late, SkyHere.at(late, van, kits, data), kits), c, date(van)).first.startsWith("Sunrise 16:"), "in the evening it's tomorrow's sunrise")
    val oslo = java.time.ZoneId.of("Europe/Oslo"); val tromso = Spot(69.6492, 18.9553, 5f, null, 0)
    fun polar(at: String) = utc(at).let { ms -> SkyPlan.sun(SkyNow.at(ms, SkyHere.at(ms, oslo, tromso, data), tromso), clock(oslo), date(oslo)) }
    check(polar("2026-12-27T11:00:00Z").let { it.first == "No sun today" && it.second.startsWith("it rises again on 2027-01-1") } && polar("2027-06-21T22:00:00Z").let { it.first == "Up all day" && it.second.startsWith("it next sets on 2027-07-2") }, "Tromsø: weeks of night and weeks of day (${polar("2026-12-27T11:00:00Z")}, ${polar("2027-06-21T22:00:00Z")})")
    // The tide.
    val t = SkyPlan.tide(n, true, c); val w = h.water!!
    check((t.first.startsWith("High tide ") || t.first.startsWith("Low tide ")) && (t.second.startsWith("rising, in ") || t.second.startsWith("falling, in ")) && t.first.startsWith("High") == t.second.startsWith("rising"), "the next turn, and which way the water goes ($t)")
    check((w.at(now + 600_000) > w.at(now)) == h.day.tide!!.rising && h.day.tide!!.turns.filter { it.ms < now + 19 * 3_600_000L }.all { abs(w.at(it.ms) - it.metres) < 0.05 } && w.at(0) == w.metres[0] && w.at(Long.MAX_VALUE / 2) == w.metres.last(), "the curve goes the same way, and through every turn")
    fun none(spot: Spot?, on: Boolean) = SkyHere.at(now, van, spot, data).let { SkyNow.at(now, it, spot) }.let { it.here.water == null && it.here.day.tide == null } to SkyPlan.tide(SkyHere.at(now, van, spot, data).let { SkyNow.at(now, it, spot) }, on, c).first
    check(none(null, false) == (true to "Satellites are off") && none(null, true) == (true to "No position yet") && none(Spot(51.05, -114.07, 5f, null, now), true) == (true to "No tide here"), "no position or inland: no tide, no water, and why")
    val city = "America/Vancouver"; val by = SkyHere.at(now, van, null, data, city, true); val far = SkyHere.at(now, van, null, data, "America/Edmonton", true); fun saidBy(h: SkyHere, on: Boolean) = SkyPlan.tide(SkyNow.at(now, h, null), on, c)
    check(!by.exact && by.picked && by.water != null && listOf(true, false).all { saidBy(by, it).first.contains(" tide ") }, "a picked city gives a tide with no position, satellites on or off (${saidBy(by, true)})")
    check(saidBy(far, true) == ("No tide there" to "none known within 25 km of Edmonton") && SkyHere.at(now, van, kits, data, city, true).let { it.exact && !it.picked }, "a picked city inland has none, and a position beats the pick")
    val spot = by.day.tide!!.place; val week = TidePlan.week(spot, now)
    check(abs(week.water.at(now) - by.water!!.at(now)) < 0.03 && week.turns.size in 40..90 && week.water.at(now + 13 * 24 * TidePlan.HOUR) in week.lo..week.hi, "the week ahead begins with the tide of today")
    check(TidePlan.off(-9e9) == -TidePlan.BACK.toDouble() && TidePlan.off(9e9) == TidePlan.AHEAD.toDouble() && TidePlan.span(1.0) == TidePlan.LEAST.toDouble() && TidePlan.span(9e12) == TidePlan.MOST.toDouble(), "a finger can't leave the week")
    val turn = week.turns.first { it.ms > now }
    check(TidePlan.tapped(turn.ms + 60_000, week.turns, 600_000) == turn.ms && TidePlan.tapped(turn.ms + 3_600_000, week.turns, 600_000) == turn.ms + 3_600_000 && TidePlan.beside(now, week.turns, true) == turn.ms && TidePlan.beside(turn.ms, week.turns, false)!! < now, "a tap near a high or low is that one, and the way to the next")
    check(TidePlan.says(turn.ms, now, week, java.time.ZoneId.of(city), c).let { (it.first.startsWith("High tide, ") || it.first.startsWith("Low tide, ")) && ", in " in it.second } && TidePlan.says(now - 7_200_000, now, week, java.time.ZoneId.of(city), c).let { (" and rising" in it.first || " and falling" in it.first) && it.second.endsWith(" ago") }, "what it says there")
    check(CityPlan.tide(city, true).first.startsWith("For Vancouver, the city you picked") && CityPlan.tide(city, false).second == "Pick your city", "the tide says whose it is")
    check(SkyPlan.credit("x TICON-4: y").let { "CC BY 4.0" in it && "TICON-4" in it } && "Kartverket" in SkyPlan.credit("Source: Kartverket / N") && "Neaps" in SkyPlan.credit("Neaps tide database (…)"), "each tide has its credit in a line")
    // The moon.
    check(SkyPlan.moon(n, c).let { (a, b) -> a == h.day.moon.words && b.startsWith("${Math.round(n.lit * 100)} % lit, ") }, "the moon by name, and how much is lit (${SkyPlan.moon(n, c)})")
    // The sky's colours: light words can be read on the first at any hour.
    fun lum(rgb: Int) = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (s, f) -> ((rgb shr s and 255) / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) } * f }
    check((-90..90).all { (lum(0xC4CBD2) + 0.05) / (lum(SkyPlan.sky(it.toFloat())[0]) + 0.05) >= 4.5 } && SkyPlan.sky(25f)[2] == 0x9CCBE6 && SkyPlan.sky(-40f)[0] == 0x05080F, "the words on the sky are readable by day and by night")
    // Location.
    check(abs(JumboPlan.km(51.5, -0.13, 48.86, 2.35) - 342) < 5 && JumboPlan.globe(49.0, -123.0, 49.0, -123.0)!!.let { abs(it.first) < 1e-6 && abs(it.second) < 1e-6 } && JumboPlan.globe(0.0, 0.0, 0.0, 170.0) == null && JumboPlan.globe(0.0, 0.0, 30.0, 0.0)!!.second < 0 && JumboPlan.globe(0.0, 0.0, 0.0, 30.0)!!.first > 0, "the Earth from above: north up, east right, the far side hidden")
    check(SkyPlan.place("Vancouver", 4.0, "Canada", true) == ("Near Vancouver" to "Canada") && SkyPlan.place("Vancouver", 640.0, "Canada", true).let { it.first == "Canada" && "about" in it.second } && SkyPlan.place("Vancouver", 9000.0, "Canada", false).first == "On the map" && SkyPlan.place(null, null, null, true).first == "On the map", "the best name there is, and none that's wrong")
    check(SkyPlan.fits(-8 * 3_600_000, -123.0) && SkyPlan.fits(8 * 3_600_000, 80.0) && SkyPlan.fits(13 * 3_600_000, -175.0) && !SkyPlan.fits(0, -123.0), "a time zone from another continent isn't the one here")
    check(SkyPlan.coordinates(kits) == ("49.2740° N" to "123.1540° W") && SkyPlan.coordinates(Spot(-33.87, 151.21, 2000f, null, 0)) == ("33.87° S" to "151.21° E") && SkyPlan.sure(11.2f) == "±12 m" && SkyPlan.sure(2000f) == "±2.0 km" && SkyPlan.sure(null) == null, "as many decimals as the position is worth")
    check(Regex("Spot\\b.*(Log|note|print)").containsMatchIn(java.io.File("android/app/src/main/java/org/beachsync/proto/ui/JumboMore.kt").readText()).not() && "49" !in kits.toString().substringBefore('@'), "the position isn't written anywhere")
    // Who sent it.
    val from = ByteArray(100) { if (it < 50) 1 else if (it < 75) 2 else 0 }; val of = IntArray(256).also { it[1] = 1; it[2] = 2 }; val cloth = JumboPlan.weave(from, 100, 8, 2, of)
    check(cloth.size == 8 && cloth.all { abs(it.sum() - 1f) < 1e-4 } && cloth[0][0] > 0.999f && cloth[5][1] > 0.99f && cloth[7][2] > 0.99f && JumboPlan.weave(from, 100, 500, 2, of).size == 100 && JumboPlan.weave(ByteArray(0), 0, 8, 2, of).isEmpty(), "a set as a cloth: each thread whole, in order, no more threads than pieces")
    check(JumboPlan.sentBy(emptyList(), 0, true).first == "Already here" && JumboPlan.sentBy(emptyList(), 0, false).first == "Not here yet" && JumboPlan.sentBy(listOf("The station" to 9), 9, true) == ("The station" to "sent all of it") && JumboPlan.sentBy(listOf("Opal Otter" to 62, "The station" to 38), 100, true) == ("Opal Otter" to "sent most of it, 62 %, with 1 other") && JumboPlan.sentBy(listOf("A" to 40, "B" to 30, "C" to 30), 100, true).second == "sent the most, 40 %, with 2 others", "who sent it, in words")
    // The sound.
    check(JumboPlan.sound(Calibration(0.0, 300.0, CalSource.NONE)).first == "Not measured yet" && JumboPlan.sound(Calibration(14.7, 2.0, CalSource.TABLE)) == ("14,700 µs" to "±2,000 µs, from the shared table") && JumboPlan.gapOf(150.0) == 0.5f && JumboPlan.gapOf(-30.0) == 0.1f && JumboPlan.gapOf(900.0) == 1f, "the delay in whole µs, and a gap as long as it is")
    check(JumboPlan.aloud("±12 m, 3 h 05, 35 min, 14,700 µs, 9 % lit, 17°") == "give or take 12 metres, 3 hours 05 minutes, 35 minutes, 14,700 microseconds, 9 per cent lit, 17 degrees", "and out loud")
    val said = listOf(t.second, SkyPlan.moon(n, c).second, SkyPlan.sun(n, c, date(van)).second, SkyPlan.TIDE_LIMITS) + new.map { it.what }
    check(said.none { s -> listOf("mesh", "peer", "NTP", "error").any { Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(s) } } && said.dropLast(7).all { it.length <= 40 }, "plain words, and short enough for large text")
}

fun testJumbo() {
    println("Jumbo tiles")
    val p = JumboPlan
    fun near(a: Double, b: Double, e: Double = 1e-6) = Math.abs(a - b) < e
    check(p.reach(1e3) == 0f && p.reach(1e4) == 0f && near(p.reach(1e6).toDouble(), 0.4) && p.reach(1e9) == 1f && p.reach(1e12) == 1f && p.reach(Double.NaN) == 1f && p.reach(0.0) == 0f, "an error stands a fifth further out for every ten times")
    check((1..90).all { p.reach(Math.pow(10.0, it / 10.0)) <= p.reach(Math.pow(10.0, (it + 1) / 10.0)) }, "a larger error is never nearer to the middle")
    check(near(p.metres(1e6), 0.343) && p.far(p.metres(4.04e6)) == "1.4 m" && p.far(p.metres(0.9e6)) == "31 cm" && p.far(p.metres(1e3)) == "less than 1 cm" && p.far(12.3) == "12 m" && p.far(0.999) == "1.0 m", "an error as a distance: 4 ms is 1.4 m")
    for (x in listOf(0.03, 0.4, 1.6, 7.2, 55.0, 900.0)) { val s = p.step(x); check(x / s in 2.5..12.0 && listOf(1.0, 2.0, 5.0, 10.0).any { m -> near(s / Math.pow(10.0, Math.floor(Math.log10(s) + 1e-9)), m, 1e-6) }, "rings for $x m are 1, 2 or 5 of something, and neither few nor many") }
    // The line-up.
    check(p.lines(listOf(30f, 30f, 30f, 90f, 10f), 5f, 100f) == listOf(0 until 3, 3 until 4, 4 until 5) || p.lines(listOf(30f, 30f, 30f, 90f, 10f), 5f, 100f) == listOf(0 until 3, 3 until 5), "names go on one line until it's full")
    check(p.lines(emptyList(), 5f, 100f).isEmpty() && p.fit(emptyList(), 5f, 20f, 100f, 100f) == 0f, "nobody on, no lines")
    val rnd = java.util.Random(27)
    check((0 until 400).all {
        val w = List(1 + rnd.nextInt(60)) { 20f + rnd.nextInt(260) }; val across = 250f + rnd.nextInt(700); val high = 150f + rnd.nextInt(900); val s = p.fit(w, 15f, 31f, across, high, 2.4f); val rows = p.lines(w.map { it * s }, 15f * s, across)
        s > 0f && rows.size * 31f * s <= high + 0.5f && rows.flatMap { it.toList() } == w.indices.toList() && rows.all { r -> r.sumOf { (w[it] * s).toDouble() } + 15f * s * (r.last - r.first) <= across + 0.5 }
    }, "however many names, all of them fit, each once and in order")
    check(p.weight(3600, 3600.0) == 1f && p.weight(60, 3600.0) == 0.8f && p.weight(90000, 3600.0) == 1.3f && p.weight(5, 0.0) == 1f, "a longer set stands larger, within reason")
    // The day as a ring.
    val ring = p.ring(listOf(100L, 200L, 100L), 1, 50)
    check(near(ring.sumOf { it.sweep }, 1.0) && near(ring[1].from, -0.125) && near(ring[2].from, 0.375) && near(ring[0].from, 0.625), "the set at the ear passes the top, and the others follow clockwise")
    check(p.ring(emptyList(), 0, 0).isEmpty() && p.ring(listOf(5L), 3, 0).isEmpty(), "no ring without an order")
    // Pictures in a wall.
    for ((n, w, h) in listOf(Triple(160, 370f, 560f), Triple(160, 400f, 230f), Triple(30, 370f, 560f), Triple(1, 100f, 300f), Triple(7, 400f, 230f), Triple(200, 370f, 100f))) { val (c, r) = p.wall(n, w, h); check(c * r >= n && c * (r - 1) < n, "$n pictures: $c by $r, all there and no empty row") ; if (n > 6) check(((w / c) / (h / r)) in 0.5f..2f, "$n pictures are nearly square") }
    // The swarm.
    for (o in listOf(listOf(0), listOf(0, 0, 1, 2, 2, 2), List(14) { it % 3 }, List(14) { 1 }, listOf(2, 0))) {
        val at = p.places(o); check(at.size == o.size && at.all { (x, y) -> Math.hypot(x.toDouble(), y.toDouble()) in 0.4..1.001 }, "everyone stands on a circle, clear of the middle")
        check(at.indices.all { a -> at.indices.all { b -> a == b || Math.hypot((at[a].first - at[b].first).toDouble(), (at[a].second - at[b].second).toDouble()) > 0.24 } }, "nobody stands in front of another (${o.size})")
    }
    check(p.orbit("lan") == 0 && p.orbit("direct") == 1 && p.orbit("punched") == 1 && p.orbit("relayed") == 2 && p.orbit(null) == 2, "the same Wi-Fi is nearest")
    check(p.halves(listOf(1, 2, 3, 4, 5)) == (listOf(1, 3, 5) to listOf(2, 4)) && p.halves(listOf(1)) == (listOf(1) to emptyList<Int>()), "on its side the first two are next to each other")
    check(p.ago(5) == "just now" && p.ago(125) == "2 min ago" && p.ago(7300) == "2 h ago" && p.ago(90000) == "yesterday" && p.ago(400000) == "4 days ago", "how long ago, in words")
    // Home with a screen for every tile, the player among them: one stop each, there and back.
    for ((room, rest) in listOf(780 to 700, 330 to 250)) {
        val t = List(11) { FitTile(listOf(700), listOf(0f), 0, true, true) } + FitTile(listOf(48), listOf(0f), 0, false, false); val w = FitPlan.windows(t, room, rest, 0, 8)
        check(w.map { it.from } == (0..10).toList() && FitPlan.screens(w) == w.indices.toList() && w.indices.drop(1).all { FitPlan.back(w, it) == it - 1 } && w.last().to == t.size, "eleven full screens are eleven stops, and what's at the foot stands on the last")
    }
    // A ring's name never stands on a phone.
    for (o in listOf(listOf(0), listOf(0, 0), listOf(0, 0, 1), listOf(0, 1, 1, 1, 2), List(14) { it % 3 })) {
        val at = JumboPlan.places(o); val used = o.distinct().sorted()
        val near = used.minOf { r -> val (x, y) = JumboPlan.gap(at, JumboPlan.radius(used, r)); at.minOf { (u, v) -> kotlin.math.hypot(u - x, v - y) } }
        check(near > 0.2f, "a ring's name keeps clear of ${o.size} phones (%.2f)".format(near))
    }
    check(JumboPlan.gap(emptyList(), 0.8f).let { it.second < -0.79f }, "with nobody there it stands at the top")
    // Live picture: a page only for somebody who stops at it.
    val g = JumboPlan.LiveGate(); val none = JumboPlan.Page.NONE; val runs = JumboPlan.Page.RUNNING; val waits = JumboPlan.Page.PAUSED
    check(g.step(0, true, false, true) == none && g.step(699, true, false, true) == none && g.step(700, true, false, true) == runs, "the page is made after 0.7 s at rest")
    check(g.step(800, true, true, true) == waits && g.step(5000, true, true, true) == waits && g.step(5010, true, false, true) == runs, "it waits during a swipe and goes on at once after it")
    check(g.step(6000, false, false, true) == waits && g.step(6599, false, true, true) == waits && g.step(6600, false, true, true) == none && g.step(6700, true, false, true) == none && g.step(7400, true, false, true) == runs, "out of view it goes after 0.6 s, and coming back begins anew")
    check(g.step(7500, true, false, false) == none, "a reason to keep still takes it away at once")
    val past = JumboPlan.LiveGate(); check((0L..6000L step 100).all { past.step(it, it % 1000 < 600, false, true) == none } && (0L..5000L step 100).all { JumboPlan.LiveGate().step(it, false, false, true) == none }, "swiping past never makes one, nor does a preview, which is never in view")
    check(JumboPlan.whyStill(false, false, true, true, true) == null && JumboPlan.whyStill(false, false, true, true, null) == null, "nothing in its way: no reason given")
    val whys = listOf(JumboPlan.whyStill(true, true, false, false, false), JumboPlan.whyStill(false, true, false, false, false), JumboPlan.whyStill(false, false, false, false, false), JumboPlan.whyStill(false, false, true, false, false), JumboPlan.whyStill(false, false, true, true, false))
    check(whys.all { it != null && it.length < 60 && "error" !in it.lowercase() } && whys.distinct().size == 5, "five reasons to keep still, each in one line of its own")
    check(JumboPlan.rows(listOf("hats", "kick", "bass", "vocals")) == listOf(3, 0, 1, 2) && JumboPlan.rows(listOf("low", "middle", "high")) == listOf(0, 1, 2) && JumboPlan.rows(listOf("x", "kick")) == listOf(1, 0), "low sounds stand low, and one it doesn't know stands on top")
    // The world from where you stand.
    val pole = JumboPlan.world(51.48, 0.0, 90.0, 0.0); val sydney = JumboPlan.world(51.48, 0.0, -33.87, 151.21); val back = JumboPlan.world(51.48, 0.0, -51.48, 180.0)
    check(kotlin.math.abs(pole.first) < 1e-4 && kotlin.math.abs(pole.second + (90 - 51.48) / 180) < 1e-4, "from Greenwich the north pole is straight up, 38.52 degrees off")
    check(kotlin.math.abs(kotlin.math.hypot(sydney.first, sydney.second) * 20015 - 16990) < 60, "Sydney is 17,000 km from Greenwich")
    check(JumboPlan.world(51.48, 0.0, 51.48, 0.0) == (0f to 0f) && kotlin.math.abs(kotlin.math.hypot(back.first, back.second) - 1f) < 1e-3, "here is the middle, the other side of the Earth the rim")
    check(JumboPlan.way(0, 100_000_000L, 20) == 0f && JumboPlan.way(1_000_000_000L, 100_000_000L, 20) == 1f && kotlin.math.abs(JumboPlan.way(1_500_000_000L, 100_000_000L, 20) - 0.5f) < 1e-4 && JumboPlan.way(2_100_000_000L, 100_000_000L, 20) < 0 && JumboPlan.way(5, -1, 20) < 0, "an answer of 100 ms takes 2 s there and back, then rests")
}

fun testPoster() {
    println("the poster for your own station")
    val p = Poster("Quiet Test", "By the sea", "Kits Beach", "Sat 2 Jan", "20:00", true, true, "rust · grape · mole", "brocast://station/" + "a".repeat(64))
    check(PosterPlan.bring(p) == "Bring your phone, and headphones or a small speaker." && PosterPlan.bring(p.copy(speaker = false)) == "Bring your phone and headphones." &&
        PosterPlan.bring(p.copy(headphones = false)) == "Bring your phone and a small speaker." && PosterPlan.bring(p.copy(headphones = false, speaker = false)) == "Bring your phone.", "what to bring, in a sentence")
    check(PosterPlan.things(p) == listOf("your phone", "headphones", "or a small speaker") && PosterPlan.things(p.copy(headphones = false)) == listOf("your phone", "a small speaker"), "and beside its drawings")
    val c = PosterPlan.caption(p)
    check(c.contains("Kits Beach\nSat 2 Jan, 20:00") && c.contains("Quiet Test\nBy the sea") && c.contains(p.link) && c.contains("rust · grape · mole"), "the words to post with it")
    check(!PosterPlan.caption(p.copy(place = " ", line = "")).contains("\n\n\n"), "no gap where there's no place")
    val m = { t: String -> t.length * 10f }
    check(PosterPlan.wrap("one two three four", 90f, 3, m) == (listOf("one two", "three", "four") to true), "lines break between words")
    check(PosterPlan.wrap("one two three four", 90f, 2, m) == (listOf("one two", "three…") to false), "what's left over ends in dots")
    check(PosterPlan.wrap("abcdefghijkl", 50f, 3, m) == (listOf("abcde", "fghij", "kl") to false), "a word too long for a line is broken")
    val sizes = listOf(100f, 80f, 60f, 40f, 20f); val mz = { t: String, z: Float -> t.length * z * .5f }
    val f = PosterPlan.fit("Quiet Test", 260f, 400f, 1f, 3, sizes, mz)
    check(f.size == 100f && f.lines == listOf("Quiet", "Test"), "the name as large as it goes")
    var bad = 0
    val r = java.util.Random(5)
    repeat(3000) {
        val t = (1..1 + r.nextInt(8)).joinToString(" ") { "x".repeat(1 + r.nextInt(14)) }; val w = 100f + r.nextInt(900); val h = 60f + r.nextInt(600)
        val g = PosterPlan.fit(t, w, h, 1f, 3, sizes, mz)
        if (g.lines.size > 3 || g.lines.any { mz(it, g.size) > w + .01f && it.length > 1 } || (g.lines.size > 1 && g.lines.size * g.size > h + .01f)) bad++
        if (g.whole && g.lines.joinToString(" ") != t) bad++
    }
    check(bad == 0, "3000 names fit their place, whole or with dots ($bad don't)")
    val z = java.util.TimeZone.getTimeZone("America/Edmonton"); val cal = java.util.Calendar.getInstance(z)
    fun at(d: Int, h: Int, mi: Int) = java.util.Calendar.getInstance(z).apply { clear(); set(2026, 11, d, h, mi) }.timeInMillis
    check(PosterPlan.firstTime(at(27, 12, 0), 0, cal) == at(27, 20, 0) && PosterPlan.firstTime(at(27, 19, 30), 0, cal) == at(28, 20, 0) && PosterPlan.firstTime(at(27, 12, 0), at(27, 12, 9), cal) == at(27, 12, 9), "the time to begin with")
}

/** Events: kept as text, sorted, and read in their own time zone. */
fun testMyEvents() {
    println("events")
    val k = "a".repeat(64); val z = "America/Edmonton"; val l = java.util.Locale.UK
    fun at(d: Int, h: Int, mi: Int, zone: String = z, mo: Int = 11) = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone(zone)).apply { clear(); set(2026, mo, d, h, mi) }.timeInMillis
    val e = StationEvent(7, k, "Beach night", "Kits Beach", at(28, 20, 0), at(28, 23, 0), z, true, false)
    val r = java.util.Random(9); val odd = "\\\t\n\r\u0000\u2028\u0085|,-\"'“é中\uD83C\uDFB6\uD83C n"
    val many = (1..2000L).map { i -> fun t(n: Int) = String(CharArray(r.nextInt(n)) { odd[r.nextInt(odd.length)] })
        e.copy(id = i, name = t(60), place = t(80), endMs = if (i % 2 == 0L) null else e.endMs, headphones = i % 3 == 0L, speaker = i % 5 == 0L, photo = if (i % 4 == 0L) i * 1_000_003 else 0L) }
    check(EventPlan.read(String(EventPlan.write(many).toByteArray(), Charsets.UTF_8)) == many, "2000 events with any letters come back as they were")
    val good = EventPlan.write(listOf(e)); val bad = listOf("", "nonsense", good.trim().replace(k, "xyz"), good.trim() + "\t1\t1", good.trim().replace("Kits", "\\u12"), good.trim().replaceFirst("7", "-7"), good.trim().replace("${e.endMs}", "5"), good.trim().dropLast(30))
    check(EventPlan.read(bad.joinToString("\n") + "\n" + good) == listOf(e) && EventPlan.read(null).isEmpty(), "a spoiled line is left out, and only that")
    val was = "7\t$k\t${e.startMs}\t${e.endMs}\t$z\t1\t0\tBeach night\tKits Beach\n"; val pic = e.copy(photo = 1_798_000_000_000L)
    check(good == was && EventPlan.read(was) == listOf(e) && EventPlan.read(EventPlan.write(listOf(pic))) == listOf(pic), "an event kept before there were photos is read as it was, and one with a photo comes back with it")
    check(EventPlan.read(listOf("x", "", "-5", "0").joinToString("") { good.trim().replaceFirst("7", "${9 + it.length}") + "\t$it\n" }).let { it.isNotEmpty() && it.all { p -> p.photo == 0L } }, "a spoiled photo mark is an event without a photo")
    check(EventPlan.photoFile(e) == null && EventPlan.photoFile(pic) == "7-1798000000000.jpg" && EventPlan.newPhoto(0, 50) == 50L && EventPlan.newPhoto(90, 50) == 91L, "each photo has a file of its own")
    check("Kits" !in "$e" && "Beach" !in "$e", "the name and the place don't show in a log")
    check(EventPlan.typed("a\nb", 60) == "a b" && EventPlan.typed("x".repeat(99), EventPlan.PLACE_MAX).length == 80 && EventPlan.typed("x".repeat(59) + "\uD83C\uDFB6", EventPlan.NAME_MAX) == "x".repeat(59), "typed on one line, and never cut through a letter")
    check(EventPlan.endAt(at(28, 20, 0), 23 * 60, z) == at(28, 23, 0) && EventPlan.endAt(at(28, 20, 0), 2 * 60, z) == at(29, 2, 0) && EventPlan.endAt(at(28, 20, 0), 20 * 60, z) == at(29, 20, 0) && EventPlan.endAt(at(31, 22, 0), 60, z) == at(32, 1, 0), "an end no later than the start is on the next day")
    check((0 until 1440 step 7).all { m -> val s = at(24, 21, 30, "Europe/London", 9); EventPlan.endAt(s, m, "Europe/London").let { it > s && it - s <= 25 * 3_600_000L && EventPlan.minuteOfDay(it, "Europe/London") == m } }, "also on the night the clocks change")
    val now = at(28, 12, 0); val late = e.copy(id = 8, startMs = at(30, 20, 0), endMs = null); val on = e.copy(id = 9, startMs = at(28, 7, 0), endMs = null); val old = e.copy(id = 10, startMs = at(20, 20, 0), endMs = at(20, 21, 0)); val done = e.copy(id = 11, startMs = at(28, 5, 0), endMs = null)
    check(EventPlan.sorted(listOf(old, late, done, e, on), now).let { (n, p) -> n.map { it.id } == listOf(9L, 7L, 8L) && p.map { it.id } == listOf(11L, 10L) }, "the next one first, then the past, the latest first")
    check(EventPlan.put(listOf(e, late), e.copy(name = "New")).map { it.id to it.name } == listOf(8L to "Beach night", 7L to "New") && EventPlan.without(listOf(e, late), 7) == listOf(late) && EventPlan.newId(listOf(e, late), 3) == 9L, "changed, taken out, and a number of its own")
    check(EventPlan.hours(e, l) == "20:00 to 23:00" && EventPlan.hours(late, l) == "20:00" && EventPlan.day(e.startMs, z, l) == "Mon 28 Dec" && EventPlan.day(e.startMs, "Asia/Tokyo", l) == "Tue 29 Dec", "its times are those of its own zone")
    check(EventPlan.entry(true, false) == "Your events" && EventPlan.entry(false, true) == "Make an event" && EventPlan.entry(false, false) == "Make an event with this station", "the way in")
}

/** Posting: what each app gets, and which of its screens. */
fun testPosting() {
    println("posting an event")
    val z = "America/Edmonton"; val e = StationEvent(7, "a".repeat(64), "Beach night", "Kits Beach", 1_798_513_200_000L, 1_798_524_000_000L, z, true, true)
    fun poster(x: StationEvent) = EventPlan.poster(x, "Quiet Test", "By the sea", "rust · grape", "brocast://station/" + x.key, java.util.Locale.UK)
    val p = poster(e); val plain = poster(e.copy(name = " ")); val c = PosterPlan.caption(p)
    check(PosterPlan.big(p) == "Beach night" && PosterPlan.under(p) == "Quiet Test" && PosterPlan.big(plain) == "Quiet Test" && PosterPlan.under(plain) == "By the sea", "the event's name is the largest, with the station under it")
    check(c.startsWith("Beach night\nQuiet Test\n\nKits Beach\n${p.day}, ${p.hour}\n\n") && "pick “Quiet Test”" in c && PosterPlan.steps(p)[1].contains("“Quiet Test”"), "the steps still name the station")
    check(PosterPlan.shrink(60f, 30f, 900f) { it * 10 } == 60f && PosterPlan.shrink(60f, 30f, 450f) { it * 10 } == 45f && PosterPlan.shrink(60f, 30f, 10f) { it * 10 } == 30f, "a long time is set smaller to fit")
    val drawn = listOf(PosterLook.RINGS to 0, PosterLook.COLOUR to 0)
    check(PosterPlan.looks(false, emptyList()) == drawn && PosterPlan.looks(true, emptyList()) == listOf(PosterLook.PHOTO to PosterPlan.EVENT) + drawn, "its own photo comes first, for any station")
    check(PosterPlan.looks(true, (0..6).toList()).map { it.second } == listOf(PosterPlan.EVENT, 0, 1, 2, 3, 0, 0) && PosterPlan.looks(false, listOf(0, 2)) == listOf(PosterLook.PHOTO to 0, PosterLook.PHOTO to 2) + drawn, "then the station's pictures, four at most")
    // On a white photo: how far the words stand out (3 is enough for large ones, 4.5 for small).
    fun lin(v: Double) = if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
    fun under(l: List<Pair<Float, Float>>, y: Float): Double { val i = l.indexOfLast { it.first <= y }.coerceAtMost(l.size - 2); val (a, b) = l[i] to l[i + 1]; val f = if (b.first > a.first) (y - a.first) / (b.first - a.first) else 1f; val s = a.second + (b.second - a.second) * f; return lin(1.0 - s * .955) }
    fun far(ink: Double, l: List<Pair<Float, Float>>, y: Float) = (ink + .05) / (under(l, y) + .05)
    val shades = (0..60).map { n -> val name = .13f + n * .005f; name to PosterPlan.shade(.083f, name, .45f, .72f) }
    check(shades.all { (name, l) -> l.zipWithNext().all { (a, b) -> b.first >= a.first } && l.last().first == 1f && far(1.0, l, 0.06f) >= 4.5 && (0..100).all { far(1.0, l, name + (1f - name) * it / 100f) >= 4.5 } && (45..60).all { far(.38, l, it / 100f) >= 3 } }, "the words can be read on a white sky, whatever the length of the name")
    fun s(a: String, vararg n: String) = n.map { PostPlan.Screen(a, "$a.x.$it") }
    val ig = "com.instagram.android"; val both = s(ig, "DirectShareHandlerActivity", "ShareHandlerActivity", "StoryShareHandlerActivity")
    check(PostPlan.choose(PostTarget.INSTAGRAM_STORY, both, setOf(ig)) == (ig to "$ig.x.StoryShareHandlerActivity") && PostPlan.choose(PostTarget.INSTAGRAM_POST, both, setOf(ig)) == (ig to "$ig.x.ShareHandlerActivity"), "a story and a post each go to their own screen")
    check(PostPlan.choose(PostTarget.INSTAGRAM_POST, both.take(1), setOf(ig)) == (ig to null) && PostPlan.choose(PostTarget.INSTAGRAM_POST, emptyList(), setOf(ig)) == (ig to null) && PostPlan.choose(PostTarget.INSTAGRAM_POST, both, emptySet()) == null, "without that screen the app itself, and nothing if it isn't here")
    val fb = PostTarget.FACEBOOK.packages; check(PostPlan.choose(PostTarget.FACEBOOK, s(fb[1], "Any"), setOf(fb[1])) == (fb[1] to null) && PostPlan.choose(PostTarget.FACEBOOK, s(fb[0], "Any") + s(fb[1], "Any"), fb.toSet())?.first == fb[0], "whichever of an app's editions is here")
    check(PostTarget.entries.filter { it.shape == PosterShape.STORY }.map { it.name } == listOf("INSTAGRAM_STORY", "TIKTOK") && PostTarget.entries.filter { !it.copies }.map { it.name } == listOf("INSTAGRAM_STORY"), "the shapes, and what's copied")
    val seen = java.io.File("android/app/src/main/AndroidManifest.xml").readText().substringAfter("<queries>").substringBefore("</queries>")
    check(PostTarget.entries.flatMap { it.packages }.all { "\"$it\"" in seen }, "Android lets Brocast see each of the apps")
    check(PostForm.entries.map { it.label } == listOf("Meetup", "Nomads.com", "Facebook event") && PostForm.entries.map { it.url } == listOf("https://www.meetup.com/", "https://nomads.com/meetups", "https://www.facebook.com/events/create/") && "Host a meetup" in PostForm.NOMADS.how && "Telegram" in PostForm.NOMADS.how && "nomads" !in seen, "three sites with forms of their own, by their addresses")
    check(PostPlan.fields(p).map { it.first } == listOf("Name", "When", "Place", "Description") && PostPlan.fields(p)[0].second == "Beach night" && PostPlan.fields(p)[2].second == "Kits Beach" && PostPlan.fields(p)[3].second.let { it.startsWith("Quiet Test\n\nBring") && p.link in it } && PostPlan.fields(plain)[0].second == "Quiet Test", "each part to copy")
    check(PostPlan.title(p) == "Beach night · Quiet Test · ${p.day}, ${p.hour} · Kits Beach" && PostPlan.title(plain).startsWith("Quiet Test · ${p.day}") && PostPlan.title(p.copy(title = "x".repeat(400))).length == 300, "a title for Reddit")
    val said = PostTarget.entries.flatMap { listOf(it.label, it.what) } + PostForm.entries.flatMap { listOf(it.label, it.how) } + listOf(PostPlan.PRESS, PostPlan.ABSENT, PostPlan.COPIED, EventPlan.WHAT, EventPlan.LIST)
    check(said.none { Regex("(?i)\\b(error|keys?|mesh|peers?)\\b").containsMatchIn(it) }, "plain words only")
}

/** The sharing tile: its steps, how far a pull goes, where the strips stand, the shade, and what's kept. */
fun testDesigns() {
    println("designs: posts, stories, posters and stickers")
    val e = StationEvent(7, "a".repeat(64), "Low Tide", "English Bay, by the log with the blue flag", 1_798_513_200_000L, 1_798_524_000_000L, "America/Vancouver", true, true); val l = java.util.Locale.UK
    fun poster(x: StationEvent) = EventPlan.poster(x, "Quiet Test", "By the sea", "", "brocast://station/" + x.key, l)
    val day = EventPlan.parts(e.startMs, e.zone, l)
    check(day.day.toInt() in 1..31 && day.week.length > 3 && day.month.length > 2, "the day in three words")
    // Every design on every sheet, with the longest words there are: each stands on the sheet, clear of its edges, of the code and of each other.
    val long = e.copy(name = "An extraordinarily long evening of listening together by sea", place = "The far end of the third beach, past the concession stand and the old pier"); val f = { t: String, z: Float, w: Int -> t.length * z * (.5f + w / 10000f) }
    val sheets = Paper.entries.map { DesignPlan.sheet(DesignKind.POSTER, it) } + listOf(DesignKind.POST, DesignKind.STORY, DesignKind.STICKER).map { DesignPlan.sheet(it) } + DesignPlan.sheet(DesignKind.STICKER, round = true)
    val bad = ArrayList<String>(); var n = 0
    val sets = (0 until 16).map { b -> DesignPart.entries.filter { b shr it.ordinal and 1 == 1 }.toSet() }
    for (on in sheets) for (layout in DesignLayout.entries) for (ground in DesignGround.entries) for (parts in sets) for (size in 0..2) for (x in listOf(e, long, e.copy(name = "", place = ""))) for (line in listOf("", "Bring a blanket, a friend and something warm to drink, the wind turns at nine")) {
        n++; val d = Design("PHOTO", "x", layout, ground, parts, size = size, line = line); val all = DesignPlan.lay(poster(x), day, d, on, 0x7CC8FF, true, f); val w = all.filterIsInstance<DesignPiece.Words>(); val code = all.filterIsInstance<DesignPiece.Code>()
        fun why() = "$layout $ground $parts $size ${on.kind} round=${on.round} h=${on.h.toInt()} long=${x === long} line=${line.isNotEmpty()}"
        if (w.isEmpty() || all.first() !is DesignPiece.Picture || (code.size == 1) != (DesignPart.CODE in parts)) bad.add("parts: " + why())
        if (w.any { it.x < on.side - it.size * .041f || it.x + it.wide > on.w - on.side + 1f }) bad.add("sides: " + why())
        val tops = w.map { it.y - it.size * .75f to it.y + it.size * .05f }
        if (tops.minOf { it.first } < on.top - 12f || tops.maxOf { it.second } > on.h - on.foot + 2f) bad.add("edges: " + why())
        if (w.indices.any { a -> w.indices.any { b -> a < b && tops[a].second > tops[b].first + 1f && tops[b].second > tops[a].first + 1f } }) bad.add("words on words: " + why())
        if (code.any { c -> c.x < on.side - 1f || c.x + c.side > on.w - on.side + 1f || c.y < on.top || c.y + c.side > on.h - on.foot + 1f || w.indices.any { i -> w[i].x + w[i].wide > c.x && w[i].x < c.x + c.side && tops[i].second > c.y && tops[i].first < c.y + c.side } }) bad.add("the code: " + why())
    }
    check(bad.isEmpty(), "$n pictures: nothing runs off, or over anything else. ${bad.size}: ${bad.groupBy { it.substringBefore(" ", "") + it.substringAfter(": ").substringBefore(" ") + it.substringAfter("] ").drop(2).substringBefore(" round") }.map { it.key + " " + it.value.size }.take(12)} ${bad.take(4)}")
    // Which one is in use.
    val mine = DesignPlan.copy(DesignPlan.READY[2], emptyList(), 50); val two = DesignPlan.copy(DesignPlan.READY[2], listOf(mine), 50)
    check(mine.id == "u50" && mine.own && mine.name == "My ticket" && two.id == "u51" && two.name == "My ticket 2" && DesignPlan.copy(mine, listOf(mine), 9).name == "My ticket 2" && !DesignPlan.READY[0].own, "a copy is the listener's own, with a name of its own")
    check(DesignPlan.inUse(null, DesignKind.POST, emptyList(), true).id == "PHOTO" && DesignPlan.inUse(null, DesignKind.STORY, emptyList(), false).id == "RINGS" && DesignPlan.inUse("PHOTO", DesignKind.POST, emptyList(), false).id == "RINGS" && DesignPlan.inUse("u50", DesignKind.POST, listOf(mine), false) == mine && DesignPlan.inUse("u50", DesignKind.POSTER, emptyList(), true).id == "PAPER", "the picked one, and the usual one where it's gone")
    check(DesignPlan.READY.map { it.id }.distinct().size == DesignPlan.READY.size && DesignKind.entries.all { k -> listOf(true, false).all { ph -> DesignPlan.usual(k, ph) in DesignPlan.ready(ph).map { it.id } } } && DesignPlan.put(listOf(mine, two), mine.copy(name = "x")).map { it.name } == listOf("x", "My ticket 2") && DesignPlan.put(listOf(mine), two).first() == two, "those that come with it; a new one first, a changed one where it was")
    // The photo.
    val rnd = java.util.Random(4); var ok = true
    repeat(4000) { val w = 200 + rnd.nextInt(3000); val h = 200 + rnd.nextInt(3000); val shape = .4f + rnd.nextFloat() * 1.5f; var d = mine
        repeat(5) { d = DesignPlan.moved(d, rnd.nextFloat() * 2 - 1, rnd.nextFloat() * 2 - 1, .5f + rnd.nextFloat() * 2, w, h, shape); val c = DesignPlan.crop(w, h, shape, d)
            ok = ok && c[0] >= 0 && c[1] >= 0 && c[0] + c[2] <= w + .5f && c[1] + c[3] <= h + .5f && abs(c[2] / c[3] - shape) < .01f && d.zoom in 1f..4f } }
    check(ok && DesignPlan.moved(mine.copy(zoom = 2f), .1f, 0f, 1f, 1000, 1000, 1f).x == .45f, "moved and drawn closer, the photo always fills the picture, and goes with the finger")
    // Paper.
    check(Paper.entries.all { p -> DesignPlan.STICKERS.all { z -> val g = DesignPlan.grid(p, z); g.x >= 6f && g.y >= 6f && g.x + g.across * g.step - 4f <= p.w - 6f && g.y + g.down * g.step - 4f <= p.h - 6f } } && DesignPlan.grid(Paper.A4, 50f).count == 15 && DesignPlan.grid(Paper.A4, 95f).count == 4 && DesignPlan.paperIn("ca") == Paper.LETTER && DesignPlan.paperIn("NL") == Paper.A4, "the stickers stand on the paper, clear of the edge a printer can't reach")
    // What was posted.
    val log = listOf(Posted(7, ShareApp.REDDIT, DesignKind.POST, "TICKET", 100), Posted(7, ShareApp.MEETUP, null, null, 200), Posted(8, ShareApp.REDDIT, DesignKind.POST, "u50", 300), Posted(7, ShareApp.REDDIT, DesignKind.POST, "u9", 400))
    check(DesignPlan.postsOf(log, 7, ShareApp.REDDIT).size == 2 && DesignPlan.undo(log, 7, ShareApp.REDDIT) == log.take(3) && DesignPlan.undo(log, 9, ShareApp.REDDIT) == log && DesignPlan.history(log.take(1), emptyList()) { "Sat" } == "Posted. On Sat, with “Ticket”." && DesignPlan.history(DesignPlan.postsOf(log, 7, ShareApp.REDDIT), emptyList()) { "Sat" } == "Posted 2 times. Last on Sat.", "how often, when and with which; one that wasn't out is taken back")
    // Kept.
    val odd = "\\\t\n|é中\uD83C\uDFB6"; val many = (1..500).map { i -> Design("u$i", odd + i, DesignLayout.entries[i % 5], DesignGround.entries[i % 4], sets[i % 16], if (i % 3 == 0) null else i * 30_000, rnd.nextFloat(), rnd.nextFloat(), 1f + rnd.nextFloat() * 3, i % 3, if (i % 2 == 0) "" else odd) }
    check(DesignPlan.read(DesignPlan.write(many)) == many && DesignPlan.read(null).isEmpty(), "500 designs come back as they were")
    val good = DesignPlan.write(listOf(mine)).trimEnd('\n'); val spoiled = listOf("", "x", good.replace("u50", "PHOTO"), good.replace("TICKET", "?"), good + "\t1", good.replace("\t0.5\t", "\t7\t"), good.replace("\t1.0\t", "\tNaN\t"))
    check(DesignPlan.read((spoiled + good).joinToString("\n")) == listOf(mine), "a spoiled line is left out, and only that")
    val picks = mapOf((7L to DesignKind.POST) to "TICKET", (7L to DesignKind.STICKER) to "u50")
    check(DesignPlan.readPosts(DesignPlan.writePosts(picks, log)) == (picks to log) && DesignPlan.readPosts("pick\t7\tPOST\t../x\npost\t7\tMYSPACE\tPOST\t-\t5\npost\t7\tREDDIT\tPOST\t-\t0") .let { it.first.isEmpty() && it.second.isEmpty() }, "what's in use and what was posted, too")
}

fun testSharing() {
    println("sharing an event, app by app")
    val post = ShareShape.POST; val story = ShareShape.STORY; val event = ShareShape.EVENT; val site = listOf(ShareStep.NAME, ShareStep.WHEN, ShareStep.PLACE, ShareStep.WORDS, ShareStep.UP)
    check(SharePlan.steps(ShareApp.INSTAGRAM, post) == listOf(ShareStep.PICTURE, ShareStep.WORDS, ShareStep.UP) && SharePlan.steps(ShareApp.TIKTOK, story) == SharePlan.steps(ShareApp.FACEBOOK, post) && SharePlan.steps(ShareApp.INSTAGRAM, story) == listOf(ShareStep.PICTURE, ShareStep.UP) && SharePlan.steps(ShareApp.OTHER, post) == listOf(ShareStep.PICTURE, ShareStep.UP) &&
        SharePlan.steps(ShareApp.REDDIT, post) == listOf(ShareStep.PICTURE, ShareStep.TITLE, ShareStep.UP) && SharePlan.steps(ShareApp.FACEBOOK, event) == site && SharePlan.steps(ShareApp.MEETUP, post) == site && SharePlan.steps(ShareApp.NOMADS, post) == site, "the steps of each app")
    fun shape(a: ShareApp, s: ShareAt, has: Boolean = true) = SharePlan.shape(a, s, has)
    check(shape(ShareApp.INSTAGRAM, ShareAt()) == post && shape(ShareApp.INSTAGRAM, ShareAt(shape = story)) == story && shape(ShareApp.INSTAGRAM, ShareAt(shape = event)) == post && shape(ShareApp.TIKTOK, ShareAt()) == story && shape(ShareApp.FACEBOOK, ShareAt(shape = post), false) == event && shape(ShareApp.REDDIT, ShareAt(shape = story)) == post, "the shape: the one picked if the app has it; without its app Facebook only has events")
    check(ShareApp.entries.filter { SharePlan.absent(it, false) } == listOf(ShareApp.INSTAGRAM, ShareApp.TIKTOK, ShareApp.REDDIT) && ShareApp.entries.none { SharePlan.absent(it, true) }, "what needs its app")
    check(SharePlan.kind(ShareApp.INSTAGRAM, story) == DesignKind.STORY && SharePlan.kind(ShareApp.INSTAGRAM, post) == DesignKind.POST && SharePlan.kind(ShareApp.TIKTOK, story) == DesignKind.STORY && SharePlan.kind(ShareApp.OTHER, post) == DesignKind.POST && SharePlan.kind(ShareApp.FACEBOOK, event) == null && SharePlan.kind(ShareApp.MEETUP, post) == null, "which design each takes")
    check(SharePlan.next(ShareApp.REDDIT, post, ShareAt(SharePlan.OUT), false) == ShareAt(1) && SharePlan.action(ShareApp.REDDIT, post, SharePlan.OUT, false) == "Post it again" && SharePlan.state(ShareApp.REDDIT, post, ShareAt(), true, 3) == "Posted 3 times" && SharePlan.state(ShareApp.REDDIT, post, ShareAt(2), true, 3) == "Title next" && SharePlan.count(emptyMap(), setOf(ShareApp.REDDIT), setOf(ShareApp.REDDIT)).first == 1, "one that's out can be posted again, as often as they like, and stays out meanwhile")
    // Every way through, there and back.
    check(ShareApp.entries.all { a -> listOf(true, false).all { has -> SharePlan.shapes(a, has).ifEmpty { listOf(shape(a, ShareAt())) }.all { z ->
        val n = SharePlan.steps(a, z).size; var s = SharePlan.next(a, z, ShareAt(left = true), false); var ok = s == ShareAt(1); val lit = ArrayList<Float>()
        repeat(n) { lit.add(SharePlan.lit(a, z, s.at)); ok = ok && SharePlan.step(a, z, s.at) == SharePlan.steps(a, z)[it]; s = SharePlan.next(a, z, s, true) }
        ok = ok && SharePlan.isOut(s) && lit == List(n) { it / n.toFloat() } && SharePlan.lit(a, z, s.at) == 1f && SharePlan.step(a, z, s.at) == null
        s = SharePlan.back(a, z, s, false); ok = ok && SharePlan.step(a, z, s.at) == ShareStep.UP
        repeat(n) { s = SharePlan.back(a, z, s, true) }; ok && s.at == 0 && SharePlan.back(a, z, s, true) == s && SharePlan.back(a, z, s, false).left && SharePlan.back(a, z, SharePlan.back(a, z, s, false), false) == s
    } } }, "each app: opened, step by step to out, lit by its share, and back again; at rest it's left out and brought back")
    check(SharePlan.next(ShareApp.MEETUP, post, ShareAt(3), false) == ShareAt(3), "opened again it goes on where it was")
    fun leaves(a: ShareApp, z: ShareShape) = SharePlan.steps(a, z).indices.map { SharePlan.leaves(a, z, it + 1, true) }
    check(leaves(ShareApp.INSTAGRAM, post) == listOf(false, true, false) && leaves(ShareApp.INSTAGRAM, story) == listOf(true, false) && leaves(ShareApp.REDDIT, post) == listOf(false, true, false) && leaves(ShareApp.NOMADS, post) == listOf(true, true, true, true, false) && !SharePlan.leaves(ShareApp.NOMADS, post, 2, false), "which pulls open another app")
    check(SharePlan.need(true) == .42f && SharePlan.need(false) == .26f && SharePlan.rubber(2000f) in 43.9f..44f && SharePlan.rubber(-2000f) in -44f..-43.9f && SharePlan.rubber(0f) == 0f, "how far a pull has to go, and how little one gives that can't")
    // The strips.
    val none = List(7) { false }; fun strips(left: List<Boolean>, open: Int?, room: Float) = SharePlan.strips(left, open, 390f, 186f, room, 64f, 12f)
    fun whole(l: List<ShareStrip>, room: Float) = l.first().top == 186f && l.zipWithNext().all { (a, b) -> abs(a.top + a.high - b.top) < .01f } && abs(l.last().top + l.last().high - 186f - room) < .01f && l.all { it.x == 0f && it.wide == 390f }
    check(strips(none, null, 588f).let { l -> whole(l, 588f) && l.all { abs(it.high - 84f) < .01f && it.row == it.high } }, "at rest all seven are as high as each other")
    check(strips(none.mapIndexed { i, _ -> i == 1 || i == 4 }, null, 588f).let { l -> whole(l, 588f) && l[1].high == 44f && l[4].high == 44f && l[0].high == 100f }, "the ones left out are thin")
    check(strips(none, 2, 720f).let { l -> whole(l, 720f) && l[2].high == 648f && l[2].row == 64f && l.filterIndexed { i, _ -> i != 2 }.all { it.high == 12f } }, "the open one has the screen, the others are bars")
    check((100..900).all { r -> listOf(none, none.map { true }, none.mapIndexed { i, _ -> i % 2 == 0 }).all { l -> strips(l, null, r.toFloat()).all { it.high >= SharePlan.THIN } } }, "never less than a finger, whatever the room")
    check(strips(none, null, 240f).let { l -> l.take(4).all { it.x == 0f } && l.drop(4).all { it.x == 195f && it.wide == 195f } && l[3].top + l[3].high <= 426.01f && l.all { it.high == 60f } } && strips(none, null, 322f).all { it.x == 0f && it.high == 46f }, "half a screen: 46 each, and in two columns where there's less")
    // The counts.
    val all = ShareApp.entries.toSet(); val here = all - ShareApp.TIKTOK; val out = ShareAt(SharePlan.OUT); val some = mapOf(ShareApp.REDDIT to out, ShareApp.MEETUP to ShareAt(3))
    check(SharePlan.count(some, here) == 1 to 6 && SharePlan.countWord(1 to 6) == "1 of 6 out" && SharePlan.countWord(SharePlan.count(emptyMap(), all)) == "None of 7 out yet" && SharePlan.count(emptyMap(), emptySet()) == 0 to 4, "how many are out, of those that are here")
    val done = here.associateWith { out } + (ShareApp.NOMADS to ShareAt(left = true))
    check(SharePlan.whole(SharePlan.count(done, here)) && SharePlan.wholeWord(SharePlan.count(done, here).first) == "Out in 5 places" && !SharePlan.whole(SharePlan.count(done, all)) && !SharePlan.whole(SharePlan.count(some, here)) && !SharePlan.whole(SharePlan.count(all.associateWith { ShareAt(left = true) }, all)), "the photo stands whole when every app that's here and not left out is out")
    // The words.
    check(SharePlan.talk(ShareApp.INSTAGRAM, post, ShareAt(), true) == "Instagram, Not started" && SharePlan.talk(ShareApp.TIKTOK, story, ShareAt(), false) == "TikTok, Not on this phone" && SharePlan.talk(ShareApp.MEETUP, post, ShareAt(3), true) == "Meetup, Place next" && SharePlan.talk(ShareApp.REDDIT, post, out, true) == "Reddit, Posted" && SharePlan.talk(ShareApp.OTHER, post, ShareAt(left = true), true) == "Another app, Left out", "what a screen reader says of a strip")
    check(SharePlan.action(ShareApp.INSTAGRAM, post, 1, true) == "Next, the words" && SharePlan.action(ShareApp.INSTAGRAM, post, 2, true) == "Copy the words, open Instagram" && SharePlan.action(ShareApp.INSTAGRAM, story, 1, true) == "Open Instagram" && SharePlan.action(ShareApp.OTHER, post, 1, true) == "Open the list" && SharePlan.action(ShareApp.MEETUP, post, 0, false) == "The name" && SharePlan.action(ShareApp.REDDIT, post, 3, true) == "It’s out", "what a pull does, in words")
    val e = StationEvent(7, "a".repeat(64), "Low Tide", "English Bay", 1_798_513_200_000L, null, "America/Vancouver", true, false); val p = EventPlan.poster(e, "Tidal", "", "", "brocast://station/x", java.util.Locale.UK)
    check(SharePlan.bring(p) == "Bring a phone and headphones" && SharePlan.bring(p.copy(speaker = true)) == "Bring a phone, and headphones or a small speaker" && SharePlan.bring(p.copy(headphones = false)) == "Bring a phone" && SharePlan.find(p) == "Get Brocast, then find “Tidal”", "what stands at the picture's foot")
    val said = ShareApp.entries.flatMap { a -> listOf(post, story, event).flatMap { z -> SharePlan.steps(a, z).flatMapIndexed { i, s -> listOfNotNull(SharePlan.action(a, z, i + 1, true), SharePlan.said(a, z, s), s.label) } } } + listOf(SharePlan.UP, SharePlan.PULL, SharePlan.NONE, SharePlan.NAME)
    check(said.none { Regex("(?i)\\b(error|keys?|mesh|peers?)\\b").containsMatchIn(it) }, "plain words only")
    // White words on a white photo.
    fun lin(v: Double) = if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
    fun dark(l: List<Pair<Float, Float>>, y: Float): Float { val i = l.indexOfLast { it.first <= y }.coerceIn(0, l.size - 2); val (a, b) = l[i] to l[i + 1]; return if (b.first > a.first) a.second + (b.second - a.second) * (y - a.first) / (b.first - a.first) else b.second }
    fun far(l: List<Pair<Float, Float>>, y: Float) = 1.05 / (lin(1.0 - dark(l, y) * .955) + .05)
    check((10..60).all { t -> (62..95).all { f -> val top = t / 100f; val foot = f / 100f; val l = SharePlan.shade(top, foot); l.zipWithNext().all { (a, b) -> b.first >= a.first } && (0..50).all { far(l, top * it / 50f) >= 4.5 && far(l, foot + (1f - foot) * it / 50f) >= 4.5 } } } && dark(SharePlan.shade(.3f, .85f), .6f) == 0f, "white words stand out 4.5 to 1 on a white photo, and between them it's as it was")
    // Kept.
    val kept = LinkedHashMap<Pair<Long, ShareApp>, ShareAt>(); for (id in 1L..40L) for ((i, a) in ShareApp.entries.withIndex()) kept[id to a] = ShareAt(listOf(0, 1, 2, 3, 4, 5, SharePlan.OUT)[(id.toInt() + i) % 7], (listOf(null) + ShareShape.entries)[(id.toInt() * 3 + i) % 4], (id + i) % 5 == 0L)
    check(SharePlan.read(SharePlan.write(kept)) == kept.filterValues { it != ShareAt() }, "it comes back as it was, without what never began")
    val good = "7\tREDDIT\t2\tPOST\tRINGS\t0"; val bad = listOf("", "nonsense", "$good\t1", good.replace("REDDIT", "MYSPACE"), good.replace("\t2\t", "\t7\t"), good.replace("\t2\t", "\t-1\t"), good.replace("POST", "?"), good.replace("RINGS", ""), good.dropLast(1) + "x", good.replaceFirst("7", "-7"), "x$good")
    check(SharePlan.read(bad.joinToString("\n") + "\n" + good) == mapOf((7L to ShareApp.REDDIT) to ShareAt(2, post)) && SharePlan.read(null).isEmpty(), "a spoiled line is left out, and only that")
    check(SharePlan.tidy(kept, setOf(3L, 9L)).keys.map { it.first }.distinct() == listOf(3L, 9L), "it goes with its event")
}

fun testOwnStation() {
    println("Own station")
    check(OwnStationPlan.names(listOf("Ana", "", "Bo", "Ana"), "Amber Fig Heron", "Low Water") == listOf("Ana Radio", "Amber Fig Heron FM", "Low Water"), "names from the artist played most, the nym and the first set")
    check(OwnStationPlan.names(emptyList(), null, "x".repeat(41)).isEmpty(), "no name that is too long")
    check((OwnStationPlan.TERMS_LINES + OwnStationPlan.TERMS_ASK + OwnStationPlan.TERMS_WHY).none { t -> Regex("(?i)\\b(mesh|keys?|error|copyright|licen[cs]e|liab\\w*|terms|hereby|shall)\\b").containsMatchIn(t) } && OwnStationPlan.TERMS_LINES.all { it.length < 110 }, "what's agreed to before a station goes out is in plain words")
    check(OwnStationPlan.crop(1000, 500, 1f, 0.5f, 0.5f).toList() == listOf(250, 0, 500, 500) && OwnStationPlan.crop(1000, 500, 1f, 0.9f, 0.1f).toList() == listOf(500, 0, 500, 500), "a crop goes to the point and stops at the edge")
    check(OwnStationPlan.crop(900, 1600, 16f / 9f, 0.5f, 0.38f).let { it[2] == 900 && it[3] == 506 && it[1] == 355 }, "a wide crop of a tall picture is round the point")
    run {
        val rnd = java.util.Random(7)
        check((0 until 5000).all { val w = 1 + rnd.nextInt(3000); val h = 1 + rnd.nextInt(3000); OwnStationPlan.CROPS.all { (_, cw, ch) -> val r = OwnStationPlan.crop(w, h, cw / ch.toFloat(), rnd.nextFloat(), rnd.nextFloat()); r[0] >= 0 && r[1] >= 0 && r[2] >= 1 && r[3] >= 1 && r[0] + r[2] <= w && r[1] + r[3] <= h } }, "every crop lies within its picture, whatever its size")
    }
    check(OwnStationPlan.lookAt(900, 1600).second < 0.5f && OwnStationPlan.lookAt(1600, 900) == (0.5f to 0.5f), "a tall picture is looked at in its upper part")
    for (l in listOf(listOf(7200L, 5400L, 7800L, 4800L, 7500L, 6600L), listOf(3600L), listOf(5L, 40_000L), List(200) { 60L + it }, List(24) { 3600L })) {
        val r = OwnStationPlan.ring(l); val ends = r.map { it.first + it.second }
        check(r.size == l.size && r.all { it.second > 0f } && ends.last() <= 360.01f && r.drop(1).indices.all { r[it + 1].first >= ends[it] }, "the order's ring: ${l.size} sets, each with a stretch, none over the next, once round")
    }
    check(OwnStationPlan.ring(listOf(3600, 7200)).let { it[1].second > 1.9f * it[0].second }, "the ring: twice as long, twice the stretch")
    check(OwnStationPlan.ring(emptyList()).isEmpty() && OwnStationPlan.ring(listOf(0, 0)).isEmpty(), "the ring: nothing to show without a length")
    check(OwnStationPlan.timesADay(37_200) == "about twice a day" && OwnStationPlan.timesADay(3600) == "about 24 times a day" && OwnStationPlan.timesADay(80_000) == "about once a day", "how often a round comes by")
    check(OwnStationPlan.beforeInviting(listOf()).second && OwnStationPlan.beforeInviting(listOf(3, 0)).second && !OwnStationPlan.beforeInviting(listOf(1, 1)).second && "2 other phones" in OwnStationPlan.beforeInviting(listOf(2, 4)).first, "a warning before people are invited to a station only one phone holds")
    check("Only this phone" in OwnStationPlan.heldSaid(listOf(0, 0)) && OwnStationPlan.heldSaid(listOf(3, 0)).startsWith("One set is only on this phone") && "only one other phone" in OwnStationPlan.heldSaid(listOf(1, 4)) && OwnStationPlan.heldSaid(listOf(2, 4)) == "Your music plays on even if this phone goes away.", "who holds the sets, in words")
    check(OwnStationPlan.nameFrom(" Quiet\n  Test\u202E\u200B ") == "Quiet Test" && OwnStationPlan.nameFrom("") == "" && OwnStationPlan.nameFrom("x".repeat(900)).length == 40 &&
        OwnStationPlan.nameFrom("\uD83C\uDF0A".repeat(50)).let { it.codePointCount(0, it.length) == 40 }, "a station's own name, made safe to show")
    check(OwnStationPlan.initials("Pier Nine") == "PN" && OwnStationPlan.initials("Low") == "LO" && OwnStationPlan.initials("") == "··", "the tile's letters")
    check(OwnStationPlan.needBytes(listOf(3600, 1800)) == 5400L * 20_000 * 2 + 3600L * 20_000, "room needed: two copies of each, and the longest once more")
    check(OwnStationPlan.order(listOf("b", "a"), listOf("a", "b")) == listOf("b", "a"), "this phone's own list is the order")
    check(OwnStationPlan.order(listOf("b", "a"), listOf("x", "a")) == listOf("x", "a", "b"), "with a co-host's sets: the station's order, what's new last")
    val palette = listOf(0xFF7070, 0x7CC8FF, 0x6BFFB8)
    val art = IntArray(100) { if (it < 60) 0x2060C0 else if (it < 90) 0xC02020 else 0x808080 }
    check(OwnStationPlan.colours(art, palette) == listOf(0x7CC8FF, 0xFF7070), "an artwork's colours, the most of it first, greys left out")
    check(OwnStationPlan.colours(IntArray(50) { 0x111111 }, palette).isEmpty(), "none from a black cover")
    val words = (1..24).map { "word$it" }
    val quiz = OwnStationPlan.quiz(words, java.util.Random(5))
    check(quiz.size == 3 && quiz.map { it.first }.zipWithNext().all { (a, b) -> a < b } && quiz.all { (i, o) -> words[i] in o && o.toSet().size == 6 }, "three words to check, each among six")

    fun tone(rate: Int, hz: Double, n: Int) = FloatArray(2 * n) { val v = 0.5 * kotlin.math.sin(2 * Math.PI * hz * (it / 2) / rate); (if (it % 2 == 0) v else -v).toFloat() }
    fun run(from: Int, pcm: FloatArray, chunks: List<Int>): FloatArray {
        val r = Resample(from, 48000); var out = FloatArray(0); var at = 0; var k = 0
        while (2 * at < pcm.size) { val n = minOf(chunks[k++ % chunks.size], pcm.size / 2 - at); out += r.feed(pcm.copyOfRange(2 * at, 2 * (at + n)), n); at += n }
        return out + r.end()
    }
    fun worst(out: FloatArray, hz: Double): Double {
        val want = tone(48000, hz, out.size / 2)
        return (2 * 400 until out.size - 2 * 400).maxOf { abs(out[it] - want[it]).toDouble() }
    }
    val a = run(44100, tone(44100, 1000.0, 44101), listOf(1152))
    check(a.size / 2 == 48002, "44.1 to 48 kHz keeps the length to the sample: ${a.size / 2}")
    check(worst(a, 1000.0) < 0.001, "a 1 kHz tone comes out the same and in time: off by ${worst(a, 1000.0)}")
    val b = run(44100, tone(44100, 15000.0, 44100), listOf(1152))
    check(worst(b, 15000.0) < 0.003, "15 kHz too: off by ${worst(b, 15000.0)}")
    check(run(44100, tone(44100, 1000.0, 44101), listOf(1, 700, 4096, 13)).contentEquals(a), "however it's cut up")
    check(worst(run(8000, tone(8000, 1000.0, 8000), listOf(160)), 1000.0) < 0.001, "from 8 kHz")
    val c = run(96000, tone(96000, 30000.0, 96000), listOf(2048))
    check(c.size / 2 == 48000 && (800 until c.size - 800).maxOf { abs(c[it]) } < 0.001f, "from 96 kHz, what 48 kHz can't hold is gone, not folded back")
}

/** Fake phones with known delays, mics, places and drifting clocks, clicking in a noisy, echoing room: does the test find the delays? */
fun testSpeakers() {
    println("Speaker test: several phones")
    val rnd = Random(26)
    val sounds = Array(Speakers.PITCHES) { Speakers.sound(it) }; val warm = warmUp()
    val rate = Speakers.RATE
    val start = 5_000_000_000_000L                    // the first click, on phone 0's clock
    // One run of [out].size phones. The Wi-Fi's one-way times differ by up to [lopsided] ms at best. Phones in [mute] make no sound.
    fun run(out: DoubleArray, lopsided: Double, mute: Set<Int> = emptySet(), noise: Float = 0.004f, tilt: DoubleArray = DoubleArray(out.size), wake: DoubleArray = DoubleArray(out.size), air: (Int, Int) -> Double = { s, j -> 0.4 + 0.25 * abs(s - j) }): Triple<List<ClickReport?>, List<DoubleArray>, DoubleArray> {
        val n = out.size
        val off = DoubleArray(n) { if (it == 0) 0.0 else rnd.nextDouble(-4e14, 4e14) }
        val drift = DoubleArray(n) { if (it == 0) 0.0 else rnd.nextDouble(-4e-5, 4e-5) }
        fun theirs(i: Int, t: Double) = t + off[i] + drift[i] * (t - start)
        val end = start + ((Speakers.runMs(n) - Speakers.LEAD_MS) * 1e6).toLong()
        val t0 = start - 3_000_000_000L
        val fits = (0 until n).map { i ->
            val c = ClockPair()
            var t = t0 - 4_000_000_000L
            while (t < end) {
                val there = (0.9 + lopsided + rnd.nextDouble().let { it * it * it } * 12) * 1e6; val hold = 60_000.0; val home = (0.9 + rnd.nextDouble().let { it * it * it } * 12) * 1e6
                c.add(t, theirs(i, t + there).toLong(), theirs(i, t + there + hold).toLong(), (t + there + hold + home).toLong())
                t += 10_000_000L * maxOf(1, n - 1)
            }
            c
        }
        val go = (0 until n).map { i -> if (i == 0) start else start + Math.round(fits[i].fit(t0 - 6_000_000_000L, t0)!!.offset(start)) }
        val mic = DoubleArray(n) { rnd.nextDouble(-20.0, 60.0) }
        val emit = List(n) { DoubleArray(Speakers.ROUNDS) { rnd.nextDouble(-0.02, 0.02) } }
        fun due(s: Int, k: Int) = Speakers.dueMs(s, k, n)
        val reports = (0 until n).map { j ->
            val rec = FloatArray((((end - start) / 1e9 + 1.0) * rate).toInt()) { (rnd.nextFloat() - 0.5f) * 2 * noise }
            for (s in 0 until n) if (s !in mute) for (k in 0 until Speakers.ROUNDS) {
                // When it left, on phone 0's clock; then the air, then this phone's mic, on this phone's clock.
                val left = start + (go[s] + (due(s, k) + emit[s][k] + out[s] + tilt[s] * (Speakers.pitch(s, k, n) - 1.5) + wake[s] * Math.pow(0.3, k.toDouble())) * 1e6 - theirs(s, start.toDouble())) / (1 + drift[s])
                val far = if (s == j) 0.0 else air(minOf(s, j), maxOf(s, j))
                for ((later, loud) in listOf(0.0 to if (s == j) 0.6f else 0.08f, 3.1 to if (s == j) 0.1f else 0.03f, 11.7 to 0.02f, 232.0 to if (s == j) 0.019f else 0.003f)) {   // the last: the room still ringing when the next phone clicks
                    val at = Math.round((theirs(j, left + (far + later) * 1e6) - go[j]) / 1e9 * rate + (mic[j] / 1000 + 0.5) * rate).toInt()
                    val click = sounds[Speakers.pitch(s, k, n)]
                    for (i in click.indices) if (at + i in rec.indices) rec[at + i] += click[i] * loud
                }
            }
            for (i in rec.indices) rec[i] += warm[i % rate] * 0.8f   // its own warm-up sound, right beside its mic
            val ear = Hearing(rec, rec.size)
            ClickReport(emit[j], Array(n) { s -> DoubleArray(Speakers.ROUNDS) { k -> ear.at(Math.round((due(s, k) / 1000 + 0.5) * rate), Speakers.pitch(s, k, n)) } }, 0.6f)
        }
        val f = fits.map { it.fit(t0, end)!! }
        val shift = (0 until n).map { i -> DoubleArray(Speakers.ROUNDS) { k -> if (i == 0) 0.0 else { val t = start + (due(i, k) * 1e6).toLong(); ((go[i] - start) - f[i].offset(t)) / 1e6 } } }
        return Triple(reports, shift, DoubleArray(n) { if (it == 0) 0.0 else f[it].plusMinusMs })
    }
    // Every phone asks every other. The real distance between any two timetables, what the phones make of it, and what the first phone alone does; and the same with satellites.
    class Met(val true_: DoubleArray, val all: GroupClocks, val alone: GroupClocks, val starts: LongArray, val wifi: List<List<Compared?>>) {
        fun off(c: GroupClocks) = c.aheadMs.indices.flatMap { a -> c.aheadMs.indices.map { b -> abs(c.aheadMs[a][b] - (true_[b] - true_[a])) } }
        fun inside(c: GroupClocks) = c.aheadMs.indices.all { a -> c.aheadMs.indices.all { b -> abs(c.aheadMs[a][b] - (true_[b] - true_[a])) <= c.pmMs[a][b] + 1e-6 } }
        fun worst(c: GroupClocks) = c.pmMs.maxOf { it.max() }
    }
    fun meet(n: Int): Met {
        val off = DoubleArray(n) { if (it == 0) 0.0 else rnd.nextDouble(-4e14, 4e14) }; val drift = DoubleArray(n) { rnd.nextDouble(-4e-5, 4e-5) }
        val tx = DoubleArray(n) { rnd.nextDouble(0.3, 1.2) }; val rx = DoubleArray(n) { rnd.nextDouble(0.2, 1.0) }
        fun u(i: Int, t: Double) = start + t + off[i] + drift[i] * t
        val half = 4e9
        val starts = LongArray(n) { u(it, 0.0).toLong() + rnd.nextLong(-3_000_000, 3_000_000) }
        val seen = List(n) { a -> List(n) { b -> if (a == b) null else {
            val c = ClockPair(); var t = -3e9 + rnd.nextDouble(1e7); val every = (if (a == 0) 1e7 else 1e7 * maxOf(3, n) / 3) * (n - 1)
            fun q() = rnd.nextDouble().let { x -> x * x * x } * 9
            while (t < 2 * half) { val go = (tx[a] + rx[b] + q()) * 1e6; val home = (tx[b] + rx[a] + q()) * 1e6
                c.add(u(a, t).toLong(), u(b, t + go).toLong(), u(b, t + go + 6e4).toLong(), u(a, t + go + 6e4 + home).toLong()); t += every }
            c.fit(starts[a] - 3_000_000_000L, starts[a] + (2 * half).toLong())?.seenAt(starts[a] + half.toLong())
        } } }
        return Met(DoubleArray(n) { (u(it, half) - (starts[it] + half)) / 1e6 }, settleClocks(starts, seen), settleClocks(starts, seen.take(1)), starts, seen)
    }
    for (n in intArrayOf(2, 3, 8)) {
        val m = List(if (n == 8) 25 else 60) { meet(n) }
        check(m.all { it.inside(it.all) && it.inside(it.alone) }, "$n phones comparing clocks: the truth is always inside the ±")
        val a = m.map { it.worst(it.all) }.average() * 1000; val b = m.map { it.worst(it.alone) }.average() * 1000
        check(if (n == 2) a <= b * 1.05 else a < b * 0.75, "$n phones, every pair compared: the worst ± is ${"%.0f".format(a)} µs, not ${"%.0f".format(b)}; typically out by ${"%.0f".format(m.flatMap { it.off(it.all) }.average() * 1000)} µs, not ${"%.0f".format(m.flatMap { it.off(it.alone) }.average() * 1000)}")
    }
    meet(3).let { m ->
        fun sky(wrong: Double) = List(3) { a -> List(3) { b -> if (a == b) null else Compared((m.true_[b] - m.true_[a] + (if (b == 1) wrong else 0.0) - (if (a == 1) wrong else 0.0)) * 1e6 - (m.starts[a] - m.starts[b]).toDouble(), 0.4) } }
        settleClocks(m.starts, m.wifi, sky(0.0)).let { check(it.satellites && m.worst(it) < 0.6 && m.inside(it), "good satellites narrow it to ±${"%.0f".format(m.worst(it) * 1000)} µs") }
        settleClocks(m.starts, m.wifi, sky(27.0)).let { check(!it.satellites && m.inside(it), "a phone whose satellites are 27 ms out: they're left out") }
        val odd = m.wifi.mapIndexed { a, row -> row.mapIndexed { b, c -> if (a == 1 && b == 2) Compared(c!!.offNs + 5e7, c.plusMinusMs) else c } }
        settleClocks(m.starts, odd).let { check(m.inside(it) && it.pmMs[0][2] == m.alone.pmMs[0][2], "two phones that contradict the rest: back to the first phone's own comparisons") }
        check(settleClocks(m.starts, listOf(listOf(null, m.wifi[0][1], null))).let { it.usable(0, 1) && !it.usable(0, 2) && !it.usable(1, 2) }, "a phone nobody reached has no clock, and the others keep theirs")
    }
    val two = doubleArrayOf(14.7, 0.0)
    run(two, 0.0).let { (r, s, c) ->
        val g = solveGroup(r, s, c)
        check(abs(g.laterMs[1] + 14.7) < 0.35, "two phones: the second is 14.7 ms earlier, found ${"%.2f".format(-g.laterMs[1])}")
        check(g.plusMinusMs[1] in abs(g.laterMs[1] + 14.7)..3.0, "and its ± (${"%.2f".format(g.plusMinusMs[1])} ms) covers the mistake")
    }
    run(two, 1.5).let { (r, s, c) ->
        val g = solveGroup(r, s, c); val miss = abs(g.laterMs[1] + 14.7)
        check(miss in 0.4..1.2 && miss < g.plusMinusMs[1], "Wi-Fi 1.5 ms slower one way: ${"%.2f".format(miss)} ms out, inside its ±${"%.2f".format(g.plusMinusMs[1])}")
    }
    val four = doubleArrayOf(3.0, 0.0, 31.0, -6.0)
    val runs = List(3) { run(four, 0.2).let { (r, s, c) -> solveGroup(r, s, c) } }
    check(runs.all { g -> (1..3).all { abs(g.laterMs[it] - (four[it] - four[0])) < 0.5 } }, "four phones, three runs: every phone within 0.5 ms (${runs.last().laterMs.joinToString { "%.2f".format(it) }})")
    val unknown = Calibration(0.0, CalLimits.UNKNOWN_PLUS_MINUS_MS, CalSource.NONE)
    val phones = listOf(GroupPhone("moto g32", unknown), GroupPhone("Pixel 10 Pro", Calibration(0.0, 3.0, CalSource.TABLE)), GroupPhone("SM-A166B", Calibration(14.7, 4.0, CalSource.TABLE)), GroupPhone("Other", unknown))
    val res = groupResult(phones, runs)!!
    check(res.anchor == 1 && res.anchorKnown, "the phone with the surest known delay is the one the rest are measured against")
    check(abs(res.rows[0].lagMs - 3.0) < 0.5 && abs(res.rows[2].lagMs - 31.0) < 0.5 && res.rows[0].laterMs > 0, "a later phone gets more lag: the starter's own is ${"%.2f".format(res.rows[0].lagMs)}")
    check(res.rows[0].plusMinusMs in 3.0..5.0 && res.rows[1].lagMs == 0.0, "the known phone's own ± is in the answer (${"%.2f".format(res.rows[0].plusMinusMs)})")
    check(groupResult(phones.map { GroupPhone(it.name, unknown) }, runs)!!.let { it.anchor == 0 && !it.anchorKnown }, "nobody known: measured against the phone that started, and it says so")
    run(four, 0.2, mute = setOf(2)).let { (r, s, c) ->
        val g = solveGroup(r, s, c)
        check(g.laterMs[2].isNaN() && listOf(1, 3).all { abs(g.laterMs[it] - (four[it] - four[0])) < 0.5 }, "a silent phone has no answer, and doesn't spoil the others'")
    }
    run(two, 0.0, mute = setOf(0, 1)).let { (r, s, c) -> check(solveGroup(r, s, c).laterMs.all { it.isNaN() } && groupResult(phones.take(2), List(3) { solveGroup(r, s, c) }) == null && !enough(List(3) { solveGroup(r, s, c) }), "nothing heard, nothing claimed") }
    check(solveGroup(listOf(null, null), listOf(DoubleArray(Speakers.ROUNDS), DoubleArray(Speakers.ROUNDS)), DoubleArray(2)).laterMs.all { it.isNaN() }, "no reports: no answer")
    check(groupResult(phones, runs.take(1)) == null, "one run isn't enough")
    check(!enough(runs.take(1)) && enough(runs.take(2)), "two that agree are")
    val eight = DoubleArray(8) { it * 5.0 - 10 }
    // 10 cm between one pair, a metre between another: the way there and the way back are the same, so the distance drops out.
    val gaps = mapOf((0 to 1) to 0.3, (0 to 2) to 2.9, (0 to 3) to 1.1, (1 to 2) to 2.6, (1 to 3) to 0.6, (2 to 3) to 2.0)
    run(four, 0.0, air = { a, b -> gaps[a to b]!! }).let { (r, s, c) -> val u = solveGroup(r, s, c); check((1..3).all { abs(u.laterMs[it] - (four[it] - four[0])) < 0.5 }, "10 cm to 1 m apart, no two gaps alike: still within 0.5 ms (worst ${"%.2f".format((1..3).maxOf { abs(u.laterMs[it] - (four[it] - four[0])) })})") }
    run(eight, 0.2).let { (r, s, c) -> val g8 = solveGroup(r, s, c); check((1..7).all { abs(g8.laterMs[it] - (eight[it] - eight[0])) < 0.6 }, "eight phones in one run of ${"%.0f".format(Speakers.runMs(8) / 1000)} s: every one within 0.6 ms") }
    // The timetable: nobody clicks at the same time, a pitch never comes round within 0.4 s, and everyone plays all four equally.
    for (n in 2..8) {
        val all = (0 until Speakers.ROUNDS).flatMap { k -> (0 until n).map { Triple(Speakers.dueMs(it, k, n), Speakers.pitch(it, k, n), it) } }.sortedBy { it.first }
        val apart = all.zipWithNext().all { (a, b) -> b.first - a.first >= Speakers.SLOT_MS } && (0 until Speakers.PITCHES).all { p -> all.filter { it.second == p }.zipWithNext().all { (a, b) -> b.first - a.first >= 4 * Speakers.SLOT_MS } }
        val fair = (0 until n).all { i -> (0 until Speakers.ROUNDS).chunked(4).all { four -> four.map { Speakers.pitch(i, it, n) }.toSet().size == 4 } }
        val matched = (0 until n).all { a -> (0 until n).all { b -> (0 until Speakers.ROUNDS).all { k -> Speakers.match(a, k, b, n).let { it / 4 == k / 4 && Speakers.pitch(b, it, n) == Speakers.pitch(a, k, n) } } } }
        if (!(apart && fair && matched)) check(false, "the timetable for $n: apart $apart, fair $fair, matched $matched")
    }
    check(Speakers.runMs(8) < 19_000 && Speakers.runMs(2) < 9_000, "every number of phones has a fair timetable: ${"%.0f".format(Speakers.runMs(2) / 1000)} s a run for two, ${"%.0f".format(Speakers.runMs(8) / 1000)} s for eight")
    run(four, 0.0, tilt = doubleArrayOf(0.0, 2.7, -1.0, 1.5)).let { (r, s, c) -> val u = solveGroup(r, s, c)
        check((1..3).all { abs(u.laterMs[it] - (four[it] - four[0])) < 0.5 }, "speakers up to 8 ms slower for high sounds than low: the average is still right (worst ${"%.2f".format((1..3).maxOf { abs(u.laterMs[it] - (four[it] - four[0])) })})")
        check(abs((u.pitchMs[1][3] - u.pitchMs[1][0]) - 8.1) < 0.3, "and the difference shows, pitch by pitch: ${u.pitchMs[1].joinToString { "%.1f".format(it) }}") }
    run(two, 0.0, wake = doubleArrayOf(30.0, 0.0)).let { (r, s, c) -> val u = solveGroup(r, s, c)
        check(abs(u.laterMs[1] + 14.7) < 0.5 && firstMs(r[0]!!, 0, 2) > 25, "a speaker 30 ms late to wake: the practice clicks take it (${"%.1f".format(firstMs(r[0]!!, 0, 2))} ms), the answer doesn't") }
    // Many clocks, many Wi-Fis: the truth has to be inside the ±, and the ± smaller than half the quickest round trip alone gives.
    var inside = 0; var sum = 0.0
    repeat(200) {
        val off = rnd.nextDouble(-1e12, 1e12); val drift = rnd.nextDouble(-4e-5, 4e-5); val a = rnd.nextDouble(0.8, 3.0); val b = rnd.nextDouble(0.8, 3.0); val c = ClockPair()
        for (i in 0 until 900) { val t = i * 1e7; val go = (a + rnd.nextDouble().let { x -> x * x } * 9) * 1e6; val home = (b + rnd.nextDouble().let { x -> x * x } * 9) * 1e6; fun u(x: Double) = (x + off + drift * x).toLong()
            c.add(t.toLong(), u(t + go), u(t + go + 5e4), (t + go + 5e4 + home).toLong()) }
        val f = c.fit(0, 9_000_000_000L)!!
        if ((0..8).all { k -> abs(f.offset(k * 1_000_000_000L) - (off + drift * k * 1e9)) / 1e6 <= f.plusMinusMs }) inside++
        sum += f.plusMinusMs / ((a + b) / 2)
    }
    check(inside >= 198, "comparing clocks over 200 different Wi-Fis: the truth is inside the ± in $inside")
    check(sum / 200 < 1.15, "and the ± is ${"%.2f".format(sum / 200)} times the least the Wi-Fi could allow")
    // Runs that disagree widen the ±.
    val far = GroupRun(doubleArrayOf(0.0, runs[0].laterMs[1] + 6), runs[0].plusMinusMs.copyOf(2))
    val near = GroupRun(runs[0].laterMs.copyOf(2), runs[0].plusMinusMs.copyOf(2))
    check(groupResult(phones.take(2), listOf(near, far))!!.rows[0].measuredMs > 3.0, "runs 6 ms apart add 3 ms to the ±")
    // The packets.
    fun rt(b: ByteArray) = SpeakerWire.read(b, b.size)!!
    val h = SpeakerWire.asHere(rt(SpeakerWire.here(7, SpeakerWire.Here("moto g(32)", SpeakerWire.Ready.HEADPHONES, 60, Calibration(14.7, 2.0, CalSource.TABLE)))))!!
    check(h.name == "moto g(32)" && h.ready == SpeakerWire.Ready.HEADPHONES && h.volume == 60 && abs(h.now.lagMs - 14.7) < 1e-4 && h.now.source == CalSource.TABLE, "a phone's introduction survives the trip")
    val g = SpeakerWire.asGo(rt(SpeakerWire.go(7, SpeakerWire.Go(2, 3, 8, 123_456_789_012_345L, List(8) { "Phone $it" }, List(8) { byteArrayOf(10, 0, 0, it.toByte()) }))))!!
    check(g.run == 2 && g.slot == 3 && g.phones == 8 && g.startNs == 123_456_789_012_345L && g.names[7] == "Phone 7" && g.mates[7][3].toInt() == 7, "so does the timetable, for eight phones")
    val rep = ClickReport(DoubleArray(Speakers.ROUNDS) { it * 0.1 }, Array(8) { s -> DoubleArray(Speakers.ROUNDS) { k -> if (k == 3) Double.NaN else s + k * 0.01 } }, 0.5f, List(8) { if (it == 6) null else Compared(3.9e14 + it, 1.25) }, List(8) { null }, 169.1)
    val back = SpeakerWire.asReport(rt(SpeakerWire.report(7, 1, rep)), 8)!!
    check(back.heardMs[6][3].isNaN() && abs(back.heardMs[6][4] - 6.04) < 1e-5 && back.wifi[6] == null && back.wifi[7]!!.offNs == 3.9e14 + 7 && back.gps.all { it == null } && SpeakerWire.report(7, 1, rep).size < 1000, "and what eight phones heard, with their clocks, in one packet")
    check(abs(back.pathMs - 169.1) < 1e-4 && SpeakerWire.asReport(rt(SpeakerWire.report(7, 1, ClickReport(rep.emitMs, rep.heardMs, 0.5f))), 8)!!.pathMs.isNaN(), "and how long its way to the speaker is, if it could tell")
    // One pitch heard wrongly, as on 26 Dec 2026: phone 0's mic put phone 1's third pitch 28 ms late.
    val was = doubleArrayOf(0.0, 4.0, -1.2); val (rn, sh, ck) = run(was, 0.0); val rs = rn.map { it!! }
    fun spoilt(vararg ps: Int) = rs.mapIndexed { i, r -> if (i != 0) r else ClickReport(r.emitMs, Array(3) { s -> DoubleArray(Speakers.ROUNDS) { k -> r.heardMs[s][k] + if (s == 1 && Speakers.pitch(1, k, 3) in ps) 28.0 else 0.0 } }, r.level) }
    val clean = solveGroup(rs, sh, ck); val oneBad = solveGroup(spoilt(2), sh, ck); val bothBad = solveGroup(spoilt(1, 2), sh, ck)
    check((1..2).all { abs(oneBad.laterMs[it] - was[it]) < 1.0 && abs(oneBad.laterMs[it] - clean.laterMs[it]) < 0.3 && oneBad.plusMinusMs[it] < clean.plusMinusMs[it] + 0.5 }, "one pitch heard 28 ms late: left out, ${oneBad.laterMs.drop(1).map { fmtMicros(it) }} against ${clean.laterMs.drop(1).map { fmtMicros(it) }} without it")
    check(oneBad.pitchMs[1][2] - oneBad.pitchMs[1][0] < -10 || oneBad.pitchMs[1][2] - oneBad.pitchMs[1][0] > 10, "but it still shows in the log")
    check((1..2).all { bothBad.laterMs[it].isNaN() || abs(bothBad.laterMs[it] - was[it]) < 1.0 }, "two pitches wrong: that pair doesn't count, and nothing false comes of it")
    check(ownMs(rs[1], 1) in -30.0..75.0, "each phone's own way from its speaker to its mic")
    // The way to the speaker, playback's ahead_ms.
    fun watched(vararg v: Double): List<Double> { val w = PathWatch(189.0); var t = 0L; return v.flatMap { x -> List(12) { t += 1_000_000_000L; w.see(x + rnd.nextDouble(-1.0, 1.0), t) }.filterNotNull() } }
    check(watched(189.0, 188.0).isEmpty() && PathWatch(Double.NaN).see(150.0, 0) == null, "the usual length, or a phone with none known: nothing to say")
    watched(169.1, 169.2, 189.1).let { check(it.size == 2 && abs(it[0] + 19.9) < 0.6 && it[1] == 0.0, "the Pixel 20 ms short: said once, and once more when it's back") }
    check(watched(149.3, 229.0).size == 2, "and each new length")
    check(SpeakerWire.asReport(rt(SpeakerWire.report(7, 1, null)), 8) == null && SpeakerWire.asReport(rt(SpeakerWire.report(7, 1, rep)), 3) == null, "not ready, or for another number of phones: no report")
    val rr = SpeakerWire.asResult(rt(SpeakerWire.result(7, 2, res)))!!
    check(rr.first == 2 && rr.second.anchor == 1 && abs(rr.second.rows[2].lagMs - res.rows[2].lagMs) < 1e-3, "and the answer")
    check(SpeakerWire.asLook(rt(SpeakerWire.look(7, SpeakerWire.Look(3, 1, listOf("moto", "Bad\u0007name\u202E!")))))!!.let { it.want == 3 && it.you == 1 && it.names.size == 2 && it.names[1].all { c -> c in ' '..'~' } }, "who's here and how many, and a name from another phone is plain letters only")
    SpeakerWire.look(7, SpeakerWire.Look(2, -1, listOf("moto"))).let { p ->
        val w = SpeakerWire.unwrap(SpeakerWire.wrap(null, byteArrayOf(10, 0, 0, 5), 47813, p))!!; val one = SpeakerWire.unwrap(SpeakerWire.wrap(byteArrayOf(10, 0, 0, 9), byteArrayOf(10, 0, 0, 5), 60000, p))!!
        check(w.forAll && w.port == 47813 && w.packet.contentEquals(p) && !one.forAll && one.port == 60000 && one.to[3].toInt() == 9, "a message through Pears says who it's for and where to answer")
        check(SpeakerWire.unwrap(SpeakerWire.wrap(null, byteArrayOf(10, 0, 0, 5), 47813, SpeakerWire.plain(SpeakerWire.PING, 7, 1))) == null && SpeakerWire.unwrap(ByteArray(9)) == null, "timed messages never go that way")
    }
    var survived = true
    repeat(20_000) {
        val b = if (it % 2 == 0) ByteArray(rnd.nextInt(0, 700)).also { x -> rnd.nextBytes(x) } else SpeakerWire.result(7, 2, res).also { x -> repeat(4) { x[6 + rnd.nextInt(x.size - 6)] = rnd.nextInt().toByte() } }.let { x -> x.copyOf(rnd.nextInt(6, x.size + 1)) }
        try { SpeakerWire.read(b, b.size)?.let { m -> SpeakerWire.asResult(m); m.body.position(14); SpeakerWire.asHere(m); m.body.position(14); SpeakerWire.asGo(m); m.body.position(14); SpeakerWire.asReport(m, 4); m.body.position(14); SpeakerWire.asPong(m) } } catch (e: Exception) { survived = false }
    }
    check(survived, "20,000 broken packets do no harm")
}

fun testPlacing() {
    println("Where to put things before a test")
    for (n in 2..8) for ((w, h) in listOf(330f to 188f, 280f to 188f, 600f to 188f)) {
        val r = PhoneRing(n, w, h)
        // Corners of every phone, turned; then: inside the picture, and no phone's corner or middle line inside another.
        fun inside(s: PhoneSpot, x: Double, y: Double): Boolean { val a = Math.toRadians(-s.deg.toDouble()); val dx = x - s.x; val dy = y - s.y; val u = dx * Math.cos(a) - dy * Math.sin(a); val v = dx * Math.sin(a) + dy * Math.cos(a); return abs(u) < r.phoneW / 2 - 0.01 && abs(v) < r.phoneH / 2 - 0.01 }
        fun rim(s: PhoneSpot) = (0..40).flatMap { i -> val v = (i / 40.0 - 0.5) * r.phoneH; listOf(-0.5, 0.0, 0.5).map { u -> val a = Math.toRadians(s.deg.toDouble()); val x = u * r.phoneW; s.x + x * Math.cos(a) - v * Math.sin(a) to s.y + x * Math.sin(a) + v * Math.cos(a) } }
        val fits = r.spots.size == n && r.spots.all { s -> rim(s).all { (x, y) -> x in 0.0..w.toDouble() && y in 0.0..h.toDouble() } }
        val clear = r.spots.indices.all { i -> r.spots.indices.all { j -> i == j || rim(r.spots[i]).none { (x, y) -> inside(r.spots[j], x, y) } } }
        val even = n == 2 || r.spots.map { s -> r.edge(s).let { (x, y) -> Math.hypot((x - w / 2).toDouble(), (y - h / 2).toDouble()) } }.let { d -> d.max() - d.min() < 0.1 && d.max() < Math.hypot((r.spots[0].x - w / 2).toDouble(), (r.spots[0].y - h / 2).toDouble()) }
        if (!(fits && clear && even)) check(false, "$n phones in $w by $h: inside $fits, apart $clear, bottom edges to the middle $even")
    }
    check(PhoneRing(8, 330f, 188f).phoneW > 14f, "2 to 8 phones all fit, none overlapping, bottom edges to the middle; eight are still big enough to see")
    check(placingFor(false, false, false, false, false) == Placing.PHONES && placingFor(true, true, false, false, false) == Placing.SPEAKER && placingFor(true, false, true, false, false) == Placing.CAR, "the phone's own speaker, a portable speaker and a car each get their own picture")
    check(placingFor(true, false, false, true, false) == Placing.BUD && placingFor(true, false, false, false, true) == Placing.WIRED && placingFor(true, false, false, false, false) == Placing.CUP, "earbuds, wired and other headphones too")
    check(Placing.PHONES.howFor(2) != Placing.PHONES.howFor(3) && Placing.entries.all { it.how.length < 150 && it.tips.size == 3 }, "words stay short")
}

fun testClockTiles() {
    println("A clock face a screen")
    val round = generateSequence(FloodLook.LIQUID) { ClockSwipe.turned(it, 1) }.take(11).toList()
    check(round.take(10) == FloodLook.entries - FloodLook.OFF && round[10] == FloodLook.LIQUID && ClockSwipe.turned(FloodLook.LIQUID, -1) == FloodLook.STRANDS, "ten looks, round and round, Off not among them")
    check(ClockFace.entries.filter(ClockSwipe::fills) == listOf(ClockFace.DIGITS), "only Local time fills with colour; the other whole-screen clocks don't")
    check(ClockSwipe.turned(FloodLook.OFF, 1) == FloodLook.LIQUID && ClockSwipe.turned(FloodLook.OFF, -1) == FloodLook.STRANDS, "from Off a swipe turns it on, at the first or the last")
    fun go(dx: Float, v: Float = 0f) = ClockSwipe.go(dx, 400f, v, 1000f)
    check(go(-99f, -200f) == 0 && go(99f, 200f) == 0 && go(-100f) == 1 && go(390f) == -1 && ClockSwipe.go(50f, 0f, 2000f, 1000f) == 0, "a slow short drag springs back; a quarter of the way goes, one look a swipe")
    check(go(-30f, -1200f) == 1 && go(30f, 1200f) == -1 && go(-30f, 1200f) == 0 && go(-300f, 1200f) == 0 && go(0f, 1200f) == 0, "a short flick goes; a flick back against the drag springs back")
    check(ClockSwipe.why(true, false, false, false, noTime = true, gap = true) == "The colour comes with the first time check" && ClockSwipe.why(true, false, false, false, gap = true) == "Still for a minute, because the sound had a gap" && ClockSwipe.why(true, false, false, true, true, true)!!.contains("Battery Saver"), "one reason at a time, the longest-lasting first")
    val one = OneHint(); val a = Any(); val b = Any()
    check(one.claim(a) && !one.claim(b) && one.run { free(b); !claim(b) } && one.run { free(a); claim(b) }, "among cards the name shows on one, once a visit")
    check(ClockSwipe.faded(0f, 400f) == 0f && ClockSwipe.faded(-200f, 400f) == 0.85f && ClockSwipe.faded(400f, 400f) == 0.85f && ClockSwipe.faded(100f, 400f) in 0.4f..0.45f, "the old colour fades with the drag")
    check(ClockSwipe.back(null) == FloodLook.LIQUID && ClockSwipe.back(FloodLook.OFF) == FloodLook.LIQUID && ClockSwipe.back(FloodLook.FROST) == FloodLook.FROST, "On brings back the look there was")
    check(ClockSwipe.stripMs(false) == 6000L && ClockSwipe.stripMs(true) == null, "the strip goes after 6 s, never for a screen reader")
    check((0..2).all { ClockSwipe.hints(it) } && !ClockSwipe.hints(3), "the look's name shows by itself three times")
    check(ClockSwipe.why(true, false, false, false) == null && ClockSwipe.why(false, true, true, true)!!.contains("Android 13") && listOf(ClockSwipe.why(true, true, false, false), ClockSwipe.why(true, false, true, false), ClockSwipe.why(true, false, false, true)).map { it!!.substringAfter(": ") } == listOf("No flashing is on.", "reduced motion is on.", "Battery Saver is on."), "the strip says why nothing moves")
    check(ClockTiles.OTHERS == listOf(ClockFace.DIAL) && LookPiece.entries.none { it.name == "CLOCK_SKY" || it.name == "CLOCK_EXACT" || it.name == "CLOCK_WORLD" } && ClockTiles.OTHERS.map { LookPiece.valueOf(ClockTiles.name(it)) }.all { it.sizes == listOf(LookSize.JUMBO) && it.label == ClockFace.valueOf(it.name.removePrefix("CLOCK_")).label && it !in LookPlan.HOME.map { i -> i.piece } }, "one more tile, a whole screen only, named after its face")
    // Names stand in for the stored tiles of a Home.
    fun own(f: ClockFace) = ClockTiles.name(f)
    fun four(l: List<String>) = ClockTiles.withOthers(l, { it == "LOCAL" }, { i, f -> i == own(f) }, ::own)
    check(four(listOf("PLAY", "LOCAL", "BEAT")) == listOf("PLAY", "LOCAL", "CLOCK_DIAL", "BEAT"), "a saved Full screen Home gets the dial after Local time")
    check(four(listOf("PLAY", "BEAT")) == listOf("PLAY", "BEAT") && four(listOf("CLOCK_DIAL", "LOCAL")) == listOf("CLOCK_DIAL", "LOCAL"), "none without Local time, and none twice")
    fun kept(l: List<String>, f: ClockFace) = ClockTiles.asFace(l, f, { it == "LOCAL" }, { i, x -> i == own(x) }, ::own)
    check(kept(listOf("PLAY", "LOCAL", "BEAT"), ClockFace.DIAL) == listOf("PLAY", "CLOCK_DIAL", "BEAT") && kept(listOf("LOCAL"), ClockFace.SKY) == listOf("LOCAL") && kept(listOf("LOCAL"), ClockFace.DIGITS) == listOf("LOCAL") && kept(listOf("LOCAL", "CLOCK_DIAL"), ClockFace.DIAL) == listOf("LOCAL", "CLOCK_DIAL"), "a whole-screen Local time that showed another face becomes its tile")
    val home = listOf(LookItem(LookPiece.CLOCK, LookSize.JUMBO), LookItem(LookPiece.SOURCES))
    check(LookPlan.asFace(home, ClockFace.EXACT) == home && LookPlan.asFace(home, ClockFace.SKY) == home && LookPlan.asFace(home, ClockFace.DIAL) == listOf(LookItem(LookPiece.CLOCK_DIAL, LookSize.JUMBO), LookItem(LookPiece.SOURCES)) && LookPlan.asFace(LookPlan.HOME, ClockFace.DIAL) == LookPlan.HOME && LookPlan.read(LookPlan.store(LookPlan.asFace(home, ClockFace.DIAL)))!!.first().piece == LookPiece.CLOCK_DIAL, "the same in V3.0; a smaller Local time keeps its sideways faces")
    // Full screen with four more screens: long swipes alone still show every tile, round and back.
    val tiles = List(24) { FitTile(listOf(700), full = it > 0) } + FitTile(listOf(48), top = false)
    val w = FitPlan.windows(tiles, 860, 780, 0, 8); val on = FitPlan.screens(w)
    val back = arrayListOf(w.lastIndex); while (back.last() > 0) back.add(FitPlan.back(w, back.last()))
    check(tiles.indices.all { i -> on.any { i in w[it].from until w[it].to } && back.any { i in w[it].from until w[it].to } } && FitPlan.rings(w), "long swipes show every tile of a Home with 23 screens, both ways")
}

fun testFlood() {
    println("Time floods in")
    check(abs(Flood.level(26.1e6) - 0.396f) < 0.01f && Flood.level(0.2e6) == 0.92f && Flood.level(5e9) == 0.03f && Flood.level(Double.NaN) == 0.03f, "a more exact clock keeps a higher level")
    val clock = Flood.Box(100f, 500f, 1000f, 900f)
    fun at(l: Float, t: Float, r: Float, b: Float) = Flood.inlet(clock, Flood.Box(l, t, r, b), SourceKind.INTERNET)
    at(100f, 940f, 380f, 1200f).let { check(it.y == 400f && it.dy == -1f && it.x == 140f, "a box just below: up through the bottom edge, level with it") }
    at(100f, 3000f, 380f, 3300f).let { check(it.y == 400f && it.dy == -1f && it.x == 140f, "the same with other tiles between") }
    at(700f, 100f, 1000f, 300f).let { check(it.y == 0f && it.dy == 1f, "above: down through the top") }
    at(1040f, 520f, 1900f, 700f).let { check(it.x == 900f && it.dx == -1f && it.y == 110f, "in the next column: in from the side") }
    at(-900f, 100f, 60f, 2000f).let { check(it.x == 0f && it.dx == 1f && it.y in 0f..400f, "a tall tile in the other column: still inside the edge") }
    check(SourceKind.entries.all { k -> Flood.inlet(clock, null, k).let { it.x in 0f..900f && it.y in 0f..400f } } && Flood.inlet(clock, null, SourceKind.SATELLITES).dy == 1f, "sources not on the page: satellites from above, the rest from their own sides")
    val s = 1_000_000_000L
    val w = FloodWatch()
    fun look(t: Long, m: ClockMode?, g: Long, n: Long, p: Long = 0) = w.look(t * s, m, longArrayOf(g, n, p))
    check(look(1, ClockMode.NTP, 0, 5).isEmpty(), "opening Home floods nothing")
    check(look(2, ClockMode.NTP, 0, 5).isEmpty(), "no reading, no flash")
    look(60, ClockMode.NTP, 0, 59).let { check(it.size == 1 && it[0].kind == SourceKind.INTERNET && it[0].floods && !it[0].fresh, "a round of internet time floods the clock") }
    look(61, ClockMode.NTP, 0, 59, 61).let { check(it.size == 1 && it[0].kind == SourceKind.NEARBY && !it[0].floods, "a spare's reading only flashes its own box") }
    check(look(62, ClockMode.NTP, 62, 59, 61).isEmpty(), "satellites that aren't in charge don't flash each second")
    look(70, ClockMode.GPS, 70, 59, 61).let { check(it.size == 1 && it[0].kind == SourceKind.SATELLITES && it[0].floods && it[0].fresh, "taking charge floods at once, once") }
    check((71L..79).all { look(it, ClockMode.GPS, it, 59, 61).isEmpty() } && look(80, ClockMode.GPS, 80, 59, 61).single().floods, "then one satellite reading in ten")
    look(100, ClockMode.HOLD, 80, 59, 61).let { check(it.single().kind == SourceKind.HOLD && it[0].fresh, "hold floods once, in its own colour") }
    check((101L..400).all { look(it, ClockMode.HOLD, 80, 59, 61).isEmpty() }, "and never again: nothing feeds it")
    check(look(401, null, 80, 59, 61).isEmpty() && look(402, ClockMode.NTP, 80, 402, 61).single().let { it.fresh && it.floods }, "a source after none at all counts as new")
    fun pace(vararg gapsMs: Int, times: Int = 40) = FloodPace().also { p -> var at = 0L; for (i in 0 until times) { p.frame(at); at += gapsMs[i % gapsMs.size] * 1_000_000L } }
    check(!pace(17, times = 400).slow && !pace(8, times = 400).slow && !pace(17, 17, 17, 17, 33, times = 400).slow, "a phone that keeps up, or stumbles now and then, stays at full rate")
    check(pace(17, 17, 33, times = 45).slow, "one that's late every third picture goes to half the rate within a second")
    check(FloodPace().let { p -> var at = 0L; repeat(100) { p.frame(at); p.rest(); at += 60_000_000L }; !p.slow }, "pauses between floods don't count as late")
}

fun testLookPlan() {
    println("The new look: Home's order, sizes and words (h99, h100)")
    val home = LookPlan.HOME
    check(LookPlan.groups(home).map { it.size } == listOf(1, 1, 1, 3, 6), "the Clean Home: the beat, the clock, the sources, three figures in a row, then one line for each other thing")
    check(LookPiece.entries.all { p -> p == LookPiece.LIVE || p == LookPiece.SKY || p == LookPiece.PLACES || p == LookPiece.COURT || p.sizes == listOf(LookSize.JUMBO) || home.any { it.piece == p } } && LookPlan.tidy(home) == home, "nothing the old Home showed on a phone is missing")
    check(LookPlan.read(LookPlan.store(home)) == home && LookPlan.store(home) == "HOME" && LookPlan.read(LookPlan.store(home.reversed())) == home.reversed(), "a layout reads back as it was stored; the one it comes with stays the one it comes with")
    check(LookPlan.read("BEAT:FULL,CLOCK:FULL,SOURCES:FULL,CONNECTED:SMALL,AHEAD:SMALL,REACTIONS:SMALL,PARTY:LINE,ONAIR:LINE,ARRIVING:LINE,NEWS:LINE,EVENT:LINE") == home, "the short Home of 26 Dec, saved as it came, becomes the full one")
    check(LookPlan.read(null) == null && LookPlan.read("") == null && LookPlan.read("NOPE:FULL,?") == null, "nothing readable: no layout")
    val odd = LookPlan.read("EVENT:FULL,GONE:LINE,CLOCK:LINE,EVENT:LINE")!!
    check(odd == listOf(LookItem(LookPiece.EVENT, LookSize.LINE), LookItem(LookPiece.CLOCK, LookSize.LINE), LookItem(LookPiece.SOURCES)), "a size it hasn't, a piece from another version, one twice: put right, and Time sources comes back")
    // Arranged on the Home as it was: the order stays, a Line is a line, Full the card, Small a figure.
    val old = LookPlan.fromOld(listOf("PLAY" to "FULL", "MESH" to "SMALL", "REACT" to "FULL", "LOCAL" to "LINE", "SOURCES" to "FULL", "AHEAD" to "FULL", "RECEIVING" to "FULL", "SYNC" to "LINE", "LIVE" to "TALL"))
    check(old.map { it.piece.name + ":" + it.size.name } == listOf("CONNECTED:SMALL", "REACTIONS:FULL", "CLOCK:LINE", "SOURCES:FULL", "AHEAD:LINE", "ARRIVING:FULL", "SYNC:LINE", "LIVE:TALL"), "an arranged Home keeps its order and sizes")
    check(LookPlan.fromOld(listOf("TIME" to "FULL")).map { it.piece } == listOf(LookPiece.CLOCK, LookPiece.SOURCES), "Time and sky is the clock and the sources")
    // A piece can be there as a figure and as itself, never twice as the same.
    val twice = LookPlan.tidy(listOf(LookItem(LookPiece.CONNECTED, LookSize.SMALL), LookItem(LookPiece.CONNECTED, LookSize.FULL), LookItem(LookPiece.CONNECTED, LookSize.LINE), LookItem(LookPiece.SOURCES)))
    check(twice.map { it.size } == listOf(LookSize.SMALL, LookSize.FULL, LookSize.FULL), "a figure and the thing itself, once each")
    check(LookPlan.sizes(twice[1], twice - twice[1]) == listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO) && LookPlan.sizes(LookItem(LookPiece.PARTY), emptyList()).size == 4, "the sizes on offer never make a second one of a kind")
    check(LookPlan.missing(home).none { m -> m.piece in listOf(LookPiece.CLOCK, LookPiece.SOURCES, LookPiece.NEWS) } && LookPlan.missing(home).any { it.name == "Live picture" }, "what can still be added to Home as it comes")
    val w = JumboPlan.GapWatch(); val run = Any(); val next = Any()
    w.beside(run, 3); w.beside(run, 3); check(!w.still(run) && !w.still(null), "gaps from before the picture came don't stop it")
    w.beside(run, 4); w.away(); check(w.still(run) && !w.still(next), "a gap beside it does, for the rest of that run and no longer")
    w.away(); w.beside(next, 9); check(!w.still(next), "gaps while it was away don't count")
    // The player's own style, stored with the rest.
    val wide = LookSize.JUMBO
    for (list in listOf(home, home.reversed())) check(LookPlan.read(LookPlan.store(list, wide)) == list && LookPlan.player(LookPlan.store(list, wide)) == wide && LookPlan.store(list, LookSize.FULL) == LookPlan.store(list) && LookPlan.player(LookPlan.store(list)) == LookSize.FULL, "the player's style reads back, and the usual one leaves what is stored as it was")
    check(LookPlan.player(null) == LookSize.FULL && LookPlan.PLAYER.first() == LookSize.FULL, "without a choice the player is as it always was")
    check(LookPlan.playerAt(wide, true, 1.3f) == wide && LookPlan.playerAt(wide, true, 1.5f) == LookSize.FULL && LookPlan.playerAt(wide, false, 2f) == wide, "half a screen with large text has the usual player")
    val parts = listOf(50, 20, 60, 90, 20, 44)
    fun kept(room: Int) = LookPlan.playerKeeps(room, 10, parts, listOf(4, 3, 1)).mapIndexedNotNull { i, k -> if (k) i else null }
    check(kept(334) == listOf(0, 1, 2, 3, 4, 5) && kept(333) == listOf(0, 1, 2, 3, 5) && kept(303) == listOf(0, 1, 2, 5) && kept(203) == listOf(0, 2, 5) && kept(10) == listOf(0, 2, 5), "short of room, the place goes, then the lanes, then the artist, never Play")
    check(LookPlan.playerKeeps(244, 10, listOf(50, 0, 60, 60, 0, 44), listOf(4, 3, 1)) == listOf(true, false, true, true, false, true), "a part with nothing in it takes no gap")
    // A set's name, without what its file carried along.
    check(setName("Ben Böhmer - Live At The Roundhouse, London [4K] [@anjunadeep]", "Ben Böhmer") == "Live At The Roundhouse, London", "the tags and the artist go")
    check(setName("Lynnic & ItsArius - SURROUNDED (VOL. 3) [Li", "Lynnic & ItsArius") == "SURROUNDED (VOL. 3)" && setName("Tidewater", "Tidewater") == "Tidewater" && setName("[4K]", "") == "[4K]", "a cut tag goes; what would leave nothing stays")
    check(setName("Emotional House 2024 - Vol  1 ｜ Ben Böhmer, Tinlicker", "Ben Böhmer") == "Emotional House 2024 - Vol 1 | Ben Böhmer, Tinlicker" && setName("Maldonado at dusk", "Maldo") == "Maldonado at dusk", "a name that only starts like the artist stays whole")
    check(LookPlan.missing(emptyList()).size == LookPiece.entries.sumOf { p -> p.sizes.map { it == LookSize.SMALL }.distinct().size }, "an empty Home can have everything")
    val four = List(4) { i -> LookItem(listOf(LookPiece.CONNECTED, LookPiece.AHEAD, LookPiece.REACTIONS, LookPiece.PARTY)[i], LookSize.SMALL) }
    check(LookPlan.groups(four).map { it.size } == listOf(3, 1), "at most three figures in a row")
    check(LookPlan.linked(9600, true, false) == "1.2 MB/s in" && LookPlan.linked(0, true, true) == "to the station" && LookPlan.linked(0, false, true) == "to listeners" && LookPlan.linked(0, false, false) == "looking", "what the figure of who is connected says")
    check(listOf("Tidewater", "Hello World", "Hello Worlds", "Eighteen letters!!", "Nineteen letters !!").map { LookPlan.titleSp(it) } == listOf(50f, 50f, 38f, 38f, 30f), "a set's name: 50, 38 over 11 letters, 30 over 18")
    // Never "in step" for more than 5 ms, or an output nobody measured.
    check(LookPlan.step(0.9, 0.9, true, "headphones", "±0.9 ms") == "in step, within ±0.9 ms", "in step")
    check(LookPlan.step(6.0, 24.0, true, "headphones", "±24 ms") == "within ±24 ms of everyone", "not in step at 24 ms")
    check(LookPlan.step(0.9, 80.0, false, "headphones", "±80 ms") == "on time · headphones not set", "an output nobody measured")
    check(LookPlan.step(Double.NaN, Double.NaN, true, "speaker", "—") == "getting the time", "no clock yet")
    for (c in listOf(0.2, 4.0, 50.0, 200.0)) for (h in listOf(0.3, 5.0, 5.1, 300.0)) for (m in listOf(true, false)) {
        val w = LookPlan.step(c, h, m, "speaker", "±x")
        if (w.startsWith("in step") && (h > 5.0 || (!m && c <= DOCK_WAIT_MS))) check(false, "in step where it isn't: $c $h $m")
        if (w.startsWith("in step") != dockStep(c, h, m, "speaker", "±x").startsWith("in step")) check(false, "the two Homes disagree: $c $h $m")
    }
    check(LookPlan.place("DROP", 166, 3, 4) == "Drop, bar 166, beat 3 of 4" && LookPlan.place("DROP", 166, 3) == "Drop, bar 166, beat 3" && LookPlan.place(null, 166, 3) == "Bar 166, beat 3" && LookPlan.place("", 0, 0) == "" && LookPlan.place("Break", 0, 2) == "Break", "where the music is, in words")
    check(LookPlan.ahead(true, false, 15_600) == listOf("4", "h", "20") && LookPlan.ahead(true, false, 3_900) == listOf("1", "h", "05") && LookPlan.ahead(true, false, 200) == listOf("3", "min") && LookPlan.ahead(true, true, null) == listOf("all") && LookPlan.ahead(false, false, 5) == listOf("none") && LookPlan.ahead(true, false, null) == listOf("none"), "music ahead, never a dash")
    check(LookPlan.length(5_400) == "1 h 30" && LookPlan.length(2_130) == "36 min" && LookPlan.length(3_575) == "1 h 00" && LookPlan.length(3_569) == "59 min" && LookPlan.megabytes(138_400_000) == "138 MB" && LookPlan.megabytes(1_120_000_000) == "1.1 GB" && LookPlan.rate(1.24e6) == "1.2 MB/s" && LookPlan.rate(640_000.0) == "640 kB/s", "lengths, sizes and speeds")
    check(LookPlan.plain("agrees · 0.4 ms apart") == "agrees, 0.4 ms apart" && LookPlan.plain("turn on ›") == "turn on", "one sentence, no signs")
}

/** Home as a stack of whole tiles: nothing over the edge wherever a swipe stops, every tile reachable, and a swipe goes as far as the finger meant. */
fun testFitPlan() {
    println("Home by whole tiles")
    fun t(h: Int, line: Int = 0, cost: Float = 2f, grows: Int = 0, top: Boolean = true) = if (line == 0) FitTile(listOf(h), grows = grows, top = top) else FitTile(listOf(h, line), listOf(0f, cost), grows, top)
    // Home as it comes: top bar, station, play, beat, clock, sources, small ones, event, react, party, mesh, sync, news, foot.
    fun home(plays: Boolean) = listOf(t(46), t(24, top = false), t(if (plays) 330 else 244), if (plays) t(84, 44, 2.5f) else t(0), t(164, 50, 5f, 64), t(298, 50, 4f), t(66), t(46), t(90, 50), t(148, 44, 1.5f), t(198, 44, 4f), t(182, 44), t(122, 56, 1.5f), t(48, top = false))
    fun high(w: FitWindow, tiles: List<FitTile>): Float { var h = 0f; for (i in w.from until w.to) { val x = tiles[i].high[w.styleOf(i)]; if (x > 0) h += (x + w.moreOf(i)) * w.zoom + if (h > 0) w.gap else 0f }; return h }
    var screens = 0; var emptiest = 0f
    for (plays in listOf(false, true)) for (room in 420..1300 step 10) for (gap in listOf(8, 20)) for (zoom in listOf(true, false)) {
        val tiles = home(plays); val w = FitPlan.windows(tiles, room, room - 80, 2, gap, zoom); screens++
        var ok = w.isNotEmpty() && w.first().from == 0 && w.last().to == tiles.size && w.zipWithNext().all { (a, b) -> b.from > a.from && b.from <= a.to }
        for ((n, q) in w.withIndex()) {
            val r = if (q.from > 2) room - 80 else room; val h = high(q, tiles)
            if (h > r + 0.6f || q.zoom !in 0.9499f..1.0121f || q.gap < gap / 2f - 0.01f || q.gap > 2 * gap + 0.01f || (!zoom && q.zoom != 1f)) ok = false
            if (n < w.lastIndex && room >= 700) emptiest = maxOf(emptiest, (r - h) / r)
        }
        val seen = FitPlan.screens(w).flatMap { w[it].from until w[it].to }.toSet(); if (seen.size != tiles.size) ok = false
        // As many long swipes back as it took, and Home is at its top again.
        var at = w.lastIndex; var n = 0; while (at > 0 && n < 30) { val b = FitPlan.back(w, at); if (b >= at) ok = false; at = b; n++ }; if (at != 0) ok = false
        if (!ok) check(false, "room $room, gap $gap, playing $plays, zoom $zoom: over the edge, missing or stuck")
    }
    check(true, "$screens kinds of screen: whole tiles at every stop, none skipped, none over the edge, and the way back")
    check(emptiest < 0.23f, "never much of a screen empty before the end (%.0f %% at worst)".format(emptiest * 100))
    val moto = FitPlan.windows(home(false), 810, 730, 2, 8)
    check(FitPlan.screens(moto).size == 2, "Home as it comes is two screens on the Moto")
    // Nine tenths of the next tile fit: gaps and sizes give for it. One tenth: it waits for the next stop.
    val near = FitPlan.windows(listOf(t(300), t(200, 44), t(200, 44), t(150), t(500)), 860, 860, 0, 8)[0]
    check(near.to == 4 && near.style.sum() == 0 && near.gap < 8f, "nine tenths of a tile fit: the gaps tighten and it is in")
    val tighter = FitPlan.windows(listOf(t(300), t(200, 44), t(200, 44), t(180), t(500)), 860, 860, 0, 8)[0]
    check(tighter.to == 4 && tighter.style.sum() == 0 && tighter.gap == 4f && tighter.zoom < 1f, "a little more is missing: everything a little smaller as well")
    val far = FitPlan.windows(listOf(t(300), t(260, 44), t(260, 44), t(300), t(500)), 860, 860, 0, 8)[0]
    check(far.to == 3 && far.style.sum() == 0 && far.gap > 8f, "a tenth of a tile fits: nothing shrinks, the gaps open and it waits whole")
    val hole = FitPlan.windows(listOf(t(300), t(200, 44, 1.5f), t(300), t(300), t(500)), 860, 860, 0, 8)
    check(hole[0].to >= 3 && high(hole[0], listOf(t(300), t(200, 44, 1.5f), t(300), t(300), t(500))) <= 860.5f, "a tile as a line only where it lets another in")
    check(FitPlan.windows(listOf(t(300), t(0, 44), t(200)), 860, 780, 0, 8)[0].let { it.to == 3 && it.style[1] == 0 }, "a tile with nothing to show doesn't turn up as a line")
    // Tiles with a screen of their own.
    fun full() = FitTile(listOf(700), full = true)
    fun foot() = FitTile(listOf(48), top = false)
    val own = FitPlan.windows(listOf(t(300), t(300), t(200), full(), t(400), t(300), full(), foot()), 860, 780, 0, 8)
    check(own.map { it.from to it.to } == listOf(0 to 3, 3 to 4, 4 to 6, 6 to 8), "a full tile stands alone, with only the foot on it, and the screens before it show all there is")
    check(FitPlan.next(own, 0) == 1 && FitPlan.next(own, 1) == 2 && FitPlan.back(own, 2) == 1 && FitPlan.back(own, 1) == 0, "a long swipe goes to a full tile and past it, both ways")
    val after = listOf(t(300), full(), t(200), t(300), t(400), full(), foot())
    check(FitPlan.order(after, 860, 780, 8) == listOf(0, 2, 3, 1, 4, 5, 6), "the next ones move up, so there's no half empty screen before a full tile")
    check(FitPlan.order(home(true), 860, 780, 8) == home(true).indices.toList(), "with no full tile the order stays")
    check(FitPlan.order(listOf(t(800), full(), t(200), foot()), 860, 780, 8) == listOf(0, 1, 2, 3), "a screen that is full already takes nothing more")
    val one = FitPlan.windows(listOf(t(300), FitTile(listOf(50, 164), listOf(0f, -2f), 120), t(200)), 860, 780, 0, 8)[0]
    check(one.style[1] == 1 && one.more[1] == 120, "all of Home on one screen: the clock takes what is left")
    // Long swipes alone show every tile, whatever fills the screen and wherever it stands (Moto, 26 Dec 2026: six tiles were jumped over on the way to a full one).
    var ways = 0; var missed = ""; var uneven = 0
    for (plays in listOf(false, true)) for (room in 500..1100 step 10) for (at in 3..12) for (many in 1..2) {
        val all = ArrayList(home(plays)); repeat(many) { all.add(at, full()) }; val tiles = FitPlan.order(all, room, room - 80, 8).map { all[it] }
        val w = FitPlan.windows(tiles, room, room - 80, 2, 8); val on = FitPlan.screens(w); ways++
        val gone = tiles.indices.filter { i -> tiles[i].high[0] > 0 && on.none { i in w[it].from until w[it].to } }
        if (gone.isNotEmpty() && missed.isEmpty()) missed = "$gone at $room, full at $at x$many, plays $plays: ${w.map { it.from to it.to }}"
        val back = arrayListOf(w.lastIndex); while (back.last() > 0) back.add(FitPlan.back(w, back.last()))
        val lost = tiles.indices.filter { i -> tiles[i].high[0] > 0 && back.none { i in w[it].from until w[it].to } }
        if (lost.isNotEmpty() && missed.isEmpty()) missed = "on the way back $lost at $room, full at $at x$many: ${w.map { it.from to it.to }}"
        // From the end the way may differ, as the last screen is as full as it can be; from a full tile it never does.
        if (on.zipWithNext().any { (a, b) -> w[b].full && FitPlan.back(w, b) != a }) uneven++
    }
    check(missed.isEmpty(), "$ways Homes with full screens: long swipes show every tile, there and back $missed")
    check(uneven == 0, "back from a full screen is the screen before it, as it was ($uneven)")
    // The music starts: the player grows and the beat counter comes, and the same tiles still fit, only closer (Moto, 26 Dec 2026: the fit was found and not used).
    fun moto(main: Int, beat: Int) = listOf(t(44), t(20), t(main), t(beat, 44), t(278, 50), t(66), full(), t(48))
    val quiet = FitPlan.windows(moto(245, 84), 854, 782, 2, 8)[0]; val plays = FitPlan.windows(moto(326, 118), 854, 782, 2, 8)[0]
    fun low(w: FitWindow, high: List<FitTile>) = (w.from until w.to).sumOf { ((high[it].high[w.styleOf(it)] + w.moreOf(it)) * w.zoom).toDouble() } + (w.to - w.from - 1) * w.gap
    check(quiet.to == plays.to && quiet.style.toList() == plays.style.toList() && quiet.face() != plays.face(), "the same tiles, closer together, count as another fit")
    check(low(plays, moto(326, 118)) <= 855 && low(quiet, moto(326, 118)) > 900, "which the screen needs: the old one would hang ${low(quiet, moto(326, 118)).toInt() - 854} dp over the edge")
    val huge = FitPlan.windows(listOf(t(100), t(1200, 1000), t(100)), 700, 700, 0, 8)
    check(huge.count { it.from == 1 } == 2 && huge.last { it.from == 1 }.shift == 300 && huge.last().to == 3, "a tile higher than the screen: seen in steps, down to its own end")
    check(FitPlan.windows(emptyList(), 700, 700, 0, 8).isEmpty() && FitPlan.windows(home(false), 0, 0, 2, 8).isEmpty(), "nothing to show, or no room yet")
    fun up(h: Int, big: Int, gain: Float) = FitTile(listOf(h, big), listOf(0f, -gain))
    val roomy = FitPlan.windows(listOf(t(300), up(50, 164, 2f), up(50, 298, 1.5f), t(200)), 860, 780, 0, 8)
    check(roomy.size == 1 && roomy[0].style.toList() == listOf(0, 1, 0, 0), "Compact with room to spare: the clock opens up, the sources wouldn't fit as well")
    val tight = FitPlan.windows(listOf(t(300), up(50, 164, 2f), up(50, 298, 1.5f), t(400)), 860, 780, 0, 8)
    check(tight.size == 1 && tight[0].style.sum() == 0, "no room: both stay lines, still one screen")
    // Swipes. Ten tiles of 100, four to a screen.
    val ten = FitPlan.windows(List(10) { t(100) }, 424, 424, 0, 8); val path = FloatArray(ten.size) { it * 108f }
    fun land(from: Int, moved: Float, carry: Float = 0f) = FitPlan.land(ten, path, from, path[from] + moved, carry, 500f)
    check(land(0, 60f) == 1 && land(0, 35f, 20f) == 1 && land(2, -60f) == 1, "a short swipe: one tile, either way")
    check(land(0, 200f) == 2 && land(5, -200f) == 3, "twice as far: two tiles")
    check(land(0, 90f, 200f) == 4 && land(0, 300f) == 4 && land(6, -300f) == ten.indexOfFirst { it.to >= ten[6].from }, "a long or a fast one: the whole screen")
    check(land(0, 400f, 3000f) == 4 && land(0, 12f) == 0 && land(0, -300f) == 0 && land(ten.lastIndex, 300f) == ten.lastIndex, "never more than a screen, nothing for a twitch, and no further than the ends")
    // Full screen goes round: from the last tile to the first, and back.
    fun round(from: Int, moved: Float, carry: Float = 0f) = FitPlan.land(ten, path, from, path[from] + moved, carry, 500f, true)
    val end = ten.lastIndex
    check(FitPlan.rings(ten) && !FitPlan.rings(ten.take(1)) && !FitPlan.rings(emptyList()), "it goes round where nothing stands at both ends")
    check(round(end, 200f) == ten.size && round(end, 40f, 200f) == ten.size && round(end, 480f) == ten.size && round(0, -200f) == -1, "on from the last is the first, back from the first is the last")
    check(round(end, 10f) == end && round(0, -10f) == 0 && round(end, 0f) == end && land(end, 200f) == end && land(0, -200f) == 0, "hardly a movement stays, and elsewhere the ends are ends")
    check((0..end).all { k -> listOf(60f, 200f, 480f).all { d -> (k == end || round(k, d) == land(k, d)) && (k == 0 || round(k, -d) == land(k, -d)) } }, "between the ends nothing is different")
    check(FitPlan.seam(4f, 4) == -1f && FitPlan.seam(0f, 4) == -1f && FitPlan.seam(2.5f, 4) == -1f && FitPlan.seam(4.25f, 4) == .25f && FitPlan.seam(5f, 4) == 1f && FitPlan.seam(-.75f, 4) == .25f && FitPlan.seam(-1f, 4) == 0f, "the way between the ends, from either side")
    check(FitPlan.rubber(100f, 200f) in 30f..60f && FitPlan.rubber(-5000f, 200f) in -200f..-180f && FitPlan.rubber(0f, 200f) == 0f, "past the end it gives less and less")
    val t0 = System.nanoTime(); repeat(20) { FitPlan.windows(home(true), 890, 810, 2, 8) }; val ms = (System.nanoTime() - t0) / 2e7
    check(ms < 40, "worked out in %.1f ms".format(ms))
}

/** The pencil drawings and what the sound pages say (hand-offs 98 and 103). */
fun testSoundPlan() {
    fun check(what: String, ok: Boolean) = check(ok, what)
    val assets = java.io.File("android/app/src/main/assets")
    val art = PencilPlan.read(java.io.File(assets, "pencils.bin").readBytes())
    check("pencil: all 17 drawings are there, all the way round or half, and the three for holding have two views", art.size == 17 && art.all { (n, v) -> if (n.startsWith("hold-")) v.size == 2 else v.size in listOf(48, 96) })
    val phone = (0 until 96).map { PencilPlan.phone(it) }; fun wide(v: List<PencilStroke>) = v.filter { it.kind == 0 }.flatMap { k -> k.xy.filterIndexed { i, _ -> i % 2 == 0 } }.let { it.max() - it.min() }
    check("pencil: the phone is drawn from every side, inside the picture, and is thin from the edge", phone.all { v -> v.size > 6 && v.all { k -> k.xy.size >= 4 && k.xy.all { it in 0f..1f } } } && wide(phone[0]) > 0.4f && wide(phone[24]) < 0.08f && wide(phone[48]) > 0.4f)
    check("pencil: outlines know how they move, hatching stays on the paper, and the phone's lines go where the next view has them", art.values.all { v -> v.all { s -> s.all { k -> if (k.kind < 2) k.move?.size == k.xy.size else k.move == null } } } && art["over-ear"]!![8].any { k -> k.move?.any { it != 0f } == true } &&
        PencilPlan.phone(3).last { it.kind == 0 }.let { a -> val b = PencilPlan.phone(4).last { it.kind == 0 }; a.xy.indices.all { Math.abs(a.xy[it] + a.move!![it] - b.xy[it]) < 0.002f } })
    check("pencil: every stroke is inside the picture", art.values.all { v -> v.all { s -> s.isNotEmpty() && s.all { k -> k.kind in 0..3 && k.press in 0f..1f && k.xy.all { it in -0.02f..1.02f } } } })
    val line = PencilPlan.along(floatArrayOf(0f, 0f, 1f, 0f), 300f)
    check("pencil: a straight line stays straight, in steps of a sixtieth", line.size == 2 * 61 && line[120] == 300f && (0..60).all { line[2 * it + 1] == 0f })
    val curve = PencilPlan.along(floatArrayOf(0.1f, 0.1f, 0.5f, 0.3f, 0.9f, 0.1f), 300f)
    check("pencil: a curve goes through its points", (0 until curve.size / 2).any { Math.hypot(curve[2 * it] - 150.0, curve[2 * it + 1] - 90.0) < 0.01 } && Math.abs(curve[curve.size - 2] - 270f) < 0.01f)
    val rules = PencilPlan.rules(java.io.File(assets, "pencil-rules.txt").readText())
    val json = java.io.File("design/assets/bluetooth/devices.json").readText(); val named = ArrayList<Pair<String, String>>()
    for (m in Regex("\"drawing\": \"([a-z-]+)\",\\s*\"names\": \\[([^\\]]*)\\]").findAll(json)) for (n in Regex("\"([^\"]+)\"").findAll(m.groupValues[2])) named.add(n.groupValues[1] to m.groupValues[1])
    val wrong = named.filter { PencilPlan.named(rules, it.first) != it.second }
    check("pencil: all ${named.size} names get their drawing" + if (wrong.isEmpty()) "" else ", but not $wrong", named.size > 190 && wrong.isEmpty())
    check("pencil: every rule's drawing exists", rules.all { it.drawing in art })
    check("pencil: names lose what the phone and the owner added", PencilPlan.cleanName("LE_WH-1000XM5") == "WH-1000XM5" && PencilPlan.cleanName("Anna's AirPods Pro") == "AirPods Pro" && PencilPlan.cleanName("Galaxy Buds (3F1A)") == "Galaxy Buds" && PencilPlan.cleanName("YY2954") == "WH-1000XM5" && PencilPlan.cleanName("Car Stereo") == "Car")
    fun of(n: String, k: OutputKind, i: OutputIcon) = PencilPlan.drawing(rules, n, k, i)
    check("pencil: a car is a car, whatever its name, but a truck", of("My Bluetooth 7", OutputKind.CAR, OutputIcon.BT_HEADPHONES) == "car" && of("RAM 1500", OutputKind.CAR, OutputIcon.BT_HEADPHONES) == "pickup")
    check("pencil: an unknown name goes by its kind, the phone's own speaker has none", of("Zyx", OutputKind.HEADPHONES, OutputIcon.BT_EARBUDS) == "stem-buds" && of("Zyx", OutputKind.PORTABLE_SPEAKER, OutputIcon.BT_SPEAKER) == "box-speaker" && of("Zyx", OutputKind.HEADPHONES, OutputIcon.WIRED) == "over-ear" && of("Phone", OutputKind.PHONE_SPEAKER, OutputIcon.SPEAKER) == null)
    val good = earcupWorth(180.0, 4.0, 5.0, true, "Press"); val loose = earcupWorth(180.0, 22.0, 12.0, true, "Press"); val far = earcupWorth(180.0, 41.0, 21.0, true, "Press"); val one = earcupWorth(180.0, Double.NaN, 5.0, true, "Press"); val odd = earcupWorth(-30.0, 2.0, 3.0, true, "Press")
    check("sound: a good test is used, an unsteady one may be, a scattered one can't", good.good && good.advised && !loose.good && loose.usable && loose.word == "Unsteady" && !far.usable && far.word == "Try again")
    check("sound: one run is never good, and earlier than the phone is never advised", one.word == "Unsteady" && !odd.advised && odd.usable && odd.word == "Unusual")
    check("sound: a phone in the speaker test is judged at 5 and 15 ms", speakerWorth(true, 4.9).good && speakerWorth(true, 14.9).usable && !speakerWorth(true, 15.0).usable && speakerWorth(false, 1.0).word == "Not heard")
    check("sound: early and late are words", sentSaid(18.49).first == "early" && sentSaid(-2.0).first == "late")
    check("sound: half the volume is loud enough", !volumeSaid(0).second && !volumeSaid(49).second && volumeSaid(50).second)
    check("sound: words that would run into each other are left out, this phone's first", marksThatFit(listOf(0f, 0.05f, 0.5f, 1f), 0.2f, 1) == setOf(1, 2, 3) && marksThatFit(listOf(0f, 0.05f, 0.5f), 0.2f) == setOf(0, 2))
    check("sound: the furthest apart", furthest(listOf(0.0, 1.24, -1.0)) == 2.24 && furthest(listOf(5.0)) == 0.0)
    check("sound: every place has a title, a line and advice", Placing.entries.all { it.headline().isNotEmpty() && it.brief().isNotEmpty() && it.better().isNotEmpty() })
}

/** The sentences of the people pages (hand-off 102), and the map of where a set came from. */
fun testPeoplePlan() {
    fun check(what: String, ok: Boolean) = check(ok, what)
    fun card(clock: Double = 1.0, delay: Double = 0.5) = PartyCard("Phone", true, true, PartyOut.SPEAKER, clock, delay, 0)
    fun guest(c: PartyCard, gap: PartyGap? = null) = PartyGuest("k", "TEAL PLUM OTTER", c, 0L, "", gap)
    check("party: nobody", partySaid(false, null, emptyList(), 0).head == "Nobody here yet")
    check("party: one nearby", partySaid(false, null, emptyList(), 1).head == "1 person nearby")
    check("party: joined alone", partySaid(true, card(), emptyList(), 0).head == "Waiting for one more")
    check("party: in step", partySaid(true, card(), listOf(guest(card()), guest(card())), 0).let { it.head == "3 people, in step" && it.what.startsWith("Everyone here is within ") })
    check("party: far apart isn't in step", partySaid(true, card(40.0), listOf(guest(card(40.0))), 0).head == "2 people here")
    check("party: an unmeasured speaker is said", partySaid(true, card(), listOf(guest(card(delay = Double.NaN))), 0).what.startsWith("One speaker isn't measured"))
    check("party: a wrong clock comes first", partySaid(true, card(), listOf(guest(card(), PartyGap(27.0, 0.3, 0.2, 0.2, 0L, 5)), guest(card(), PartyGap(0.1, 0.3, 0.2, 0.2, 0L, 5))), 0).amber)
    fun sw(vararg n: String, first: String? = null, sending: Int = 0, station: Boolean = true, offline: Boolean = false, only: Boolean = false, relayed: Boolean = false, near: Boolean = false) = swarmSaid(n.toList(), first, sending, station, offline, only, relayed, near)
    check("swarm: on a hotspot", sw("Lilac Peach Bee", near = true).let { it.endsWith("with the phones on this Wi-Fi only: nothing goes out over mobile data.") && "only receiving" !in it } && "Wi-Fi only" !in sw("Lilac Peach Bee", only = true))
    check("swarm: looking", sw(station = false).startsWith("Looking for"))
    check("swarm: offline", sw(station = false, offline = true).startsWith("The station is offline"))
    check("swarm: first here", sw().startsWith("You're the first"))
    check("swarm: one on this Wi-Fi", sw("A", first = "lan", sending = 1) == "A is on your Wi-Fi: music between you never leaves the building. They're sending you music now, on the bright line.")
    check("swarm: two", sw("A", "B", sending = 1) == "A and B are also listening. One is sending you music now, on the bright line.")
    check("swarm: many", sw("A", "B", "C", "D", "E", sending = 2) == "Five listeners and the station. Two are sending you music now, on the bright lines.")
    check("swarm: mobile data", sw("A", "B", only = true).endsWith("nothing goes out over your mobile data."))
    check("link words", linkSaid("lan", 4) == "On this Wi-Fi · 4 ms away" && linkSaid(null, 4) == "Connecting" && linkSaid("relayed", null) == "Through a relay")
    check("squares: at most 312", listOf(1, 300, 3600, 7200, 40_000, 86_400).all { s -> Math.ceil(s / squareSeconds(s).toDouble()) <= 312 })
    check("squares: an hour and a half", squareSeconds(5400) == 20)
    val from = ByteArray(10) { if (it < 4) 1 else if (it < 9) 2 else 0 }
    check("squares: the one who sent most", squares(from, 1, 10, 5).toList() == listOf(1, 2))
    check("squares: 4 s blocks", squares(byteArrayOf(1, 2, 2), 4, 12, 4).toList() == listOf(1, 2, 2))
    check("squares: shorter than its blocks say", squares(byteArrayOf(1, 2, 2), 4, 9, 5).toList().size == 2)
    check("per cent: not all, not none", percent(999, 1000) == 99 && percent(1, 1000) == 1 && percent(5, 5) == 100 && percent(0, 5) == 0 && percent(0, 0) == 0)
}

/** What this phone learns about its own boot clock (HoldLearnPlan.kt): the maths, the rules, and the Moto's real hold of 27 to 31 Dec 2026. */
fun testHoldLearn() {
    println("Hold time, learnt on this phone")
    fun check(what: String, ok: Boolean) = check(ok, what)
    fun s(x: Double) = (x * 1e9).toLong()
    fun raw(at: Double, off: Long) = ClockFit(s(at), off, 0.0, 23e6, NtpFitter.UNKNOWN_DRIFT)
    fun ntp(at: Double, off: Double, slept: Double = 0.0) = HoldTimeFix(HoldSource.NTP, s(at), off.toLong(), 24e6, s(slept))
    // A phone with a known a and b: battery 20 to 32 C over six hours, a round every half hour with 2 ms of scatter.
    val a = -3.0; val b = 0.2
    fun warm(t: Double) = 26 + 6 * sin(t / 21600 * 2 * Math.PI)
    class Phone(val l: HoldLearner = HoldLearner().also { it.startBoot(1) }, seed: Int = 5) {
        val rnd = java.util.Random(seed.toLong()); var t = 1000.0; var off = 0.0
        fun drift(to: Double) { while (t < to - 1e-6) { val d = minOf(300.0, to - t); l.temp(s(t), warm(t)); off += (a + b * (warm(t + d / 2) - 25)) * d * 1e3; t += d } ; l.temp(s(t), warm(t), true) }
        fun day(hours: Double) { val end = t + hours * 3600; while (t < end) { l.fix(ntp(t, off + rnd.nextGaussian() * 2e6)); drift(t + 1800) } }
    }
    val fresh = Phone(); fresh.l.fix(ntp(fresh.t, 0.0)); fresh.drift(fresh.t + 40000)
    check("hold learn: before anything is learnt nothing is changed", fresh.l.correct(raw(1000.0, 0), s(fresh.t), 0L) == null && fresh.l.facts().stage == HoldStage.NOTHING_YET && fresh.l.model.ppm(5.0) == 0.0)
    val ph = Phone(); ph.day(30.0); val m = ph.l.model
    check("hold learn: finds a = %.2f and b = %.3f of -3 and 0.2 (+/- %.2f, %.3f)".format(m.a, m.b, m.seA, m.seB), abs(m.a - a) < 3 * m.seA && abs(m.b - b) < 3 * m.seB && m.seA < 0.3 && m.seB < 0.05)
    check("hold learn: 30 h, ${ph.l.pairs} pairs, is learnt", ph.l.facts().let { it.stage == HoldStage.LEARNT && it.need == HoldNeed.NOTHING && it.points.size in 10..60 && abs(it.hoursLearnt - 29.5) < 0.1 })

    // Rules for a pair.
    fun pairs(slept: Double = 0.0, dt: Double = 3600.0, move: Double = 0.0, temps: List<Double> = listOf(0.0, 1800.0, 3600.0)): Int {
        val l = HoldLearner(); l.startBoot(1); for (x in temps) l.temp(s(1000 + x), 25.0, true)
        l.fix(ntp(1000.0, 0.0)); l.fix(ntp(1000 + dt, move, slept)); return l.pairs
    }
    check("hold learn: an hour awake counts, 20 minutes is the least", pairs() == 1 && pairs(dt = 1200.0) == 1 && pairs(dt = 1190.0) == 0)
    check("hold learn: a pair counts awake or asleep", pairs(slept = 350.0) == 1 && pairs(slept = 3600.0) == 1)
    fun fiveHours(temps: List<Double>): HoldLearner { val l = HoldLearner(); l.startBoot(1); for (x in temps) l.temp(s(1000 + x), 25.0, true); l.fix(ntp(1000.0, 0.0)); l.fix(ntp(19000.0, 18000 * 1e3)); return l }
    val blind = fiveHours(listOf(0.0, 18000.0)); val seen = fiveHours(List(6) { it * 3600.0 })
    check("hold learn: a pair with 5 hours of no temperature counts for less", blind.pairs == 1 && seen.pairs == 1 && seen.model.seA < 0.3 && blind.model.seA > 3 && blind.model.a < seen.model.a)
    check("hold learn: more than 20 ppm is skipped", pairs(move = 3600 * 21e3) == 0 && pairs(move = 3600 * 19e3) == 1)
    val mixed = HoldLearner().also { it.startBoot(1); it.temp(s(1000.0), 25.0); it.fix(ntp(1000.0, 0.0)); it.fix(HoldTimeFix(HoldSource.GPS, s(3000.0), 0, 1e5, 0)) }
    check("hold learn: two sources never make a pair", mixed.pairs == 0)

    // Sleep: a phone at 25 C for five days, asleep for half of every second stretch of 6 hours, whose clock runs 1.5 ppm slower while it sleeps.
    val dozy = HoldLearner(); dozy.startBoot(1); val rnd = java.util.Random(8); var dozed = 0.0; var dozyOff = 0.0
    for (i in 0..120) { val at = 1000 + i * 3600.0; dozy.temp(s(at), 25.0, true); dozy.fix(ntp(at, dozyOff + rnd.nextGaussian() * 2e6, dozed)); val z = if (i / 6 % 2 == 1) 1800.0 else 0.0; dozed += z; dozyOff += 1.0 * 3600e3 - 1.5 * z * 1e3 }
    check("hold learn: finds c = %.2f of -1.5 (+/- %.2f), %.1f h of %.1f asleep".format(dozy.model.c, dozy.model.seC, dozy.hoursAsleep, dozy.hours), abs(dozy.model.c + 1.5) < 3 * dozy.model.seC && dozy.model.seC < 0.5 && abs(dozy.hoursAsleep - 30) < 0.01 && dozy.facts().seC == dozy.model.seC)
    check("hold learn: never seen asleep, sleep stays unknown", ph.l.model.c == 0.0 && abs(ph.l.model.seC - 15) < 1e-9 && ph.l.facts().hoursAsleep == 0.0)

    // Another boot: the model stays, its fixes and temperatures don't.
    val again = HoldLearner.decode(ph.l.encode())
    check("hold learn: the file gives back the same", again.encode() == ph.l.encode() && again.model.a == m.a && HoldLearner.decode("v 2\nz nonsense").pairs == 0 && HoldLearner.decode(ph.l.encode().replace("v 2", "v 1")).pairs == 0)
    val n0 = again.pairs; again.startBoot(2); again.temp(s(200000.0), 25.0); again.fix(ntp(200000.0, 9e9))
    check("hold learn: a restart of the phone keeps the model and forgets the fixes", again.pairs == n0 && again.model.a == m.a && again.model.b == m.b)

    // A hold of 10 h, with a restore half way.
    val t0 = ph.t; val off0 = ph.off; val held = raw(t0, off0.toLong())
    ph.drift(t0 + 18000); val one = ph.l.correct(held, s(ph.t), 0L)!!
    val swaps = HoldSwaps(); swaps.put(held, one)
    ph.drift(t0 + 36000); val two = ph.l.correct(swaps.rawOf(one.fit), s(ph.t), 0L)!!
    val truth = s(ph.t) + ph.off.toLong()
    check("hold learn: the corrected fit is saved as it was measured", swaps.rawOf(one.fit) === held && swaps.rawOf(held) === held && swaps.movedMs(one.fit) == one.movedMs && swaps.movedMs(held) == null)
    check("hold learn: two restores correct once: %.1f ms out after 10 h, %.1f without".format((two.fit.utcAt(s(ph.t)) - truth) / 1e6, (held.utcAt(s(ph.t)) - truth) / 1e6),
        abs(two.fit.utcAt(s(ph.t)) - truth) < 8e6 && abs(held.utcAt(s(ph.t)) - truth) > 60e6 && abs(two.movedMs - (two.fit.utcAt(s(ph.t)) - held.utcAt(s(ph.t))) / 1e6) < 1e-3)
    check("hold learn: the bound never grows by less than 5 ppm, from the measured fit on", two.fit.growth >= 5e-6 && two.growthPpm >= 5.0 && two.fit.err0 >= held.err0 + 36000 * 5e3 && two.fit.err0 < held.errAt(s(ph.t)))
    check("hold learn: a fit whose own bound grows by less is left alone", ph.l.correct(ClockFit(held.boot0, held.off0, 0.0, held.err0, 5e-6), s(ph.t), 0L) == null)
    val cold = HoldLearner.decode(ph.l.encode()); cold.temp(s(ph.t + 3000), -30.0, true)
    val even = HoldLearner().also { l -> l.startBoot(1); for (i in 0..20) { l.temp(s(1000 + i * 3600.0), 25.0, true); l.fix(ntp(1000 + i * 3600.0, i * 3600 * 1e3)) }; l.temp(s(80000.0), 2.0, true) }
    check("hold learn: a cold it knows nothing of is left alone", even.learnt && even.correct(raw(73000.0, 0), s(80000.0), 0L) == null)
    val gap = HoldLearner.decode(ph.l.encode()); gap.temp(s(ph.t + 18000), warm(ph.t), true)
    val wide = gap.correct(raw(ph.t - 90000, 0), s(ph.t + 18000), 0L)!!
    check("hold learn: five hours of thirty with no temperature widen the bound", wide.span.gapNs == s(18000.0) && wide.fit.err0 > 23e6 + 108000 * wide.growthPpm * 1e3 + 18000 * 25 * abs(m.b) * 1e3)
    val blindEnd = gap.fix(ntp(ph.t + 18000, 5e6), raw(ph.t - 3600, 0))!!
    check("hold learn: five hours of six with none: left alone, and scored as not corrected", gap.correct(raw(ph.t - 3600, 0), s(ph.t + 18000), 0L) == null && !blindEnd.applied && blindEnd.missLearntMs == blindEnd.missPlainMs)

    val awake = ph.l.correct(held, s(ph.t), 0L)!!; val slept = ph.l.correct(held, s(ph.t), s(36000.0))
    check("hold learn: a long sleep it never learnt from is left alone, and says so", awake.growthPpm < 6.5 && slept == null && ph.l.left == HoldLeft.NOT_LEARNT_ASLEEP)
    check("hold learn: a nap of a thirtieth of the hold is not", ph.l.correct(held, s(ph.t), s(1080.0)) != null && ph.l.left == null)
    swaps.leave(held, HoldLeft.NOT_LEARNT_ASLEEP)
    check("hold learn: the reason belongs to that held time only", swaps.whyLeft(held) == HoldLeft.NOT_LEARNT_ASLEEP && swaps.whyLeft(two.fit) == null && ph.l.facts(null, swaps.whyLeft(held)).heldLeft == HoldLeft.NOT_LEARNT_ASLEEP)
    val dozyRaw = raw(1000 + 100 * 3600.0, 0); val dozyFix = dozy.correct(dozyRaw, s(1000 + 120 * 3600.0), s(10 * 3600.0))
    check("hold learn: once learnt asleep, a hold slept through half is corrected", dozyFix != null && abs(dozyFix.movedMs - 72 * (1.0 + 0.5 * -1.5)) < 12)

    // Android's own time: a change is one fix, and it only teaches.
    val os = HoldLearner.decode(ph.l.encode()); val osAt = s(ph.t + 60)
    val none1 = os.osTime(5000, 5000, osAt, 0L); val none2 = os.osTime(4999, 5001, osAt + s(60.0), 0L); val none3 = os.osTime(5002, 5002, osAt + s(120.0), 0L)
    val back = HoldLearner.decode(os.encode()); val step = back.osTime(5040, 5040, osAt + s(3720.0), s(1000.0))!!
    check("hold learn: Android's time: the first reading and a standing one give no fix, a change gives one, also after the app restarted", none1 == null && none2 == null && none3 == null && step.src == HoldSource.ANDROID && step.off == 5_040_000_000L && step.boot == osAt + s(1920.0) && abs(step.boundNs - 38e6) < 1)
    val scoresWas = back.facts().scores.size; val pairsWas = back.pairs
    check("hold learn: Android's time never ends a hold", back.fix(step, held, two.fit, 1L) == null && back.facts().scores.size == scoresWas && back.pairs == pairsWas && HoldSource.ANDROID.clock == null)
    val still = back.fix(ntp(ph.t + 4000, ph.off), held, two.fit, 2L)
    check("hold learn: the hold it came in is still scored at the next real fix", still != null && still.src == Source.NTP && still.applied && abs(still.holdHours - 40000 / 3600.0) < 0.01)
    val osBoot = HoldLearner.decode(back.encode()); osBoot.startBoot(77)
    check("hold learn: Android's last time is forgotten with the boot", osBoot.osTime(9000, 9000, s(500.0), 0L) == null)
    val code = java.io.File("android/app/src/main/java").walk().filter { it.extension == "kt" }.associate { f -> f.name to f.readLines().filter { l -> l.trimStart().let { !it.startsWith("*") && !it.startsWith("/") } }.joinToString("\n") }
    val reads = code.filterValues { "currentNetworkTimeClock" in it }.keys; val names = code.filterValues { "HoldSource.ANDROID" in it }.keys
    val sets = Regex("FlowTime\\.[A-Za-z]+ = |reselect\\(|HoldStore\\.")
    check("hold learn: only HoldLearn reads Android's time ($reads, $names), and it sets no clock", reads == setOf("HoldLearn.kt") && names == setOf("HoldLearnPlan.kt") && listOf("HoldLearn.kt", "HoldLearnPlan.kt").none { sets.containsMatchIn(code[it]!!) })

    // The temperature chart: 60 h of a reading every 3 minutes with 5 h missing and a spike, and a restart of the phone on the way.
    val ch = HoldLearner(); ch.startBoot(1); val w0 = 1_798_000_000_000L; var up = 1000.0
    for (i in 0..1200) {
        if (i == 900) { ch.startBoot(2); up = 10.0 }
        up += 180; if (i in 700 until 800) continue
        ch.temp(s(up), if (i == 1000) 40.0 else 20 + 5 * sin(i / 60.0), true, w0 + i * 180_000L)
    }
    val tc = ch.facts().temps; val chAgain = HoldLearner.decode(ch.encode()).facts().temps
    check("hold learn: the temperature chart: 48 h thinned to ${tc.size}, the newest, the spike and the one gap kept, over a restart", tc.size == HoldLearner.MAX_CHART && tc.last().wallMs == w0 + 1200 * 180_000L &&
        tc.first().wallMs in w0 + 240 * 180_000L..w0 + 260 * 180_000L && tc.zipWithNext().all { (p, q) -> q.wallMs > p.wallMs } && tc.any { it.c == 40.0 } &&
        tc.filter { it.gapBefore }.map { it.wallMs } == listOf(w0 + 800 * 180_000L) && chAgain == tc)

    // Scores: before learning, and a worse result is written down as worse.
    val sc = HoldLearner.decode(ph.l.encode()); val was = sc.model.a
    val good = sc.fix(ntp(ph.t, ph.off, 0.0), held, two.fit, 7L)!!
    check("hold learn: the hold is scored: %.0f ms without, %.1f with".format(good.missPlainMs, good.missLearntMs), good.better && good.applied && abs(good.holdHours - 10) < 0.01 && good.missPlainMs > 60 && good.wallMs == 7L && sc.facts().scores.single() == good)
    val bad = HoldLearner.decode(ph.l.encode()); val worse = bad.fix(ntp(ph.t, off0), held)!!
    check("hold learn: a hold that didn't drift is scored as worse with learning", !worse.better && !worse.applied && abs(worse.missPlainMs) < 0.01 && worse.missLearntMs < -60)
    check("hold learn: scored with what was known before the fix", abs(worse.missLearntMs - two.movedMs) < 0.01 && bad.model.a != was)
    val short = HoldLearner.decode(ph.l.encode())
    check("hold learn: under half an hour is no hold", short.fix(ntp(t0 + 1500, off0), held) == null)

    // The Moto's hold: fixes (s of boot, us of UTC minus boot) and the battery's mean of every hour (single readings
    // miss the fast swings: the reference maths itself then goes from 59 to 171 ms out). In the hold: Android's own checks (+/- 12 to 18 ms), then the round that ended it.
    val fixes = listOf(1829 to 314817, 3539 to 318452, 5412 to 319700, 6646 to 320780, 7900 to 320969, 9151 to 320807, 10363 to 321377, 11579 to 321902, 12837 to 322289, 14037 to 322666, 15253 to 323352, 16531 to 324109, 18155 to 327381, 20874 to 331568, 22144 to 333703, 24154 to 335786, 27202 to 337511, 29184 to 340362, 31334 to 342588, 34650 to 347354, 36300 to 348616, 45147 to 357299, 50100 to 358878, 52214 to 360940, 56703 to 365050, 60686 to 366906, 103122 to 375243)
    val hourly = doubleArrayOf(26.3, 26.8, 23.6, 23.3, 24.4, 27.1, 27.5, 24.5, 25.7, 25.6, 25.1, 24.6, 24.6, 24.4, 24.6, 26.0, 26.0, 26.6, 25.9, 25.1, 23.3, 22.2, 21.5, 21.3, 21.2, 21.5, 21.8, 23.3, 24.9, 25.4, 19.7, 25.3, 24.1, 24.5, 23.3, 22.4, 21.5, 20.5, 19.6, 20.1, 22.0, 20.1, 16.8, 14.0, 11.3, 8.6, 7.5, 6.5, 7.9, 7.1, 5.3, 3.8, 3.1, 3.0, 3.0, 2.6, 2.2, 2.0, 2.2, 6.7, 13.1, 15.4, 14.3, 17.3, 23.3, 25.1, 26.0, 26.0, 25.9, 25.6, 25.4, 25.2, 24.8, 22.0, 17.6, 14.4, 12.3, 11.1, 10.2, 9.4, 8.7, 8.2, 9.0, 11.7, 15.4, 24.1, 20.5, 20.9, 21.3, 21.6, 21.8, 21.5, 21.7, 21.3, 27.5, 25.7, 19.9, 20.0, 24.1, 24.4, 20.5, 16.9, 15.7, 21.1, 26.4, 26.6, 23.6, 23.9, 26.0, 30.7, 30.1, 25.1, 25.2, 30.9, 33.2, 30.9, 23.7, 20.9, 20.3, 19.8, 19.4, 19.3, 27.6, 30.3, 29.6, 30.2, 28.7)
    val hourlySlept = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 359, 2177, 5394, 7410, 8467, 9744, 10975, 12206, 13437, 14669, 15859, 17065, 18296, 19507, 20738, 21969, 23180, 24411, 25642, 26729, 27961, 29192, 30852, 32669, 35713, 38037, 41135, 44114, 47337, 50579, 53698, 57224, 60770, 64341, 67896, 70269, 72838, 75417, 78164, 80649, 83341, 86060, 88710, 91042, 94077, 97621, 101175, 104730, 108293, 111870, 115451, 119006, 122581, 126159, 129340, 132880, 134078, 136291, 138952, 141657, 144173, 146960, 149541, 152138, 154498, 156733, 157593, 160622, 164174, 166875, 168965, 172463, 175923, 179196, 180900, 181493, 183567, 185493, 187716, 189924, 190011, 190011, 192120, 194564, 197291, 199970, 202395, 205104, 207713, 210329, 212788, 215277, 217751, 219104, 219293, 219293, 219473, 219473)    // s asleep since the boot, at every hour
    fun sleptAt(t: Double): Double { val k = (t / 3600).toInt().coerceAtMost(hourlySlept.size - 2); return hourlySlept[k] + (hourlySlept[k + 1] - hourlySlept[k]) * (t / 3600 - k) }
    val checks = listOf(129645 to 369000, 227652 to 48000, 303208 to -109000, 368024 to -189000, 433408 to -201000, 453173 to -190380)
    val moto = HoldLearner(); moto.startBoot(981)
    var h = 0
    fun warmTo(t: Double) { while (h < hourly.size && h * 3600.0 <= t) { moto.temp(s(h * 3600.0 + 1), hourly[h], true); h++ } }
    for ((t, o) in fixes) { warmTo(t.toDouble()); moto.fix(ntp(t.toDouble(), o * 1e3, sleptAt(t.toDouble()))) }
    val mm = moto.model
    val lastFix = fixes.last(); val kept = raw(lastFix.first.toDouble(), lastFix.second * 1000L)
    println("  moto: a %.2f b %.3f se %.2f %.3f, best se %.2f, %d pairs, learnt %s".format(mm.a, mm.b, mm.seA, mm.seB, mm.bestSe, moto.pairs, moto.learnt))
    var end = Double.NaN; var none = Double.NaN
    for ((t, o) in checks) {
        warmTo(t.toDouble()); val now = s(t.toDouble()); val sl = sleptAt(t.toDouble()) - sleptAt(lastFix.first.toDouble()); val c = moto.correct(kept, now, s(sl)); val sp = moto.span(kept.boot0, now)!!
        none = (kept.utcAt(now) - now - o * 1000L) / 1e6
        end = if (c == null) none else (c.fit.utcAt(now) - now - o * 1000L) / 1e6
        println("  moto %5.1f h: %6.0f ms without, %6.0f with (%s, %.0f to %.0f C, 2 se %.2f ppm, model alone %.0f)".format((t - lastFix.first) / 3600.0, none, end, if (c == null) "NOT corrected" else "+/- %.0f ms".format(c.fit.err0 / 1e6), sp.low, sp.high,
            2 * maxOf(mm.se(sp.low, sl / (t - lastFix.first)), mm.se(sp.high, sl / (t - lastFix.first))), none + mm.ppm(sp.mean, sl / (t - lastFix.first)) * 1e-3 * (t - lastFix.first)))
    }
    // Before the hold the phone had hardly slept, so its clock asleep wasn't learnt, and the hold (slept through for half) is left alone. The 154 and then 147 ms this
    // came to before were with the narrow prior for sleep (+/- 2 ppm); with +/- 15 it would now be left alone. One hold of one phone: it proves nothing about others.
    check("hold learn: the Moto's 97 h, learnt from before it only, is left alone: %.0f ms out, as without learning".format(end), moto.left == HoldLeft.NOT_LEARNT_ASLEEP && end == none && abs(none - 566) < 2)

    // The whole log as the phone would live it: rounds until the hold, then Android's five checks as they came (and the one of 26 Dec before them, where the
    // first interval starts). Each is predicted from the check before it, and only then learnt from. The last row ends at the round of 31 Dec.
    fun live(l: HoldLearner) { l.startBoot(981) }
    val new = HoldLearner(); val old = HoldLearner(0.0); val fixed = HoldLearner()       // with sleep; without; and with sleep but learning only until the hold
    val all = listOf(new, old, fixed); all.forEach(::live)
    val osChecks = listOf(64837 to 371000) + checks.dropLast(1)
    val events = (fixes.map { Triple(it.first, it.second, false) } + osChecks.map { Triple(it.first, it.second, true) }).sortedBy { it.first }
    var hh = 0; var before: Triple<Int, Int, Boolean>? = null; var sane = true; val helped = ArrayList<Boolean>()    // corrected, and nearer than uncorrected
    fun row(t: Int, o: Int, b: Triple<Int, Int, Boolean>) {
        val dt = (t - b.first).toDouble(); val share = (sleptAt(t.toDouble()) - sleptAt(b.first.toDouble())) / dt; val sp = new.span(s(b.first.toDouble()), s(t.toDouble()))!!
        val really = (o - b.second) / 1e3; val say = all.map { it.model.ppm(sp.mean, share) * dt * 1e-3 }
        println("  moto %5.1f to %5.1f h, %4.1f C, %3.0f%% asleep: moved %+5.0f ms; with sleep %+5.0f (miss %+4.0f); without %+5.0f (miss %+4.0f); taught only before the hold %+5.0f (miss %+4.0f)"
            .format(b.first / 3600.0, t / 3600.0, sp.mean, share * 100, really, say[0], really - say[0], say[1], really - say[1], say[2], really - say[2]))
        val got = new.correct(raw(b.first.toDouble(), b.second * 1000L), s(t.toDouble()), s(share * dt)); println("    " + (if (got == null) "left alone: ${new.left}" else "corrected") + ", c %+.2f +/- %.2f".format(new.model.c, new.model.seC))
        helped += got != null && abs(got.movedMs - really) < abs(really)
        got?.let { if (!(it.fit.growth >= 5e-6 && it.fit.err0 > 23e6 && it.movedMs.isFinite())) sane = false }
    }
    fun warm2(t: Int) { while (hh < hourly.size && hh * 3600.0 <= t) { all.forEach { it.temp(s(hh * 3600.0 + 1), hourly[hh], true) }; hh++ } }
    for (e in events) {
        warm2(e.first); val (t, o, android) = e
        if (android) { before?.let { row(t, o, it) }; before = e }
        val f = HoldTimeFix(if (android) HoldSource.ANDROID else HoldSource.NTP, s(t.toDouble()), o * 1000L, if (android) 20e6 else 24e6, s(sleptAt(t.toDouble())))
        new.fix(f); old.fix(f); if (t <= lastFix.first) fixed.fix(f)
        val m1 = new.model; if (!listOf(m1.a, m1.b, m1.c, m1.seA, m1.seB, m1.seC, m1.bestSe).all { it.isFinite() } || m1.seA <= 0) sane = false
    }
    warm2(checks.last().first); row(checks.last().first, checks.last().second, before!!)
    for ((l, n) in listOf(new to "with sleep", old to "without", moto to "at the hold")) l.model.let { println("  moto, %s: a %+.2f +/- %.2f, b %+.3f +/- %.3f, c %+.2f +/- %.2f; %d pairs, %.0f h, %.0f asleep".format(n, it.a, it.seA, it.b, it.seB, it.c, it.seC, l.pairs, l.hours, l.hoursAsleep)) }
    check("hold learn: the Moto's whole log, Android's checks learnt from: goes on without breaking", sane && new.learnt && new.hoursAsleep > 40)
    check("hold learn: once it had learnt asleep, the last three stretches are corrected, and nearer than without", helped == listOf(false, false, false, true, true, true))
    // The Galaxy's hold of 33.4 h with the app closed (30 Dec 2026): satellite checks (s of boot, us of UTC minus boot, good to 1 ms), and the battery as the app
    // read it, 29.5 h of the hold unread. Then Android's own record of the hold, the mean of every hour (its battery "temp"
    // only; a first version read "ap_temp" and the like as tenths of a degree and had 4 C where it was 25). Suspended for 36% of the hold
    // (Android's battery history); before it the time asleep is taken as none.
    val sat = listOf(1044 to 988271, 2291 to 992870, 3784 to 998390, 5035 to 1003289, 6496 to 1008920, 7886 to 1014468, 15188 to 1043126, 19293 to 1057468, 22717 to 1068745, 24185 to 1073985, 25763 to 1078882, 26965 to 1082433, 33137 to 1101797,
        34913 to 1108121, 44044 to 1137222, 101012 to 1273554, 102234 to 1278629, 163453 to 1190919, 164655 to 1194394, 165857 to 1197623, 167059 to 1199733, 168261 to 1201382, 170874 to 1187294, 172220 to 1182950, 183460 to 1176862,
        193281 to 1188577, 204997 to 1196080, 241919 to 1242112)
    val satEnd = 362007 to 981478
    val appC = listOf(231 to 25.8, 354 to 26.9, 415 to 28.1, 595 to 29.3, 785 to 30.5, 1086 to 29.2, 1147 to 27.3, 1448 to 28.6, 2050 to 29.1, 2187 to 29.1, 2668 to 29.8, 2970 to 29.7, 3271 to 29.6, 3442 to 29.5, 3743 to 29.5, 3815 to 29.5, 4297 to 29.7,
        4538 to 30.5, 4658 to 30.5, 5080 to 31.3, 5381 to 30.7, 5682 to 30.2, 5788 to 30.0, 6390 to 29.6, 6692 to 29.5, 7053 to 29.3, 7239 to 29.1, 7748 to 29.5, 8321 to 29.8, 8818 to 29.8, 9467 to 30.0, 9846 to 29.8, 10056 to 29.7, 10222 to 29.7,
        10491 to 29.8, 11200 to 29.8, 11372 to 30.0, 11532 to 30.1, 11992 to 29.8, 12126 to 29.5, 12417 to 29.5, 12740 to 29.5, 13139 to 29.5, 13199 to 28.2, 13301 to 28.2, 13459 to 28.2, 13706 to 28.2, 13835 to 28.2, 14120 to 28.2, 14872 to 28.2,
        15581 to 28.2, 16363 to 28.2, 16514 to 28.2, 16689 to 28.2, 16899 to 28.2, 17688 to 28.2, 18031 to 28.2, 18754 to 27.0, 18893 to 27.0, 19144 to 27.0, 20766 to 27.0, 21189 to 27.0, 22617 to 27.0, 23098 to 28.2, 23400 to 29.4, 23520 to 29.4,
        24002 to 28.2, 24243 to 28.2, 24604 to 27.0, 24604 to 27.0, 24966 to 27.0, 25267 to 27.0, 25568 to 27.0, 25869 to 27.0, 26170 to 27.0, 26472 to 27.0, 26773 to 27.0, 27074 to 27.0, 27375 to 27.0, 31833 to 28.3, 33416 to 28.3, 35187 to 28.3,
        41443 to 28.3, 41564 to 28.3, 44334 to 28.3, 47899 to 27.5, 48204 to 27.5, 49830 to 26.3, 56394 to 25.1, 73164 to 25.1, 74007 to 25.1, 74390 to 25.1, 74691 to 26.3, 75038 to 26.3, 75219 to 27.6, 75340 to 28.9, 75641 to 30.4, 76243 to 31.9,
        77515 to 31.9, 80487 to 31.2, 82535 to 30.0, 82628 to 30.0, 94768 to 24.8, 101049 to 28.5, 101290 to 29.8, 101350 to 29.8, 101531 to 31.0, 101651 to 31.2, 101952 to 31.8, 102073 to 32.7, 102254 to 32.7, 102555 to 33.4, 102856 to 33.0,
        102917 to 33.9, 105544 to 25.2, 163477 to 23.4, 163778 to 23.9, 163959 to 24.4, 164080 to 25.6, 164080 to 25.6, 164260 to 27.1, 164381 to 27.1, 164682 to 27.1, 164984 to 27.1, 165044 to 26.1, 165104 to 24.9, 165285 to 24.9, 165586 to 24.9,
        165827 to 23.9, 165888 to 23.9, 165948 to 22.7, 166189 to 21.3, 166189 to 21.3, 166490 to 20.6, 166671 to 19.3, 166792 to 19.3, 167093 to 18.5, 167395 to 18.5, 167636 to 17.3, 167696 to 17.2, 167997 to 18.5, 167997 to 18.5, 168238 to 19.7,
        168298 to 20.2, 168359 to 20.9, 168440 to 22.0, 170867 to 19.1, 170987 to 20.6, 171048 to 22.2, 171168 to 24.1, 171168 to 24.1, 171289 to 25.3, 171349 to 26.5, 172249 to 31.4, 172369 to 32.6, 183485 to 19.6, 183545 to 18.5, 183786 to 17.6,
        183907 to 17.1, 187317 to 18.2, 193302 to 28.7, 193603 to 29.6, 193904 to 31.0, 193904 to 31.0, 194206 to 31.4, 205034 to 26.1, 205155 to 27.4, 205275 to 28.9, 205335 to 29.6, 205456 to 31.0, 205637 to 31.9, 205697 to 32.8, 205757 to 33.8,
        242042 to 25.4, 348081 to 25.3, 354067 to 34.1, 362018 to 28.7)
    val androidC = listOf(243719 to 22.9, 247319 to 21.2, 250919 to 20.6, 254519 to 20.9, 258119 to 21.1, 261719 to 21.3, 265319 to 18.2, 268919 to 18.0, 272519 to 19.7, 276119 to 17.2, 279719 to 18.4, 283319 to 31.3, 286919 to 30.5, 290519 to 28.1, 294119 to 28.0, 297719 to 27.9, 301319 to 27.8, 304919 to 27.7, 308519 to 27.6, 312119 to 27.5, 315719 to 27.4, 319319 to 27.3, 322919 to 27.5, 326519 to 28.0, 330119 to 30.3, 333719 to 26.0, 337319 to 24.4, 340919 to 22.9, 344519 to 26.8, 348119 to 26.6, 351719 to 31.7, 355319 to 33.9, 358919 to 31.2, 362006 to 26.2)
    val gal = HoldLearner(); gal.startBoot(1); var ai = 0
    fun appTo(t: Int) { while (ai < appC.size && appC[ai].first <= t) { gal.temp(s(appC[ai].first.toDouble()), appC[ai].second, true); ai++ } }
    for ((t, o) in sat) { appTo(t); gal.fix(HoldTimeFix(HoldSource.GPS, s(t.toDouble()), o * 1000L, 1e6, 0L)) }
    val galRaw = raw(sat.last().first.toDouble(), sat.last().second * 1000L); val galEnd = s(satEnd.first.toDouble())
    val logged = HoldLearner.decode(gal.encode())
    appTo(satEnd.first + 60); for ((t, c) in androidC) logged.temp(s(t.toDouble()), c, true)
    fun galMiss(f: ClockFit) = (f.utcAt(galEnd) - galEnd - satEnd.second * 1000L) / 1e6
    val gm = gal.model; val gs = gal.span(galRaw.boot0, galEnd)!!; val ls = logged.span(galRaw.boot0, galEnd)!!
    val galSlept = (0.36 * (galEnd - galRaw.boot0)).toLong(); val refused = gal.correct(galRaw, galEnd, galSlept); val fixedGal = logged.correct(galRaw, galEnd, galSlept)
    println("  galaxy: a %+.2f +/- %.2f, b %+.3f +/- %.3f, %d pairs, learnt %s; the app's own readings: %.0f C, %.0f%% unlogged; Android's: %.1f C, %.1f to %.1f, 2 se %.2f ppm; %.0f ms without, %.0f with (model alone %.0f)".format(gm.a, gm.seA, gm.b, gm.seB, gal.pairs, gal.learnt,
        gs.mean, gs.gapNs * 100.0 / (galEnd - galRaw.boot0), ls.mean, ls.low, ls.high, 2 * maxOf(gm.se(ls.low), gm.se(ls.high)), galMiss(galRaw), fixedGal?.let { galMiss(it.fit) } ?: Double.NaN, galMiss(galRaw) + gm.ppm(ls.mean) * 1e-3 * (satEnd.first - sat.last().first)))
    check("hold learn: the Galaxy's 33 h with 29.5 of them unread is left alone", gal.learnt && refused == null && gal.left == HoldLeft.NO_TEMPERATURE && gs.gapNs > HoldLearner.MAX_UNLOGGED * (galEnd - galRaw.boot0))
    // Without the rule for sleep this hold would have come out 496 ms wrong instead of 261. Nothing here shows that a correction helps the Galaxy.
    check("hold learn: with every hour read it is still left alone: the Galaxy never learnt asleep", fixedGal == null && logged.left == HoldLeft.NOT_LEARNT_ASLEEP)
}

/** The "Hold time" and "Temperature" tiles (HoldTilePlan.kt): every state, every reason, and both charts. */
fun testHoldTiles() {
    println("Hold time and Temperature tiles")
    fun check(what: String, ok: Boolean) = check(ok, what)
    val utc = java.time.ZoneId.of("UTC"); val hour = 3_600_000L
    fun ms(s: String, z: java.time.ZoneId = utc) = java.time.LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    fun score(day: Int, plain: Double, learnt: Double, applied: Boolean, left: HoldLeft? = null, hours: Double = 18.0) =
        HoldScore(ms("2026-12-${day}T12:00"), Source.NTP, hours, plain, learnt, 10.0, 2.0, 30.0, 0.0, applied, left)
    val learnt = HoldLearnFacts(stage = HoldStage.LEARNT, need = HoldNeed.NOTHING, pairsNeeded = 0, pairs = 9, ratePlusMinusPpm = 0.2, a = -0.35, b = 0.2, points = listOf(HoldPoint(6.0, -4.0, 2.0), HoldPoint(29.0, 0.5, 2.0)))
    fun tile(f: HoldLearnFacts, held: Long? = null) = HoldTilePlan.hold(f, held, utc)

    val first = tile(HoldLearnFacts())
    check("hold tile: nothing learnt yet", first.kind == HoldScreen.Kind.LEARNING && first.headline == "Still learning" && first.progress[0].label == "Times it could compare: 0 of 3 needed" && first.progress[0].done == 0f && first.progress[1].note == "Not known yet.\nNeeds 1.8 ms an hour, or closer." && "half an hour" in first.advice)
    val some = tile(HoldLearnFacts(stage = HoldStage.LEARNING, need = HoldNeed.MORE_PAIRS, pairsNeeded = 1, pairs = 2, ratePlusMinusPpm = 0.89, scores = listOf(score(28, 321.0, 321.0, false))))
    check("hold tile: still learning, with its two bars, also when there are holds", some.kind == HoldScreen.Kind.LEARNING && some.progress[0].label == "Times it could compare: 2 of 3 needed" && some.progress[0].note == "One more, at least." && some.progress[1].note.startsWith("Now to within 3.3 ms an hour") && abs(some.progress[1].done - 0.5f / 0.89f) < 0.01f && some.chart == null)
    check("hold tile: compared often enough, the speed not yet close enough", tile(HoldLearnFacts(stage = HoldStage.LEARNING, need = HoldNeed.CLOSER_RATE, pairsNeeded = 0, pairs = 5, ratePlusMinusPpm = 0.501)).let { it.progress[0].label == "Times it could compare: 5" && "1.9" in it.progress[1].note && "often enough" in it.advice })
    val wait = tile(learnt)
    check("hold tile: learnt, no hold yet", wait.kind == HoldScreen.Kind.WAITING && wait.sentence == "The first result comes after the next time Brocast keeps time by itself." && wait.chart == null && wait.rates.isNotEmpty())
    val good = tile(learnt.copy(scores = listOf(score(30, 11.0, -8.0, true))))
    check("hold tile: learning helped", good.headline == "8 ms out, not 11 ms" && good.sentence == "On 30 Dec, after 18 hours without a time check" && good.chart!!.bars.size == 1 && good.chart!!.lit == 0 && good.chart!!.named == 0)
    check("hold tile: learning made it worse, said as plainly", tile(learnt.copy(scores = listOf(score(30, 9.0, 14.0, true)))).headline == "14 ms out. Without learning: 9 ms")
    check("hold tile: no difference", tile(learnt.copy(scores = listOf(score(30, 9.2, -8.8, true)))).headline == "9 ms out, with or without learning")
    check("hold tile: 1,000 ms and more in seconds", tile(learnt.copy(scores = listOf(score(30, 2345.0, 999.6, true)))).headline == "1.0 s out, not 2.3 s" && HoldTilePlan.far(999.4) == "999 ms")
    val alone = tile(learnt.copy(scores = listOf(score(30, 321.0, 40.0, false, HoldLeft.UNKNOWN_TEMPERATURE))))
    check("hold tile: left alone, and why", alone.headline == "321 ms out" && alone.sentence.endsWith("Left as it was: the phone was warmer or colder than Brocast had learnt from.") && alone.chart!!.bars[0].learnt == null)
    for (w in HoldLeft.entries) {
        val on = tile(HoldLearnFacts(heldLeft = w), 18 * hour); val after = tile(learnt.copy(scores = listOf(score(30, 5.0, 5.0, false, w))))
        check("hold tile: a sentence for $w, going on and after", on.sentence == "18 hours since the last time check. Nothing corrected: ${HoldTilePlan.why(w)}" && after.sentence.contains("Left as it was: ") && HoldTilePlan.why(w).endsWith("."))
    }
    check("hold tile: five different reasons", HoldLeft.entries.map(HoldTilePlan::why).distinct().size == 5)
    val on = tile(learnt.copy(heldCorrected = true, heldCorrectedMs = -64.2, scores = listOf(score(29, 157.0, 157.0, false), score(28, 321.0, 321.0, false))), 18 * hour + 20 * 60_000)
    check("hold tile: keeping time now comes first", on.kind == HoldScreen.Kind.HOLDING && on.sentence == "18 hours since the last time check. 64 ms corrected for warm and cold." && on.chart!!.nowHours == "18 h" && on.chart!!.lit == null && on.rates == "")
    check("hold tile: a hold from this run says when times are corrected", tile(HoldLearnFacts(), 5 * 60_000L).sentence == "5 minutes since the last time check. Nothing corrected: Brocast only corrects the time as it starts.")
    check("hold tile: the first hold ever has a chart with just now", tile(HoldLearnFacts(), hour).chart!!.let { it.bars.isEmpty() && it.nowHours == "1 h" && it.brackets.isEmpty() })
    val six = HoldTilePlan.chart((30 downTo 22).map { score(it, it.toDouble(), 1.0, it >= 29, if (it >= 29) null else HoldLeft.NOT_LEARNT) }, null, utc)!!
    check("hold chart: the last six, oldest first", six.bars.map { it.date } == (25..30).map { "$it Dec" } && six.lit == 5 && six.named == 5 && six.brackets == listOf(HoldBracket(0, 3, "Still learning: left as it was")))
    val two = HoldTilePlan.chart(listOf(score(30, 5.0, 5.0, false, HoldLeft.NO_GAIN), score(29, 7.0, 3.0, true), score(28, 6.0, 6.0, false, HoldLeft.NOT_LEARNT_ASLEEP)), null, utc)!!
    check("hold chart: separate lines, and only learning is called learning", two.brackets == listOf(HoldBracket(0, 0, "Still learning: left as it was"), HoldBracket(2, 2, "Left as it was")) && two.named == 1)
    val big = HoldTilePlan.chart(listOf(score(30, -2400.0, 12.0, true)), null, utc)!!
    check("hold chart: round scales, in seconds when long", HoldTilePlan.scale(321.0) == 100 to 400 && HoldTilePlan.scale(2.0) == 5 to 20 && big.seconds && big.top >= 2880 && big.bars[0].plainText == "2.4 s" && big.bars[0].learntText == "12 ms" && big.title.endsWith("(s)") && six.title == "How far out the time was (ms)")
    check("hold rates: rushing in the cold, dragging in the warm", HoldTilePlan.rates(learnt) == "This phone’s clock: at 5 °C it rushes about 16 ms an hour, at 30 °C it drags about 2 ms an hour.")
    check("hold rates: only where it has learnt, else the nearest", HoldTilePlan.rates(learnt.copy(points = listOf(HoldPoint(22.0, 0.0, 2.0)))) == "This phone’s clock: at 22 °C it rushes about 3 ms an hour." && HoldTilePlan.rates(learnt.copy(points = emptyList())) == "")
    val every = listOf(first, some, wait, good, alone, on, tile(learnt.copy(scores = listOf(score(30, 9.0, 14.0, true)))))
    val said = every.flatMap { listOf(it.headline, it.sentence, it.advice, it.paragraph, it.rates, it.talk, it.chart?.title ?: "") + it.progress.flatMap { p -> listOf(p.label, p.note) } } + HoldLeft.entries.map(HoldTilePlan::why) + listOf(HoldTilePlan.OPENING, HoldTilePlan.TEMP_OPENING)
    check("hold tiles: never ppm, model or error", said.none { Regex("(?i)ppm|\\bmodel\\b|error").containsMatchIn(it) })
    check("hold tile: TalkBack has the headline, the sentence and the newest figures", good.talk.startsWith("Hold time. 8 milliseconds out, not 11 milliseconds. On 30 Dec") && "without learning 11 out" in good.talk)

    // The temperature.
    val now = ms("2026-12-31T14:00")
    fun at(before: Double, c: Double, gap: Boolean = false) = HoldTemp(now - (before * hour).toLong(), c, gap)
    fun temp(l: List<HoldTemp>, c: Double = l.lastOrNull()?.c ?: Double.NaN) = HoldTilePlan.temp(l, c, now, utc)
    val none = temp(emptyList())
    check("temperature: no readings", none.headline == "No reading yet" && none.sentence == HoldTilePlan.FILLS && none.chart == null)
    val young = temp(listOf(at(0.5, 20.0), at(0.1, 21.0)))
    check("temperature: under an hour, the number and no chart", young.headline == "21 °C" && young.sentence == "The chart fills as Brocast stays open." && young.chart == null)
    val day = temp(listOf(at(26.0, 10.0), at(23.0, 16.0), at(20.0, 33.0), at(18.0, 25.0), at(16.0, 24.0), at(1.1, 32.0), at(0.2, 28.0)))
    val dc = day.chart!!
    check("temperature: against an hour ago", day.headline == "28 °C" && day.sentence == "4 °C cooler than an hour ago")
    check("temperature: highest and lowest with their times, scale out to 5 °C", dc.highestText == "highest 33 °C, 18:00" && dc.lowestText.startsWith("lowest 14 °C") && dc.low == 10 && dc.high == 35 && dc.now!!.at == 1f && dc.runs.size == 1 && dc.empty.isEmpty())
    check("temperature: cut at 24 hours ago, on the line", dc.runs[0].first().at == 0f && abs(dc.runs[0].first().c - 14.0) < 0.01)
    val gap = temp(listOf(at(17.0, 20.0, true), at(16.0, 23.0), at(9.0, 9.0, true), at(8.0, 6.0), at(2.0, 2.0, false), at(0.1, 4.0)))
    check("temperature: no line across a gap, and the empty stretch is known", gap.chart!!.runs.size == 2 && gap.chart!!.empty.size == 2 && gap.chart!!.empty[0].first == 0f && gap.sentence == "2 °C warmer than at 12:00" && gap.chart!!.low == 0)
    check("temperature: steady", temp(listOf(at(5.0, 20.0), at(3.1, 25.0), at(2.0, 25.0), at(1.0, 25.4), at(0.1, 25.0))).sentence == "Steady for 3 hours")
    check("temperature: at least 10 °C high", temp(listOf(at(3.0, 21.0), at(0.1, 22.0))).chart!!.let { it.high - it.low == 10 && it.low <= 21 && it.high >= 22 })
    check("temperature: flat", temp(listOf(at(3.0, 21.0), at(0.1, 21.0))).chart!!.let { it.highestText == "21 °C throughout" && it.lowest == null })
    check("temperature: an old reading is not now", temp(listOf(at(9.0, 21.0), at(5.0, 23.0))).let { it.headline == "No reading yet" && it.chart!!.now == null && it.chart!!.empty.last().second == 1f })
    val cross = HoldTilePlan.ticks(ms("2026-12-30T14:00"), now, utc)
    check("temperature: hours and midnight", cross.map { it.label } == listOf("18:00", "00:00", "06:00", "12:00") && cross.single { it.midnight }.label == "00:00")
    val uk = java.time.ZoneId.of("Europe/London")
    for ((a, hours) in listOf("2027-03-27T12:00" to 23L, "2026-10-24T12:00" to 25L)) {
        val from = ms(a, uk); val to = ms(java.time.LocalDateTime.parse(a).plusDays(1).toString(), uk)
        val t = HoldTilePlan.ticks(from, to, uk)
        check("temperature: the clocks change ($hours h day), hours stay the zone's", to - from == hours * hour && t.map { it.label } == listOf("12:00", "18:00", "00:00", "06:00", "12:00") && abs((t[3].at - t[2].at) * (to - from) - (6 + (hours - 24)) * hour) < 60_000)
    }
    check("temperature: cold blue to warm amber", HoldTilePlan.tint(-5.0) == 0x5CE1FF && HoldTilePlan.tint(40.0) == 0xFF9A45 && HoldTilePlan.tint(23.0) == 0xFFD9A0)
    check("temperature: TalkBack", day.talk.startsWith("Temperature, the battery’s. 28 degrees. ") && "cooler than an hour ago" in day.talk && "highest 33" in day.talk)

    check("hold tiles: fitting drops the extra lines first, then shortens the opening", HoldTilePlan.level(listOf(500, 420, 380), 500) == 0 && HoldTilePlan.level(listOf(500, 420, 380), 450) == 1 && HoldTilePlan.level(listOf(500, 420, 380), 400) == 2 && HoldTilePlan.level(listOf(500, 420, 380), 100) == 2)
    check("hold tiles: added once after the internet and satellite time tiles", HoldTilePlan.withTiles(listOf("PLAY", "SKY", "PLACES", "SUN")) == listOf("PLAY", "SKY", "PLACES", "HOLD", "TEMP", "SUN") && HoldTilePlan.withTiles(listOf("PLAY", "PLACES", "SKY")) == listOf("PLAY", "PLACES", "SKY", "HOLD", "TEMP") && HoldTilePlan.withTiles(listOf("PLAY", "SUN")) == listOf("PLAY", "SUN", "HOLD", "TEMP") && HoldTilePlan.withTiles(listOf("TEMP", "PLACES")) == listOf("TEMP", "PLACES", "HOLD"))
    check("hold tiles: whole screens only", listOf(LookPiece.HOLD, LookPiece.TEMP).all { it.sizes == listOf(LookSize.JUMBO) && it !in LookPlan.HOME.map { i -> i.piece } })
    // What the learner keeps about why a hold was left alone survives its file.
    val l = HoldLearner().also { it.startBoot(1); it.temp(1_000_000_000_000L, 20.0, true); it.temp(8_000_000_000_000L, 20.0, true) }
    fun fix(boot: Long) = HoldTimeFix(HoldSource.NTP, boot, 0L, 24e6, 0L)
    val s = l.fix(fix(8_000_000_000_000L), ClockFit(1_000_000_000_000L, 0L, 0.0, 1e6, 5e-5), why = HoldLeft.NO_TEMPERATURE)
    check("hold tiles: why it was left alone is kept with the score", s?.left == HoldLeft.NO_TEMPERATURE && HoldLearner.decode(l.encode()).facts().scores.firstOrNull()?.left == HoldLeft.NO_TEMPERATURE)
}

fun testCityPlan() {
    println("The city by the clock")
    // Offsets are given here, so that this computer's zone data doesn't decide.
    fun off(vancouver: Int) = { id: String -> when (id) {
        "America/Vancouver", "America/Dawson_Creek" -> vancouver
        "America/Los_Angeles" -> -8; "America/Edmonton", "America/Denver", "America/Phoenix" -> -7; "America/Winnipeg", "America/Chicago" -> -6
        "America/New_York", "America/Toronto", "America/Montreal", "America/Detroit" -> -5; "America/Halifax" -> -4; "Etc/UTC" -> 0; else -> 9
    } * 3_600_000 }
    val region = { id: String -> when (id) {
        "America/Vancouver", "America/Edmonton", "America/Winnipeg", "America/Toronto", "America/Montreal", "America/Halifax", "America/St_Johns", "America/Dawson_Creek" -> "CA"
        "America/Los_Angeles", "America/Denver", "America/Phoenix", "America/Chicago", "America/New_York", "America/Detroit", "America/Anchorage" -> "US"
        "Etc/UTC" -> "001"; else -> "ZZZ"
    } }
    val van = 49.27 to -123.15; val edm = 53.54 to -113.49; val edmonton = "America/Edmonton"
    fun city(phone: String, at: Pair<Double, Double>?, pick: CityPlan.Pick? = null, vancouver: Int = -8) = CityPlan.city(phone, at, pick, off(vancouver), region)
    check(city(edmonton, van) == "America/Vancouver" && city(edmonton, van, vancouver = -7) == "America/Vancouver", "a phone in Vancouver on Edmonton time is near Vancouver, whichever the zone data says")
    check(city(edmonton, edm) == edmonton && city(edmonton, 51.05 to -114.07) == edmonton, "Edmonton and Calgary stay Edmonton")
    check(city("America/Los_Angeles", 47.61 to -122.33) == "America/Los_Angeles", "Seattle is not named Vancouver")
    check(city("America/New_York", 42.89 to -78.88) == "America/New_York", "Buffalo is not named Toronto")
    check(city("America/Detroit", 42.33 to -83.05) == "America/Detroit", "a zone without a city of its own here keeps its name")
    check(city("America/Dawson_Creek", van) == "America/Vancouver", "and gives way to a city close by")
    check(city(edmonton, 48.86 to 2.35) == edmonton && city("America/New_York", 35.68 to 139.69) == "America/New_York", "a position on another continent is left alone")
    val pick = CityPlan.Pick("America/Vancouver", edmonton)
    check(city(edmonton, null, pick) == "America/Vancouver" && city(edmonton, null) == edmonton, "without a position: the pick, else the zone's city")
    check(city("America/Toronto", null, pick) == "America/Toronto" && CityPlan.held("America/Toronto", pick) == null, "a pick ends with the zone it was made under")
    check(city(edmonton, edm, pick) == edmonton, "a position beats a pick")
    check(CityPlan.name(city("Etc/UTC", van)) == null && CityPlan.name("America/Argentina/Buenos_Aires") == "Buenos Aires", "a zone without a city has no name")
    val list = CityPlan.list(edmonton, off(-8), region)
    check(list.take(2) == listOf("America/Vancouver", "America/Winnipeg") || list.take(2) == listOf("America/Winnipeg", "America/Vancouver"), "the picker: Canada first")
    check(list == listOf("America/Vancouver", "America/Winnipeg", "America/Denver", "America/Los_Angeles", "America/Phoenix", "America/Chicago"), "then the rest, each by distance, within an hour: $list")
    check(CityPlan.whose(edmonton, false) == ("For Edmonton, your time zone’s city." to "Not in Edmonton? Pick your city") && CityPlan.whose("America/Vancouver", true) == ("For Vancouver, the city you picked." to "Change") && CityPlan.whose("America/Detroit", false).second == "Pick your city", "and says whose sky it is")
}

/** "Enter the set": the tile added once to an arrangement saved before. */
fun testEnter() {
    println("Enter the set")
    val saved = listOf("PLAY", "LOCAL", "BEAT")
    check(JumboPlan.withEnter(saved) == listOf("PLAY", "ENTER", "LOCAL", "BEAT") && JumboPlan.withEnter(JumboPlan.withEnter(saved)) == JumboPlan.withEnter(saved), "enter: added once, straight after the player")
    val moved = listOf("PLAY", "LOCAL", "ENTER", "BEAT")
    check(JumboPlan.withEnter(moved) == moved && LookPlan.read("CLOCK:FULL,ENTER:JUMBO,SOURCES:FULL")!!.map { it.piece } == listOf(LookPiece.CLOCK, LookPiece.ENTER, LookPiece.SOURCES), "enter: an arrangement that holds it keeps it where it is")
    val layout = java.io.File("android/app/src/main/java/org/beachsync/proto/ui/HomeLayout.kt").readText()
    check("if (!p.getBoolean(\"enterTile\", false)) toEnterTile(p)" in layout && "putBoolean(\"enterTile\", true)" in layout, "enter: not again after it has been taken off")
    check(LookPiece.ENTER.sizes == listOf(LookSize.JUMBO) && LookPiece.ENTER !in LookPlan.HOME.map { it.piece }, "enter: a whole screen only")
}

fun main() {
    testCityPlan()
    testLookPlan(); testFitPlan(); testPeoplePlan(); testSoundPlan()
    testPatterns()
    testSharedStates()
    testNames()
    testStops()
    testHoldLearn()
    testHoldTiles()
    testEnter()
    testPrivacy()
    testLogs()
    testPeerVote()
    testBars()
    testAskedOutcomes()
    testJoinPlan()
    testCardPlan()
    testPlacePlan()
    testCablePlan()
    testMoonAndSun()
    testKeet(); testTalk(); testSetTile(); testTempoTile(); testRectangles()
    testSourcePlan()
    testAdjudication()
    testMessages()
    testLockFace()
    testPlayerFace()
    testCar(); testHide(); testMove()
    testDock()
    testMeshFace()
    testRunATest()
    testGooseLog()
    testCoHost()
    testMeshAir()
    testNoise()
    testOwnStation()
    testJumbo(); testBtc(); testJumboMore(); testFirefly(); testRound(); testPoster(); testMyEvents(); testPosting(); testSharing(); testDesigns()
    testNtpShare()
    testNtpSites()
    testLibrary()
    testOpusBlock()
    testEarcupAnalysis(); testOutputKinds(); testSpeakers(); testParty(); testFlood(); testClockTiles(); testPlacing()
    testCalibration()
    testFetchPlan()
    testTickPattern()
    testSoloGate()
    testNym(); testPeopleNym(); testBenchReset(); testSun(); testMoon(); testTides(); testSkyDay(); testOrbits()
    testNtp(); testNtpRound(); testIqrMinWidth(); testGps(); testStampGuard(); testStampLink(); testRttCap(); testNtpRank(); testNtpExplore(); testNtpHostList(); testGpsWeighting(); testGpsEstimate(); testNtpFit(); testPlayout(); testTickTiming(); testChannel(); testChannelSwitch(); testWoofer(); testBassEq(); testLowMid(); testMorePresets(); testSpeakerGuard(); testEvents(); testClockCheck(); testLibraryNow(); testNotOnAir(); testBeatGrid(); testNudge()
    println(if (failures == 0) "ALL PASSED" else "$failures FAILED")
    if (failures > 0) kotlin.system.exitProcess(1)
}
