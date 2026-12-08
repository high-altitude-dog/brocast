package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** One equaliser band: a low shelf (band 0) or a peak (bands 1-3). 0 dB means the band is off. */
class EqBand(val hz: Int, val db: Double, val q: Double = 1.0) {
    override fun equals(other: Any?) = other is EqBand && other.hz == hz && other.db == db && other.q == q
    override fun hashCode() = hz * 31 + db.hashCode() * 7 + q.hashCode()
}

/**
 * The Woofer channel's settings (hand-off 78, extended 6 Dec 2026 with the bass equaliser), as one immutable snapshot: the UI replaces
 * the whole object and the audio thread reads the reference once a chunk, as with [NudgeState]. Persisted by the activity as [encode].
 *
 * [bypass] is the A/B switch: it plays the [CLASSIC] chain (the original LR4 + level + hard limiter) with this crossover, level and flip.
 * [guard] belongs to the speaker guard ([SpeakerGuardLogic]), not to the signal path; it is kept here so it is saved with the rest.
 */
class WooferParams(
    val crossoverHz: Int = 120,
    val levelDb: Int = 0,
    val flip: Boolean = false,
    val lpSlope: Int = 24,             // dB/octave: 12 (Butterworth), 24 (LR4, the original), 48 (LR8)
    val hpHz: Int = 0,                 // speaker protection high-pass; 0 = off
    val hpSlope: Int = 24,             // 12 or 24
    val bands: List<EqBand> = FLAT,    // [0] low shelf, [1..3] peaks
    val loudnessDb: Int = 0,           // most low-shelf boost at low volume, faded out as the volume rises
    val protectDb: Int = 0,            // most cut at full volume, faded in above half volume
    val harmonics: Int = 0,            // 0-100 %: psychoacoustic bass, overtones of what the high-pass removes
    val ceilingDb: Double = -1.0,      // limiter ceiling, dBFS
    val kneeDb: Double = 0.0,          // soft knee width below the ceiling; 0 = hard
    val bypass: Boolean = false,
    val guard: Boolean = true,
    val preset: String = "Classic",
    // Low-mid / rumble (6 Dec 2026, docs/bass-analysis.md): a parallel band-pass of the mono sum, mixed in before level and limiter.
    val lmOn: Boolean = false,
    val lmDb: Int = -3,                // the band's level, -12..+6 dB
    val lmLoHz: Int = 120,             // low edge (-6 dB), 100-250 Hz; best at the crossover with matching slopes
    val lmHiHz: Int = 400,             // high edge (-6 dB), 200-500 Hz, at least 50 Hz above the low edge
    val lmSlope: Int = 24,             // 12 (LR2) or 24 (LR4) dB/oct at both edges
    val lmPunch: Int = 0,              // 0-100 %: transient emphasis of the band, at most +6 dB on attacks
    val lmAuto: Boolean = true,        // auto-protect: duck the band when the limiter works and above half volume
    val lmAb: Boolean = false,         // A/B for the band only: true mutes it, settings kept
) {
    fun with(crossoverHz: Int = this.crossoverHz, levelDb: Int = this.levelDb, flip: Boolean = this.flip) =
        copy(crossoverHz = crossoverHz, levelDb = levelDb.coerceIn(MIN_DB, MAX_DB), flip = flip, preset = if (crossoverHz != this.crossoverHz || levelDb != this.levelDb) CUSTOM else preset)

    fun copy(
        crossoverHz: Int = this.crossoverHz, levelDb: Int = this.levelDb, flip: Boolean = this.flip, lpSlope: Int = this.lpSlope,
        hpHz: Int = this.hpHz, hpSlope: Int = this.hpSlope, bands: List<EqBand> = this.bands, loudnessDb: Int = this.loudnessDb,
        protectDb: Int = this.protectDb, harmonics: Int = this.harmonics, ceilingDb: Double = this.ceilingDb, kneeDb: Double = this.kneeDb,
        bypass: Boolean = this.bypass, guard: Boolean = this.guard, preset: String = this.preset,
        lmOn: Boolean = this.lmOn, lmDb: Int = this.lmDb, lmLoHz: Int = this.lmLoHz, lmHiHz: Int = this.lmHiHz, lmSlope: Int = this.lmSlope,
        lmPunch: Int = this.lmPunch, lmAuto: Boolean = this.lmAuto, lmAb: Boolean = this.lmAb,
    ): WooferParams {
        val lo = lmLoHz.coerceIn(LM_LO_MIN, LM_LO_MAX)
        return WooferParams(crossoverHz.coerceIn(40, 250), levelDb.coerceIn(MIN_DB, MAX_DB), flip, if (lpSlope in SLOPES_LP) lpSlope else 24,
            if (hpHz <= 0) 0 else hpHz.coerceIn(20, 150), if (hpSlope == 12) 12 else 24, bands, loudnessDb.coerceIn(0, 15), protectDb.coerceIn(0, 15),
            harmonics.coerceIn(0, 100), ceilingDb.coerceIn(-12.0, -0.5), kneeDb.coerceIn(0.0, 12.0), bypass, guard, preset,
            lmOn, lmDb.coerceIn(MIN_DB, MAX_DB), lo, lmHiHz.coerceIn(LM_HI_MIN, LM_HI_MAX).coerceAtLeast(lo + 50), if (lmSlope == 12) 12 else 24,
            lmPunch.coerceIn(0, 100), lmAuto, lmAb)
    }

    /** What the audio thread actually plays: the classic chain when bypassed. */
    fun effective(): WooferParams = if (!bypass) this else CLASSIC.copy(crossoverHz = crossoverHz, levelDb = levelDb, flip = flip, guard = guard)

    /** One line for the prefs: key=value pairs, bands as hz:db:q. Plain, so simtest can check the round trip. */
    fun encode(): String = listOf(
        "v=1", "xo=$crossoverHz", "lvl=$levelDb", "flip=$flip", "lps=$lpSlope", "hp=$hpHz", "hps=$hpSlope",
        "eq=" + bands.joinToString(";") { "${it.hz}:${it.db}:${it.q}" }, "loud=$loudnessDb", "prot=$protectDb", "harm=$harmonics",
        "ceil=$ceilingDb", "knee=$kneeDb", "byp=$bypass", "guard=$guard", "pre=${preset.replace(',', ' ').replace('=', ' ')}",
        "lm=$lmOn", "lml=$lmDb", "lmlo=$lmLoHz", "lmhi=$lmHiHz", "lms=$lmSlope", "lmp=$lmPunch", "lma=$lmAuto", "lmab=$lmAb",
    ).joinToString(",")

    override fun equals(other: Any?) = other is WooferParams && other.encode() == encode()
    override fun hashCode() = encode().hashCode()

    companion object {
        const val MIN_DB = -12
        const val MAX_DB = 6
        const val CUSTOM = "Custom"
        const val LM_LO_MIN = 100; const val LM_LO_MAX = 250; const val LM_HI_MIN = 200; const val LM_HI_MAX = 500
        val CROSSOVERS = intArrayOf(80, 100, 120, 150)
        val SLOPES_LP = intArrayOf(12, 24, 48)
        val FLAT = listOf(EqBand(100, 0.0, 0.707), EqBand(50, 0.0, 1.0), EqBand(80, 0.0, 1.0), EqBand(120, 0.0, 1.0))

        /** The original chain (hand-off 78): LR4 low-pass, level, hard limiter at -1 dBFS. */
        val CLASSIC = WooferParams(preset = "Classic")
        /** A portable full-range speaker (JBL-class, bass down to about 60-70 Hz) used as the bass: the reported use. The low-mid band
         *  ships off (6 Dec 2026: round 4 measured 10-20 dB more on the distortion figure with it at -3 dB) until the user has listened;
         *  its settings are kept, so the switch alone brings it back. */
        val SMALL = WooferParams(120, 0, false, 24, 65, 24,
            listOf(EqBand(100, 0.0, 0.707), EqBand(80, 3.0, 1.0), EqBand(50, 0.0, 1.0), EqBand(120, 0.0, 1.0)),
            loudnessDb = 6, protectDb = 9, harmonics = 40, ceilingDb = -3.0, kneeDb = 6.0, preset = "Small speaker",
            lmOn = false, lmDb = -3, lmLoHz = 120, lmHiHz = 400, lmSlope = 24, lmPunch = 30, lmAuto = true)
        /** A real subwoofer: low crossover, only a subsonic high-pass. */
        val SUB = WooferParams(100, 0, false, 24, 25, 24, FLAT, loudnessDb = 4, protectDb = 3, harmonics = 0, ceilingDb = -2.0, kneeDb = 3.0, preset = "Woofer")
        /** Loud and safe: more protection, a dip at the boom, harmonics carry the lowest notes. */
        val LOUD_SAFE = WooferParams(120, -3, false, 24, 70, 24,
            listOf(EqBand(100, 0.0, 0.707), EqBand(55, -3.0, 1.0), EqBand(80, 0.0, 1.0), EqBand(120, 0.0, 1.0)),
            loudnessDb = 0, protectDb = 9, harmonics = 25, ceilingDb = -4.0, kneeDb = 8.0, preset = "Loud-safe",
            lmOn = true, lmDb = -6, lmLoHz = 120, lmHiHz = 350, lmSlope = 24, lmPunch = 0, lmAuto = true)
        /** Warm: a low shelf and more loudness contour. */
        val WARM = WooferParams(150, 0, false, 24, 40, 24,
            listOf(EqBand(100, 4.0, 0.707), EqBand(50, 0.0, 1.0), EqBand(80, 0.0, 1.0), EqBand(120, 0.0, 1.0)),
            loudnessDb = 8, protectDb = 4, harmonics = 20, ceilingDb = -3.0, kneeDb = 6.0, preset = "Warm",
            lmOn = true, lmDb = -2, lmLoHz = 150, lmHiHz = 300, lmSlope = 24, lmPunch = 20, lmAuto = true)

        // More presets (6 Dec 2026, reasons in docs/bass-analysis.md "More presets"). All at a 120 Hz LR4 crossover with a high-pass,
        // so their delay compensation uses the non-classic reference like Small speaker; none changes the classic chain.
        /** Tight: the cleanest reading in rounds 2-3 (hp60p9): high-pass 60 Hz and protection 9 dB, nothing added. */
        val TIGHT = WooferParams(120, 0, false, 24, 60, 24, FLAT,
            loudnessDb = 0, protectDb = 9, harmonics = 0, ceilingDb = -3.0, kneeDb = 6.0, preset = "Tight", lmOn = false)
        /** Rumble: the low-mid band on for the EDM rumble and 3D feel, with punch and gentle volume protection. */
        val RUMBLE = WooferParams(120, 0, false, 24, 60, 24, FLAT,
            loudnessDb = 3, protectDb = 6, harmonics = 20, ceilingDb = -3.0, kneeDb = 6.0, preset = "Rumble",
            lmOn = true, lmDb = -3, lmLoHz = 120, lmHiHz = 350, lmSlope = 24, lmPunch = 30, lmAuto = true)
        /** Club: a big-room feel at low and middle volume: shelf up, strong loudness contour, low-mid with lots of punch. */
        val CLUB = WooferParams(120, 0, false, 24, 50, 24,
            listOf(EqBand(100, 3.0, 0.707), EqBand(50, 0.0, 1.0), EqBand(80, 0.0, 1.0), EqBand(120, 0.0, 1.0)),
            loudnessDb = 9, protectDb = 9, harmonics = 30, ceilingDb = -3.0, kneeDb = 6.0, preset = "Club",
            lmOn = true, lmDb = -2, lmLoHz = 120, lmHiHz = 300, lmSlope = 24, lmPunch = 60, lmAuto = true)
        /** Night: for listening quietly: the most loudness contour and harmonics, cut hard above half volume, 6 dB of headroom. */
        val NIGHT = WooferParams(120, 0, false, 24, 55, 24, FLAT,
            loudnessDb = 12, protectDb = 12, harmonics = 50, ceilingDb = -6.0, kneeDb = 6.0, preset = "Night", lmOn = false)
        /** Speaker-safe max: for the loudest levels: high-pass 80 Hz with harmonics for what it removes (hp80h50), protection 12. */
        val SAFE_MAX = WooferParams(120, -2, false, 24, 80, 24, FLAT,
            loudnessDb = 0, protectDb = 12, harmonics = 50, ceilingDb = -6.0, kneeDb = 8.0, preset = "Speaker-safe max", lmOn = false)

        val PRESETS = listOf(CLASSIC, SMALL, TIGHT, RUMBLE, CLUB, NIGHT, SAFE_MAX, SUB, LOUD_SAFE, WARM)

        /** One line per preset, shown under the chips and read by TalkBack. */
        val DESCRIPTIONS = mapOf(
            "Classic" to "The original chain: crossover and a limiter at -1 dBFS, nothing else.",
            "Small speaker" to "The default for a portable speaker as the bass: high-pass 65 Hz, harmonics, loudness and protection. Low-mid off until heard.",
            "Tight" to "Clean, tight kick: high-pass 60 Hz and protection only. The cleanest in the tests so far.",
            "Rumble" to "EDM rumble and a fuller 3D feel: the low-mid band on at -3 dB with punch.",
            "Club" to "Big-room feel at low volume: bass shelf up, strong loudness, punchy low-mid.",
            "Night" to "Quiet listening: most bass boost at low volume, cut hard above half volume, no low-mid.",
            "Speaker-safe max" to "For the loudest levels: high-pass 80 Hz, harmonics for the deep notes, most protection.",
            "Woofer" to "A real subwoofer: only a subsonic filter, no low-mid.",
            "Loud-safe" to "Loud parties: a dip at the boom, 4 dB headroom, low-mid at -6 dB.",
            "Warm" to "Fuller low end: a low shelf, more loudness, low-mid 150-300 Hz.",
        )
        fun describe(name: String): String = DESCRIPTIONS[name] ?: "Your own settings."

        /** Short names for adb (measure/bass_presets.py). */
        fun preset(id: String): WooferParams? = when (id.lowercase().replace("-", "").replace(" ", "")) {
            "classic", "off" -> CLASSIC; "small", "smallspeaker", "jbl" -> SMALL; "woofer", "sub" -> SUB
            "loudsafe", "loud" -> LOUD_SAFE; "warm" -> WARM
            "tight" -> TIGHT; "rumble" -> RUMBLE; "club" -> CLUB; "night" -> NIGHT; "speakersafemax", "safemax", "max" -> SAFE_MAX
            else -> null
        }

        /** The preset [step] places after (or before, if negative) [name] in [PRESETS], wrapping; from Custom, the first or last. */
        fun stepPreset(name: String, step: Int): WooferParams {
            val i = PRESETS.indexOfFirst { it.preset == name }
            val n = PRESETS.size
            val j = if (i < 0) (if (step > 0) 0 else n - 1) else ((i + step) % n + n) % n
            return PRESETS[j]
        }

        /** The small-speaker preset is the default since 6 Dec 2026 (the reported JBL clipping); the classic chain stays one tap away. */
        val DEFAULT = SMALL

        fun decode(s: String?): WooferParams? {
            if (s.isNullOrBlank() || !s.startsWith("v=1")) return null
            val m = s.split(",").mapNotNull { kv -> kv.indexOf('=').takeIf { it > 0 }?.let { kv.substring(0, it) to kv.substring(it + 1) } }.toMap()
            return try {
                val bands = m["eq"]?.split(";")?.map { b -> b.split(":").let { EqBand(it[0].toInt(), it[1].toDouble(), it[2].toDouble()) } }
                    ?.takeIf { it.size == 4 } ?: FLAT
                WooferParams().copy(
                    crossoverHz = m["xo"]!!.toInt(), levelDb = m["lvl"]!!.toInt(), flip = m["flip"] == "true", lpSlope = m["lps"]!!.toInt(),
                    hpHz = m["hp"]!!.toInt(), hpSlope = m["hps"]!!.toInt(), bands = bands, loudnessDb = m["loud"]!!.toInt(), protectDb = m["prot"]!!.toInt(),
                    harmonics = m["harm"]!!.toInt(), ceilingDb = m["ceil"]!!.toDouble(), kneeDb = m["knee"]!!.toDouble(), bypass = m["byp"] == "true",
                    guard = m["guard"] != "false", preset = m["pre"] ?: CUSTOM,
                    // Low-mid keys are optional: settings saved before 6 Dec 2026 decode with the band off, so they sound as they did.
                    lmOn = m["lm"] == "true", lmDb = m["lml"]?.toInt() ?: -3, lmLoHz = m["lmlo"]?.toInt() ?: 120, lmHiHz = m["lmhi"]?.toInt() ?: 400,
                    lmSlope = m["lms"]?.toInt() ?: 24, lmPunch = m["lmp"]?.toInt() ?: 0, lmAuto = m["lma"] != "false", lmAb = m["lmab"] == "true",
                ).let {
                    // An unedited Small speaker saved before the band shipped off (6 Dec 2026) loads as today's Small speaker: band off.
                    // Any edit renames the preset Custom, so a band the user switched on is kept.
                    if (it.preset == SMALL.preset && it.lmOn) it.copy(lmOn = false) else it
                }
            } catch (e: RuntimeException) { null }
        }
    }
}

