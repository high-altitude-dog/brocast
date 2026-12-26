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

    /** Minutes between brief satellite warm-ups between sessions, as a periodic job (0 = off; Android allows 15 min at the least). Default 3 h; any value but 0 needs background location. */
    val WARM_CHOICES_MIN = listOf(0, 60, 180)
    /** Earlier builds offered 15/20/40 min; a stored one of those is kept (shown as an extra choice), never replaced. */
    private val WARM_LEGACY_MIN = listOf(15, 20, 40)
    /** Default (recommended): every 3 h, inside the ~4 h the satellite orbit data stays good, and gentle on the battery. */
    const val WARM_DEFAULT_MIN = 180
    @Volatile var warmMin = WARM_DEFAULT_MIN
        private set

    /** No background location: the job is off for now, in memory only, so a stored choice or the default returns once it is granted. */
    fun suspendWarm() { warmMin = 0 }
    /** The permission is there (again): the in-memory value follows the stored one. */
    fun restoreWarm(min: Int) { warmMin = min }

    fun setWarm(ctx: Context, min: Int, sync: Boolean = true) {
        warmMin = min
        ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).edit().putInt(WARM_KEY, min).apply()
        if (sync) WarmJob.sync(ctx)
    }

    /**
     * The stored choice, or the default. Builds up to 2290c4b wrote 0 under "warmMin" by themselves whenever background location was
     * missing (every phone at first start), so an old 0 is not a choice and gives the default; an old 15/20/40/60/180 was the user's and
     * is kept. Only Settings writes [WARM_KEY].
     */
    fun storedWarm(ctx: Context): Int {
        val p = ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE)
        fun ok(m: Int) = m in WARM_CHOICES_MIN || m in WARM_LEGACY_MIN
        if (p.contains(WARM_KEY)) return p.getInt(WARM_KEY, WARM_DEFAULT_MIN).takeIf { ok(it) } ?: WARM_DEFAULT_MIN
        return p.getInt("warmMin", 0).takeIf { it != 0 && ok(it) } ?: WARM_DEFAULT_MIN
    }
    private const val WARM_KEY = "warmMin2"

    fun load(ctx: Context) {
        intervalMin = ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).getInt("intervalMin", 10).takeIf { it in CHOICES_MIN } ?: 10
        warmMin = storedWarm(ctx)
        verbose = ctx.getSharedPreferences("test_features", Context.MODE_PRIVATE).getBoolean("on", false)
        NtpVsGps.dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        NtpServers.load(ctx)
        NtpSurvey.load(ctx)
    }

    fun setInterval(ctx: Context, min: Int) {
        intervalMin = min
        ctx.getSharedPreferences("ntp", Context.MODE_PRIVATE).edit().putInt("intervalMin", min).apply()
    }

    }

/**
 * Public stratum 1 servers (BL-103): every host that answered stratum 1 from a laptop, read from assets/ntp-servers.json at app
 * start, so the list can be updated without code. Leap-smearing services (Google, Facebook, AWS, Apple, Microsoft) are left out on
 * purpose: a smeared second is wrong by up to half a second around a leap. The phone's region comes from its time zone, then locale.
 * Also holds the listener's choice from Settings > Internet time servers (prefs "ntp_servers", which the test-bench reboot reset
 * doesn't touch): Auto (default, every host asked every round) or Choose (ticked hosts only), plus hosts they added.
 */
