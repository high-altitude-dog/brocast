package org.beachsync.proto

import android.content.Context
import java.util.Locale
import java.util.TimeZone

/** How often NTP rounds run, and whether the test-mode NTP log is on. Kept on the phone. */
object NtpSettings {
    /**
     * Answers with a round trip over this are ignored before the intersection/IQR choice (5 Dec Pixel/Galaxy data: 175-261 ms offsets
     * came only with 446-637 ms round trips; under ~200 ms every server was within ~6 ms of GPS). If every answer is over it, the
     * lowest round trip stands in, so the clock is never left without a sample.
     */
    const val MAX_RTT_MS = 250L
    /** Minutes between rounds; [ONLY_WHEN_NEEDED] (0) asks only when satellites aren't in charge and the ± passes 5 ms, or the phone clock jumps. */
    const val ONLY_WHEN_NEEDED = 0
    val CHOICES_MIN = listOf(1, 5, 10, 30, ONLY_WHEN_NEEDED)
    @Volatile var intervalMin = 10
        private set
    /** Mirrors Test features: every answer and round goes to logcat under BrocastNTP. */
    @Volatile var verbose = false

    /** Minutes between brief satellite warm-ups between sessions, as a periodic job (0 = off; Android allows 15 min at the least). Default off; any other value needs background location. */
    val WARM_CHOICES_MIN = listOf(0, 15, 20, 40)
    @Volatile var warmMin = 0
        private set

    fun setWarm(ctx: Context, min: Int, sync: Boolean = true) {
        warmMin = min
        ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).edit().putInt("warmMin", min).apply()
        if (sync) WarmJob.sync(ctx)
    }

    fun load(ctx: Context) {
        intervalMin = ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).getInt("intervalMin", 10).takeIf { it in CHOICES_MIN } ?: 10
        warmMin = ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).getInt("warmMin", 0).takeIf { it in WARM_CHOICES_MIN } ?: 0
        verbose = ctx.getSharedPreferences("test_features", Context.MODE_PRIVATE).getBoolean("on", false)
        NtpVsGps.dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        NtpSurvey.load(ctx)
    }

    fun setInterval(ctx: Context, min: Int) {
        intervalMin = min
        ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).edit().putInt("intervalMin", min).apply()
    }

    }

/**
 * Public stratum 1 servers by region. Leap-smearing services (Google, Facebook, AWS, Apple, Microsoft) are left out on purpose:
 * a smeared second is wrong by up to half a second around a leap. The phone's region comes from its time zone, then locale.
 */
object NtpServers {
    // Verified stratum 1 from a laptop on 6 Dec 2026 (BL-103), 24 hosts. All are national time labs or public-service servers that
    // publish an open access policy (NIST/USNO, NPL, PTB, INRIM, ROA, METAS, GUM, RISE, NICT, HK Observatory, NPLI, ONBR, SHOA, NMISA);
    // ntp2.nim.ac.cn has no stated policy but answers stratum 1. Dropped: stratum 2+ or dead (oma.be, obspm.fr, nrc.ca, jst.mfeed,
    // kriss, stdtime.tw, utcnist*.colorado, ntsc/ntp1.nim, nml.csiro, inti, measurement.govt.nz, ntp.sp.se, ptbtime3, b.st1.ntp.br).
    private val EU = listOf("ntp1.npl.co.uk", "ntp2.npl.co.uk", "ptbtime1.ptb.de", "ptbtime2.ptb.de", "ntp.metas.ch", "hora.roa.es",
        "ntp1.inrim.it", "ntp2.inrim.it", "tempus1.gum.gov.pl", "ntp1.sp.se")
    private val NA = listOf("time-a-b.nist.gov", "time-b-b.nist.gov", "time-d-g.nist.gov", "tick.usno.navy.mil", "tock.usno.navy.mil")
    private val ASIA = listOf("ntp.nict.jp", "stdtime.gov.hk", "ntp2.nim.ac.cn", "time.nplindia.org")
    private val SA = listOf("a.st1.ntp.br", "c.st1.ntp.br", "gps.ntp.br", "ntp.shoa.cl")
    private val OCE = listOf("ntp.nict.jp", "stdtime.gov.hk", "ntp2.nim.ac.cn", "time.nplindia.org")  // no AU/NZ host answered stratum 1
    private val AFR = listOf("time.nmisa.org", "ntp1.npl.co.uk", "ptbtime1.ptb.de", "hora.roa.es", "ntp1.inrim.it", "ntp.metas.ch")