/**
 * The Woofer signal path, after the mono sum:
 *
 *   high-pass (speaker protection, optional) → + harmonic bass (optional) → low-pass (crossover, 12/24/48 dB/oct) → low shelf and three
 *   peaks → loudness shelf (more low end at low volume) → + low-mid band (optional) → level, volume protection and polarity →
 *   look-ahead limiter with a soft knee below its ceiling → a last hard clamp at the ceiling.
 *
 * The low-mid band (6 Dec 2026) runs in parallel from the mono sum: an LR2/LR4 high-pass at its low edge and low-pass at its high edge,
 * a delay line that lines its group delay at the band's centre up with the main chain's at its reference (so it is heard on time like
 * the rest), optional punch (fast-over-slow envelope, at most +6 dB) and auto-protect (follows the limiter's gain, and up to -6 dB above
 * half volume). It joins before the level and limiter, so the ceiling and clamp still hold; it doesn't change [delayStart]/[delayEnd].
 *
 * Why (docs/bass-analysis.md): Android sends Bluetooth speakers full-scale audio and the speaker applies the volume, so a bass-only
 * signal limited only at -1 dBFS, with everything down to DC, drove a small speaker's driver into overload at high volume, and the
 * 5 ms limiter attack bent each bass cycle. The new default keeps 3 dB of headroom, removes what the driver can't play (and gives it
 * back as overtones), limits over 10 ms with a soft knee, and turns the bass down at high volume and up at low volume.
 *
 * Plain Kotlin and allocation-free after construction: [prepare] and [process] only do arithmetic, so it is safe on the audio thread and
 * testable in simtest. The crossover, level and loudness glide; other equaliser changes take effect on the next chunk.
 *
 * Its total delay, [delayStart]/[delayEnd]: the filters' group delay at a reference frequency (the crossover for the classic chain, where
 * the kick and bass line sit otherwise) plus the limiter's look-ahead. The Renderer reads the stream that far ahead for this channel.
 */