object NtpServers {
    const val ASSET = "ntp-servers.json"
    private const val PREFS = "ntp_servers"
    /** Used only if the asset is missing or unreadable: a few national labs on each continent. */
    private val FALLBACK = listOf(
        NtpHost("ntp1.npl.co.uk", "EU", "NPL", "Teddington", 51.43, -0.34, "2026-12-06"),
        NtpHost("ntp2.npl.co.uk", "EU", "NPL", "Teddington", 51.43, -0.34, "2026-12-06"),
        NtpHost("ptbtime1.ptb.de", "EU", "PTB", "Braunschweig", 52.29, 10.46, "2026-12-06"),
        NtpHost("ptbtime2.ptb.de", "EU", "PTB", "Braunschweig", 52.29, 10.46, "2026-12-06"),
        NtpHost("ntp.metas.ch", "EU", "METAS", "Bern", 46.93, 7.45, "2026-12-06"),
        NtpHost("hora.roa.es", "EU", "ROA", "San Fernando", 36.46, -6.20, "2026-12-06"),
        NtpHost("ntp1.inrim.it", "EU", "INRIM", "Turin", 45.07, 7.69, "2026-12-06"),
        NtpHost("time-a-b.nist.gov", "NA", "NIST", "Boulder", 39.99, -105.26, "2026-12-06"),
        NtpHost("time-a-g.nist.gov", "NA", "NIST", "Gaithersburg", 39.14, -77.22, "2026-12-06"),
        NtpHost("ntp.nict.jp", "ASIA", "NICT", "Tokyo", 35.71, 139.49, "2026-12-06"),
        NtpHost("time1.nimt.or.th", "ASIA", "NIMT", "Pathum Thani", 14.07, 100.61, "2026-12-06"),
        NtpHost("time.nplindia.org", "ASIA", "NPLI", "New Delhi", 28.63, 77.17, "2026-12-06"),
        NtpHost("a.st1.ntp.br", "SA", "NIC.br", "São Paulo", -23.55, -46.63, "2026-12-06"),
        NtpHost("ntp.shoa.cl", "SA", "SHOA", "Valparaíso", -33.05, -71.62, "2026-12-06"),
        NtpHost("time.nmisa.org", "AFR", "NMISA", "Pretoria", -25.75, 28.19, "2026-12-06"),
    )

    @Volatile var hosts: List<NtpHost> = FALLBACK
        private set
    /** Each listed host's site as (lat, lon) in degrees: the operator's city, not the server's. Added hosts have none. */
    @Volatile var COORDS: Map<String, Pair<Double, Double>> = coordsOf(FALLBACK)
        private set
    @Volatile var mode = NtpMode.AUTO
        private set
    @Volatile var chosen: Set<String> = emptySet()
        private set
    /** Hosts the listener added, each checked at stratum 1 when added. */
    @Volatile var added: List<String> = emptyList()
        private set
    private var prefs: android.content.SharedPreferences? = null

    private fun coordsOf(l: List<NtpHost>) = l.associate { it.host to (it.lat to it.lon) }

    /** Replaces the list (the asset at start; simtest). An empty list keeps the current one. */
    fun setHosts(l: List<NtpHost>) { if (l.isNotEmpty()) { hosts = l; COORDS = coordsOf(l) } }

    fun load(ctx: Context) {
        try { ctx.assets.open(ASSET).use { setHosts(parseNtpHosts(it.readBytes().toString(Charsets.UTF_8))) } } catch (_: Exception) { }
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        mode = if (p.getString("mode", "auto") == "choose") NtpMode.CHOOSE else NtpMode.AUTO
        chosen = p.getString("chosen", "")!!.split(',').filter { it.isNotEmpty() }.toSet()
        added = p.getString("added", "")!!.split(',').filter { it.isNotEmpty() }
    }

    fun setMode(m: NtpMode) { mode = m; prefs?.edit()?.putString("mode", if (m == NtpMode.CHOOSE) "choose" else "auto")?.apply() }

    fun setChosen(s: Set<String>) { chosen = s; prefs?.edit()?.putString("chosen", s.joinToString(","))?.apply() }

    /** Adds a host already checked at stratum 1, and ticks it. */
    fun addHost(h: String) {
        if (h in added || hosts.any { it.host == h }) { setChosen(chosen + h); return }
        added = added + h
        prefs?.edit()?.putString("added", added.joinToString(","))?.apply()
        setChosen(chosen + h)
    }

    fun removeHost(h: String) {
        added = added - h
        prefs?.edit()?.putString("added", added.joinToString(","))?.apply()
        setChosen(chosen - h)
    }

    /** Every listed host in region order, the phone's region first. */
    fun candidates(tzId: String = TimeZone.getDefault().id, country: String = Locale.getDefault().country): List<String> =
        tzOrder(hosts, phoneRegion(tzId, country))

    /** The hosts this phone may ask, in region order ([ntpPool]). */
    fun pool(): List<String> = ntpPool(candidates(), added, mode, chosen)

    /** The pool in prior order: by distance from [here] (coarse, in memory only) if given, else by time-zone region. */
    fun prior(here: Pair<Double, Double>?, pool: List<String> = pool()): List<String> = priorOrder(pool, COORDS, here)
}
