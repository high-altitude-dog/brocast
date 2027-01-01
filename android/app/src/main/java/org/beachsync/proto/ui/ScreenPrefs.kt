package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Settings › SCREEN (hand-offs 27 and 29): No flashing always wins; Flash on each new bar is off by default. Kept on the phone. */
object ScreenPrefs {
    var noFlashing by mutableStateOf(false)
        private set
    var barFlash by mutableStateOf(false)
        private set
    /** Settings › Show beat reports (hand-off 69). Nothing shows others' reports yet, so this only remembers the choice. */
    var showBeatReports by mutableStateOf(true)
    var showOnAirToday by mutableStateOf(false)
        private set
    fun setShowOnAirToday(ctx: Context, on: Boolean) { showOnAirToday = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("onAirToday", on).apply() }
    fun setShowBeatReports(ctx: Context, on: Boolean) { showBeatReports = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("beatReports", on).apply() }
    /** Settings › Screen › New home screen (hand-off 84): on shows HomeV2, off the previous NowPlaying. On by default; takes effect at once. */
    var newHome by mutableStateOf(true)
        private set
    fun setNewHome(ctx: Context, on: Boolean) { newHome = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("newHome", on).apply() }
    /** Settings › Screen › Always count in 4 (hand-off 73 §1): the beat counter ignores bars of other lengths. */
    var countInFour by mutableStateOf(false)
        private set
    fun setCountInFour(ctx: Context, on: Boolean) { countInFour = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("countInFour", on).apply(); applyBars() }
    /** What the beat grids do about bars that aren't 4 long: nothing while Test features is off. */
    fun applyBars() { org.beachsync.proto.SetBeats.wantBars = Waiting.METRE.on; org.beachsync.proto.SetBeats.countBars = Waiting.METRE.on && !countInFour }
    /** Settings › Listening › Brocast on the lock screen: the page is there when the phone wakes, if Brocast was on screen and playing when it locked. */
    var lockPage by mutableStateOf(true)
        private set
    fun setLockPage(ctx: Context, on: Boolean) { lockPage = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("lockPage", on).apply() }
    /** Settings › Screen: the small name at the bottom right of every tile and screen (ui/NameTags.kt). On unless turned off. */
    var nameTags by mutableStateOf(true)
        private set
    fun setNameTags(ctx: Context, on: Boolean) { nameTags = on; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("nameTags", on).apply() }
    /** Firefly: for each of the bar's four beats a colour's number or the station's colour while it is on, else no flash ([org.beachsync.proto.FireflyPlan]). */
    var firefly by mutableStateOf(org.beachsync.proto.FireflyPlan.read(null, 0))
        private set
    /** The colour each beat has, also while it is off. */
    var fireflyColours by mutableStateOf(org.beachsync.proto.FireflyPlan.coloursKept(null, firefly))
        private set
    private fun keepFirefly(ctx: Context, on: List<Int>, colours: List<Int>) {
        firefly = on; fireflyColours = colours
        ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putString("firefly", org.beachsync.proto.FireflyPlan.store(on)).putString("fireflyColours", org.beachsync.proto.FireflyPlan.store(colours)).apply()
    }
    fun tapFirefly(ctx: Context, beat: Int) = keepFirefly(ctx, org.beachsync.proto.FireflyPlan.tap(firefly, fireflyColours, beat), fireflyColours)
    /** A colour chosen for a beat also turns it on. */
    fun colourFirefly(ctx: Context, beat: Int, to: Int) = keepFirefly(ctx, firefly.mapIndexed { k, v -> if (k == beat) to else v }, fireflyColours.mapIndexed { k, v -> if (k == beat) to else v })
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        val p = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)
        showBeatReports = p.getBoolean("beatReports", true); showOnAirToday = p.getBoolean("onAirToday", false); newHome = p.getBoolean("newHome", true); noFlashing = p.getBoolean("noFlashing", false); barFlash = p.getBoolean("barFlash", false)
        screenLagMs = p.getFloat("screenLagMs", 0f).toDouble(); cardDpi = p.getFloat("cardDpi", 0f); countInFour = p.getBoolean("countInFour", false); lockPage = p.getBoolean("lockPage", true); nameTags = p.getBoolean("nameTags", true); firefly = org.beachsync.proto.FireflyPlan.read(p.getString("firefly", null), p.getInt("fireflyBeat", 0))
        fireflyColours = org.beachsync.proto.FireflyPlan.coloursKept(p.getString("fireflyColours", null), firefly)
        // The sharing that a build of 31 Dec 2026 had and that was taken out: its two settings go.
        if (p.contains("fireflyShare") || p.contains("fireflyKm")) p.edit().remove("fireflyShare").remove("fireflyKm").apply()
        loaded = true
        applyBars()
    }

    fun set(ctx: Context, noFlashing: Boolean = this.noFlashing, barFlash: Boolean = this.barFlash) {
        this.noFlashing = noFlashing; this.barFlash = barFlash
        ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("noFlashing", noFlashing).putBoolean("barFlash", barFlash).apply()
    }

    /** This phone's screen lag in ms (hand-off 39): its picture is drawn this much ahead. Moves the line and the dial, never the sound. */
    var screenLagMs by mutableStateOf(0.0)
        private set
    /** The screen's density measured with a card, or 0 to trust what Android reports. */
    var cardDpi by mutableStateOf(0f)
        private set

    fun setScreenLag(ctx: Context, ms: Double) { screenLagMs = ms; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putFloat("screenLagMs", ms.toFloat()).apply() }
    fun setCardDpi(ctx: Context, dpi: Float) { cardDpi = dpi; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putFloat("cardDpi", dpi).apply() }

    /** Whether the beat counter may flash on beat 1. */
    val flashBar get() = barFlash && !noFlashing
}