class Woofer {
    // Biquads: coefficients b0 b1 b2 a1 a2 per stage, transposed direct form II state, and which stages run.
    private val c = DoubleArray(NB * 5)
    private val z = DoubleArray(NB * 2)
    private val on = BooleanArray(NB)

    private var params: WooferParams? = null
    private var eff: WooferParams = WooferParams.CLASSIC
    private var fcTarget = 120.0
    var fc = 120.0
        private set
    private var gainTarget = 1.0
    private var gain = 1.0          // signed: the flip is a negative gain, so it fades through zero
    private var gainStep = 0.0
    private var loudTarget = 0.0
    private var loudNow = 0.0
    private var harm = 0.0
    private var subEnv = 0.0
    // Low-mid band: the glided gain, its target, punch and auto-protect state, and its own delay line (fractional read).
    private var lmG = 0.0
    private var lmTarget = 0.0
    private var lmGlide = 0.0
    private var lmPunch = 0.0
    private var lmAuto = false
    private var lmVolDuck = 1.0
    private var lmDuck = 1.0
    private var lmFast = 0.0
    private var lmSlow = 0.0
    /** The band's extra delay in samples, set by [design]; exposed for simtest. */
    var lmDelay = 0.0
        private set
    private val lmLine = DoubleArray(LM_RING)
    private var lmAt = 0
    private var ceiling = CLASSIC_CEILING
    private var kneeLow = CLASSIC_CEILING   // start of the soft knee (linear)
    private var release = 0.0
    var delayStart = LOOKAHEAD + groupDelayS(120.0) * Renderer.RATE
        private set
    var delayEnd = delayStart
        private set
    /** The smallest limiter gain since the last [takeMinGain]: for the screen's clip light, read once a chunk by the Renderer. */
    private var minGain = 1.0
    /** Samples the last hard clamp cut (the limiter fell short: digital clipping at the ceiling), cumulative; for measure/bass_presets.py. */
    var clamps = 0L
        private set