    /** Region lists, most likely nearest first; the rest of the world follows as the fallback. */
    fun candidates(tzId: String = TimeZone.getDefault().id, country: String = Locale.getDefault().country): List<String> {
        val first = when {
            tzId.startsWith("Europe/") || tzId.startsWith("Atlantic/") -> EU
            tzId.startsWith("America/") && country in setOf("BR", "AR", "CL", "UY", "PY", "PE", "CO", "VE", "BO", "EC") -> SA
            tzId.startsWith("America/") || tzId.startsWith("US/") || tzId.startsWith("Canada/") -> NA
            tzId.startsWith("Asia/") -> ASIA
            tzId.startsWith("Australia/") || tzId.startsWith("Pacific/") -> OCE
            tzId.startsWith("Africa/") -> AFR
            else -> EU
        }
        return (first + EU + NA + ASIA + SA + AFR).distinct()
    }

    /**
     * BL-112 prior: each shortlisted host's site as (lat, lon) in degrees. Approximate, city level: from the operator's published
     * location, not the server's own. Only ever compared on the phone with its coarse location; measured RTT overrides it.
     */
    val COORDS: Map<String, Pair<Double, Double>> = mapOf(
        "ntp1.npl.co.uk" to (51.43 to -0.34), "ntp2.npl.co.uk" to (51.43 to -0.34),            // Teddington
        "ptbtime1.ptb.de" to (52.29 to 10.46), "ptbtime2.ptb.de" to (52.29 to 10.46),          // Braunschweig
        "ntp.metas.ch" to (46.93 to 7.45),                                                     // Bern
        "hora.roa.es" to (36.46 to -6.20),                                                     // San Fernando
        "ntp1.inrim.it" to (45.07 to 7.69), "ntp2.inrim.it" to (45.07 to 7.69),                // Turin
        "tempus1.gum.gov.pl" to (52.23 to 21.01),                                              // Warsaw
        "ntp1.sp.se" to (57.72 to 12.94),                                                      // Borås
        "time-a-b.nist.gov" to (40.01 to -105.27), "time-b-b.nist.gov" to (40.01 to -105.27),  // Boulder
        "time-d-g.nist.gov" to (39.14 to -77.20),                                              // Gaithersburg
        "tick.usno.navy.mil" to (38.92 to -77.07), "tock.usno.navy.mil" to (38.92 to -77.07),  // Washington DC
        "ntp.nict.jp" to (35.71 to 139.49),                                                    // Tokyo
        "stdtime.gov.hk" to (22.30 to 114.17),                                                 // Hong Kong
        "ntp2.nim.ac.cn" to (39.90 to 116.40),                                                 // Beijing
        "time.nplindia.org" to (28.63 to 77.17),                                               // New Delhi
        "a.st1.ntp.br" to (-23.55 to -46.63), "c.st1.ntp.br" to (-23.55 to -46.63),            // São Paulo
        "gps.ntp.br" to (-23.55 to -46.63),
        "ntp.shoa.cl" to (-33.05 to -71.62),                                                   // Valparaíso
        "time.nmisa.org" to (-25.75 to 28.19),                                                 // Pretoria
    )

    /** The whole shortlist in prior order: by distance from [here] (coarse, in memory only) if given, else by time-zone region. */
    fun prior(here: Pair<Double, Double>?): List<String> = priorOrder(candidates(), COORDS, here)
}
