package org.beachsync.proto

import android.content.Context
import java.util.Locale
import java.util.TimeZone

/** How often NTP rounds run, and whether the test-mode NTP log is on. Kept on the phone. */
object NtpSettings {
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
    private val EU = listOf("ntp1.npl.co.uk", "ntp2.npl.co.uk", "ntp3.npl.co.uk", "ptbtime1.ptb.de", "ptbtime2.ptb.de", "ptbtime3.ptb.de",
        "ntp1.oma.be", "ntp2.oma.be", "ntp.metas.ch", "hora.roa.es", "ntp1.inrim.it", "ntp.obspm.fr", "ntp.sp.se")
    private val NA = listOf("time-a-g.nist.gov", "time-b-g.nist.gov", "time-c-g.nist.gov", "time-d-g.nist.gov", "utcnist.colorado.edu",
        "utcnist2.colorado.edu", "tick.usno.navy.mil", "tock.usno.navy.mil", "time.nrc.ca")
    private val ASIA = listOf("ntp.nict.jp", "ntp.jst.mfeed.ad.jp", "time.kriss.re.kr", "stdtime.gov.hk", "time.stdtime.gov.tw",
        "ntp.ntsc.ac.cn", "ntp1.nim.ac.cn", "ntp2.nim.ac.cn", "ntp.nml.csiro.au")
    private val SA = listOf("a.st1.ntp.br", "b.st1.ntp.br", "c.st1.ntp.br", "d.st1.ntp.br", "gps.ntp.br", "ntp.shoa.cl", "ntp.inti.gob.ar", "ntp.on.br")
    private val OCE = listOf("ntp.nml.csiro.au", "ntp.nict.jp", "ntp.measurement.govt.nz", "time.kriss.re.kr", "stdtime.gov.hk", "ntp.ntsc.ac.cn")
    private val AFR = listOf("ntp1.oma.be", "ptbtime1.ptb.de", "ntp.obspm.fr", "hora.roa.es", "ntp1.inrim.it", "ntp1.npl.co.uk", "ntp.metas.ch")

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
        return (first + EU + NA + ASIA + SA).distinct()
    }
}