    // Limiter: a delay line of LOOKAHEAD samples, a sliding minimum of the gain each sample needs over WINDOW samples (a monotonic deque),
    // a moving average of that minimum over WINDOW samples, then an instant-attack, slow-release envelope.
    private val line = FloatArray(RING)
    private val dqVal = FloatArray(RING)
    private val dqIdx = LongArray(RING)
    private var dqHead = 0
    private var dqCount = 0
    private val box = FloatArray(WINDOW)
    private var boxAt = 0
    private var boxSum = WINDOW.toDouble()
    private var env = 1.0
    private var n = 0L

    /** Clears all state: on start, after a jump in the stream, and whenever the channel starts using it. */
    fun reset(p: WooferParams, volume: Float = Float.NaN) {
        java.util.Arrays.fill(z, 0.0)
        java.util.Arrays.fill(line, 0f)
        java.util.Arrays.fill(box, 1f)
        boxSum = WINDOW.toDouble(); boxAt = 0
        dqHead = 0; dqCount = 0
        env = 1.0; n = 0L; subEnv = 0.0; minGain = 1.0
        java.util.Arrays.fill(lmLine, 0.0); lmAt = 0; lmFast = 0.0; lmSlow = 0.0
        take(p, volume)
        fc = fcTarget; gain = gainTarget; gainStep = 0.0; loudNow = loudTarget; lmG = lmTarget; lmDuck = lmVolDuck
        design()
        delayStart = delaySamplesNow(); delayEnd = delayStart
    }

    /** Once a chunk, before [process]: takes the snapshot and the media volume (0..1, NaN unknown), moves the glides. No allocation. */
    fun prepare(p: WooferParams, frames: Int, volume: Float = Float.NaN) {
        val changed = p !== params
        take(p, volume)
        delayStart = delayEnd
        var redesign = changed
        if (fc != fcTarget) {
            fc += (fcTarget - fc) * (1 - exp(-frames / (FC_GLIDE_S * Renderer.RATE)))
            if (abs(fc - fcTarget) < 0.05) fc = fcTarget
            redesign = true
        }
        if (loudNow != loudTarget) {
            loudNow += (loudTarget - loudNow) * (1 - exp(-frames / (LOUD_GLIDE_S * Renderer.RATE)))
            if (abs(loudNow - loudTarget) < 0.05) loudNow = loudTarget
            redesign = true
        }
        if (redesign) { design(); delayEnd = delaySamplesNow() }
        var g1 = gain + (gainTarget - gain) * (1 - exp(-frames / (GAIN_GLIDE_S * Renderer.RATE)))
        if (abs(g1 - gainTarget) < 1e-4) g1 = gainTarget
        gainStep = (g1 - gain) / frames
    }

    /** The settings and volume into targets. Volume protection and the loudness contour both follow the media volume. */
    private fun take(p: WooferParams, volume: Float) {
        if (p !== params) { params = p; eff = p.effective() }
        val e = eff
        val v = if (volume.isNaN()) 0.5 else volume.toDouble().coerceIn(0.0, 1.0)
        fcTarget = e.crossoverHz.toDouble()
        loudTarget = e.loudnessDb * ((0.75 - v) / 0.75).coerceIn(0.0, 1.0)
        val protect = e.protectDb * ((v - 0.5) / 0.5).coerceIn(0.0, 1.0)
        gainTarget = 10.0.pow((e.levelDb - protect) / 20.0) * if (e.flip) -1 else 1
        harm = e.harmonics / 100.0
        ceiling = 10.0.pow(e.ceilingDb / 20.0).toFloat()
        kneeLow = 10.0.pow((e.ceilingDb - e.kneeDb) / 20.0).toFloat()
        release = 1 - exp(-1.0 / ((if (e.kneeDb == 0.0) 0.1 else 0.25) * Renderer.RATE))
        lmTarget = if (e.lmOn && !e.lmAb) 10.0.pow(e.lmDb / 20.0) else 0.0
        lmPunch = e.lmPunch / 100.0
        lmAuto = e.lmAuto
        lmVolDuck = if (e.lmAuto) 10.0.pow(-LM_VOL_DUCK_DB * ((v - 0.5) / 0.5).coerceIn(0.0, 1.0) / 20.0) else 1.0
    }

    /** One mono sample in, one out (delayed by [LOOKAHEAD] samples). */
    fun process(x: Float): Float {
        val s = x.toDouble()
        var y = s
        if (on[HP0]) y = stage(HP0, y)
        if (on[HP1]) y = stage(HP1, y)
        if (harm > 0.0) {
            // Psychoacoustic bass: what the high-pass takes away, turned into its 2nd and 3rd harmonics (Chebyshev T2 and T3 of the
            // signal over its envelope), which a small driver can play and the ear hears as the missing fundamental.
            val sub = stage(SUB, s)
            val a = abs(sub)
            subEnv = if (a > subEnv) a else subEnv * ENV_DECAY
            val u = if (subEnv > 1e-6) sub / subEnv else 0.0
            val h = subEnv * (0.5 * (2 * u * u - 1) + 0.5 * (4 * u * u * u - 3 * u))
            y += harm * stage(HARM, h)
        }
        for (i in LP0..LOUD) if (on[i]) y = stage(i, y)
        if (lmTarget > 0.0 || lmG > 1e-6) y += lowMid(s)
        gain += gainStep
        val v = (y * gain).toFloat()

        // The gain this sample needs: none below the knee, then a tanh curve that reaches the ceiling only at infinity.
        val a = abs(v)
        val need = when {
            a <= kneeLow -> 1f
            kneeLow >= ceiling -> ceiling / a
            else -> ((kneeLow + (ceiling - kneeLow) * tanh(((a - kneeLow) / (ceiling - kneeLow)).toDouble()).toFloat()) / a)
        }
        while (dqCount > 0 && dqVal[(dqHead + dqCount - 1) and MASK] >= need) dqCount--
        val back = (dqHead + dqCount) and MASK
        dqVal[back] = need; dqIdx[back] = n; dqCount++
        while (dqIdx[dqHead] <= n - WINDOW) { dqHead = (dqHead + 1) and MASK; dqCount-- }
        val held = dqVal[dqHead]
        boxSum += held - box[boxAt]
        box[boxAt] = held
        boxAt = if (boxAt + 1 == WINDOW) 0 else boxAt + 1
        val smooth = boxSum / WINDOW
        env = if (smooth < env) smooth else env + (smooth - env) * release
        if (env < minGain) minGain = env

        val w = (n and MASK.toLong()).toInt()
        line[w] = v
        val out = (line[(w - LOOKAHEAD) and MASK] * env).toFloat()
        n++
        if (out > ceiling) { clamps++; return ceiling }
        if (out < -ceiling) { clamps++; return -ceiling }
        return out
    }

    /** The low-mid band's contribution for input [s]: band-pass, alignment delay, punch, auto-protect, glided gain. Arithmetic only. */
    private fun lowMid(s: Double): Double {
        lmG += (lmTarget - lmG) * LM_GLIDE
        var b = stage(LM_HP0, s)
        if (on[LM_HP1]) b = stage(LM_HP1, b)
        b = stage(LM_LP0, b)
        if (on[LM_LP1]) b = stage(LM_LP1, b)
        lmLine[lmAt] = b
        val d = lmDelay
        val di = d.toInt(); val fr = d - di
        val r0 = lmLine[(lmAt - di) and LM_MASK]; val r1 = lmLine[(lmAt - di - 1) and LM_MASK]
        lmAt = (lmAt + 1) and LM_MASK
        val x = r0 + (r1 - r0) * fr
        var g = lmG
        if (lmPunch > 0.0) {
            // Punch: a fast envelope over a slow one rises on each kick's attack, for about the slow attack time; sustained rumble is left.
            val a = abs(x)
            lmFast = if (a > lmFast) lmFast + (a - lmFast) * LM_FAST_ATT else lmFast * LM_FAST_REL
            lmSlow = if (a > lmSlow) lmSlow + (a - lmSlow) * LM_SLOW_ATT else lmSlow * LM_SLOW_REL
            val over = if (lmSlow > 1e-6) (lmFast / lmSlow - 1.0).coerceIn(0.0, 1.0) else 0.0
            g *= 1.0 + lmPunch * over
        }
        // Auto-protect: follow the limiter's gain (the band is cut twice as hard as the bass), quickly down, slowly back.
        val want = if (lmAuto) lmVolDuck * env else 1.0
        lmDuck += (want - lmDuck) * (if (want < lmDuck) LM_DUCK_ATT else LM_DUCK_REL)
        return x * g * lmDuck
    }

    /** The smallest limiter gain since the last call, then starts again. */
    fun takeMinGain(): Double { val g = minGain; minGain = 1.0; return g }

    private fun stage(i: Int, x: Double): Double {
        val k = i * 5; val m = i * 2
        val y = c[k] * x + z[m]
        z[m] = c[k + 1] * x - c[k + 3] * y + z[m + 1]
        z[m + 1] = c[k + 2] * x - c[k + 4] * y
        return y
    }

    /** All coefficients from the effective settings and the current crossover and loudness. Arithmetic only. */
    private fun design() {
        val e = eff
        for (i in 0 until NB) on[i] = false
        if (e.hpHz > 0) {
            if (e.hpSlope == 12) set(HP0, HP, e.hpHz.toDouble(), Q_BW, 0.0)
            else { set(HP0, HP, e.hpHz.toDouble(), Q_BW, 0.0); set(HP1, HP, e.hpHz.toDouble(), Q_BW, 0.0) }
        }
        when (e.lpSlope) {
            12 -> set(LP0, LP, fc, Q_BW, 0.0)
            48 -> { set(LP0, LP, fc, Q_BW4A, 0.0); set(LP1, LP, fc, Q_BW4B, 0.0); set(LP2, LP, fc, Q_BW4A, 0.0); set(LP3, LP, fc, Q_BW4B, 0.0) }
            else -> { set(LP0, LP, fc, Q_BW, 0.0); set(LP1, LP, fc, Q_BW, 0.0) }
        }
        for (b in 0 until 4) {
            val band = e.bands.getOrNull(b) ?: continue
            if (band.db != 0.0) set(EQ0 + b, if (b == 0) SHELF else PEAK, band.hz.toDouble(), band.q, band.db)
        }
        if (loudNow > 0.05) set(LOUD, SHELF, LOUD_HZ, Q_BW, loudNow)
        val subHz = if (e.hpHz > 0) e.hpHz * 1.25 else 80.0
        set(SUB, LP, subHz, Q_BW, 0.0); on[SUB] = false     // used directly by the harmonics path, not in the chain
        set(HARM, HP, subHz, Q_BW, 0.0); on[HARM] = false
        // Low-mid band: LR2 (one Q 0.5 stage) or LR4 (two Butterworth stages) at each edge, -6 dB at the edge like the crossover.
        val lo = e.lmLoHz.toDouble(); val hi = e.lmHiHz.toDouble()
        if (e.lmSlope == 12) { set(LM_HP0, HP, lo, 0.5, 0.0); set(LM_LP0, LP, hi, 0.5, 0.0) }
        else { set(LM_HP0, HP, lo, Q_BW, 0.0); set(LM_HP1, HP, lo, Q_BW, 0.0); set(LM_LP0, LP, hi, Q_BW, 0.0); set(LM_LP1, LP, hi, Q_BW, 0.0) }
        // Line the band up with the main chain: its group delay at the band's centre plus lmDelay equals the main filters' at the reference.
        val wb = 2 * PI * sqrt(lo * hi) / Renderer.RATE
        var bd = 0.0
        for (i in LM_HP0..LM_LP1) if (on[i]) bd += stageDelay(i, wb)
        lmDelay = (mainDelay() - bd).coerceIn(0.0, (LM_RING - 4).toDouble())
    }

    /** RBJ cookbook biquads. */
    private fun set(i: Int, type: Int, f: Double, q: Double, db: Double) {
        val w0 = 2 * PI * f / Renderer.RATE
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / (2 * q)
        val A = 10.0.pow(db / 40)
        var b0: Double; var b1: Double; var b2: Double; var a0: Double; var a1: Double; var a2: Double
        when (type) {
            LP -> { b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha }
            HP -> { b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = b0; a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha }
            PEAK -> { b0 = 1 + alpha * A; b1 = -2 * cw; b2 = 1 - alpha * A; a0 = 1 + alpha / A; a1 = -2 * cw; a2 = 1 - alpha / A }
            else -> {   // low shelf, slope from q
                val sq = 2 * sqrt(A) * alpha
                b0 = A * ((A + 1) - (A - 1) * cw + sq); b1 = 2 * A * ((A - 1) - (A + 1) * cw); b2 = A * ((A + 1) - (A - 1) * cw - sq)
                a0 = (A + 1) + (A - 1) * cw + sq; a1 = -2 * ((A - 1) + (A + 1) * cw); a2 = (A + 1) + (A - 1) * cw - sq
            }
        }
        val k = i * 5
        c[k] = b0 / a0; c[k + 1] = b1 / a0; c[k + 2] = b2 / a0; c[k + 3] = a1 / a0; c[k + 4] = a2 / a0
        on[i] = true
    }

    /** The chain's group delay at its reference frequency, plus the look-ahead, in samples. */
    private fun delaySamplesNow(): Double = mainDelay() + LOOKAHEAD

    /** The main chain's filters' group delay at the reference frequency, in samples (no look-ahead). */
    private fun mainDelay(): Double {
        val e = eff
        // Classic: at the crossover, as before. Otherwise where a kick and bass line sit in the band: a quarter above the high-pass, at
        // least 60 Hz, at most 0.8 of the crossover. The filters smear a bass note by a few ms either side of this anyway.
        val ref = if (e.hpHz <= 0 && e.bands.all { it.db == 0.0 } && e.loudnessDb == 0) fc else maxOf(1.25 * e.hpHz, 60.0).coerceAtMost(0.8 * fc)
        val w = 2 * PI * ref / Renderer.RATE
        var d = 0.0
        for (i in 0..LOUD) if (on[i]) d += stageDelay(i, w)
        return d
    }

    /** A biquad's group delay at w, in samples: the numerator's minus the denominator's, Re(sum k c_k e^-jwk / sum c_k e^-jwk). */
    private fun stageDelay(i: Int, w: Double): Double {
        val k = i * 5
        return polyDelay(c[k], c[k + 1], c[k + 2], w) - polyDelay(1.0, c[k + 3], c[k + 4], w)
    }

    companion object {
        private const val NB = 17
        private const val HP0 = 0; private const val HP1 = 1
        private const val LP0 = 2; private const val LP1 = 3; private const val LP2 = 4; private const val LP3 = 5
        private const val EQ0 = 6; private const val LOUD = 10; private const val SUB = 11; private const val HARM = 12
        private const val LM_HP0 = 13; private const val LM_HP1 = 14; private const val LM_LP0 = 15; private const val LM_LP1 = 16
        private const val LM_RING = 2048
        private const val LM_MASK = LM_RING - 1
        private const val LM_VOL_DUCK_DB = 6.0
        private val LM_GLIDE = 1 - exp(-1.0 / (0.02 * Renderer.RATE))
        private val LM_FAST_ATT = 1 - exp(-1.0 / (0.001 * Renderer.RATE))
        private val LM_FAST_REL = exp(-1.0 / (0.03 * Renderer.RATE))
        private val LM_SLOW_ATT = 1 - exp(-1.0 / (0.03 * Renderer.RATE))
        private val LM_SLOW_REL = exp(-1.0 / (0.15 * Renderer.RATE))
        private val LM_DUCK_ATT = 1 - exp(-1.0 / (0.005 * Renderer.RATE))
        private val LM_DUCK_REL = 1 - exp(-1.0 / (0.3 * Renderer.RATE))
        private const val LP = 0; private const val HP = 1; private const val PEAK = 2; private const val SHELF = 3
        const val Q = 0.7071067811865476
        private const val Q_BW = Q
        private const val Q_BW4A = 0.5411961001461970
        private const val Q_BW4B = 1.3065629648763766
        private const val LOUD_HZ = 90.0
        /** 10 ms: long enough that the gain doesn't move inside one cycle of a 40-50 Hz bass note. */
        const val LOOKAHEAD = 480
        const val WINDOW = LOOKAHEAD + 1
        private const val RING = 1024
        private const val MASK = RING - 1
        val CLASSIC_CEILING = 10.0.pow(-1.0 / 20).toFloat()    // -1 dBFS
        private const val FC_GLIDE_S = 0.08
        private const val GAIN_GLIDE_S = 0.03
        private const val LOUD_GLIDE_S = 0.2
        private val ENV_DECAY = exp(-1.0 / (0.03 * Renderer.RATE))

        private fun polyDelay(c0: Double, c1: Double, c2: Double, w: Double): Double {
            val re = c0 + c1 * cos(w) + c2 * cos(2 * w); val im = -c1 * sin(w) - c2 * sin(2 * w)
            val nre = c1 * cos(w) + 2 * c2 * cos(2 * w); val nim = -c1 * sin(w) - 2 * c2 * sin(2 * w)
            return (nre * re + nim * im) / (re * re + im * im)
        }

        /** The LR4's group delay at its crossover: sqrt(2) / (pi fc), 3.75 ms at 120 Hz. */
        fun groupDelayS(fc: Double) = sqrt(2.0) / (PI * fc)

        /** The classic chain's delay in samples (group delay plus the look-ahead). */
        fun delaySamples(fc: Double) = groupDelayS(fc) * Renderer.RATE + LOOKAHEAD

        /** What these settings delay the music by, in ms, for the screens and the event log. Allocates: UI thread only. */
        fun delayMs(p: WooferParams): Double { val w = Woofer(); w.reset(p); return w.delayEnd * 1000.0 / Renderer.RATE }

        /** The classic figure for a crossover, kept for older callers. */
        fun delayMs(crossoverHz: Int) = delaySamples(crossoverHz.toDouble()) * 1000.0 / Renderer.RATE

        /** The steady-state response in dB at [hz] for these settings at [volume] (0..1), limiter aside: for the screen's curve. Allocates. */
        fun responseDb(p: WooferParams, hz: Double, volume: Float = 0.5f): Double {
            val w = Woofer(); w.reset(p, volume)
            return w.responseAt(hz)
        }

        /** The low-mid band's own contribution in dB at [hz] (level, auto-protect at [volume] and the chain's level included), for the
         *  screen's curve; very low when the band is off. Allocates. */
        fun lowMidDb(p: WooferParams, hz: Double, volume: Float = 0.5f): Double {
            val w = Woofer(); w.reset(p, volume)
            return w.responseAt(hz, main = false)
        }

    }

    /** Steady-state response: the main chain plus the low-mid band (with its delay), summed as complex numbers, punch at rest. */
    private fun responseAt(hz: Double, main: Boolean = true): Double {
        val w = 2 * PI * hz / Renderer.RATE
        var mr = 1.0; var mi = 0.0
        for (i in 0..LOUD) if (on[i]) { val (r, im) = stageC(i, w); val t = mr * r - mi * im; mi = mr * im + mi * r; mr = t }
        var br = 0.0; var bi = 0.0
        if (lmG > 0.0) {
            br = lmG * lmDuck; bi = 0.0
            for (i in LM_HP0..LM_LP1) if (on[i]) { val (r, im) = stageC(i, w); val t = br * r - bi * im; bi = br * im + bi * r; br = t }
            val ph = -w * lmDelay
            val t = br * cos(ph) - bi * sin(ph); bi = br * sin(ph) + bi * cos(ph); br = t
        }
        val re = (if (main) mr else 0.0) + br; val im = (if (main) mi else 0.0) + bi
        return 20 * kotlin.math.log10((abs(gain) * sqrt(re * re + im * im)).coerceAtLeast(1e-9))
    }

    /** One biquad's complex response at w. */
    private fun stageC(i: Int, w: Double): Pair<Double, Double> {
        val k = i * 5
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c[k] + c[k + 1] * c1 + c[k + 2] * c2; val ni = -c[k + 1] * s1 - c[k + 2] * s2
        val dr = 1.0 + c[k + 3] * c1 + c[k + 4] * c2; val di = -c[k + 3] * s1 - c[k + 4] * s2
        val dd = dr * dr + di * di
        return Pair((nr * dr + ni * di) / dd, (ni * dr - nr * di) / dd)
    }
}
