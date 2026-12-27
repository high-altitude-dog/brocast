package org.beachsync.proto

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The station on this phone given to a co-host's, and the other way round, between the pages (ui/CoHostPages.kt) and the engine (pears/engine/handover.js).
 * What's said is in [CoHostPlan]. The station's key never gets into the state here: it goes from the engine's message straight into [OwnStation].
 */
object Handover {
    /** [untilMs]: when the code or the digits run out, on the clock since the phone's start. */
    class Give(val at: Giving, val link: String? = null, val untilMs: Long = 0L, val digits: String = "", val who: String? = null, val left: Int = CoHostPlan.TRIES, val why: String? = null)
    class Take(val at: Taking, val code: CoHostCode, val name: String = "", val me: String? = null, val left: Int = CoHostPlan.TRIES, val why: String? = null)

    var give by mutableStateOf(Give(Giving.ASK))
        private set
    /** A co-host's code that was scanned or opened, and how far it is. Null: none; its page closes. */
    var take by mutableStateOf<Take?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    // This phone gives.

    fun showCode(ctx: Context) {
        val c = ctx.applicationContext
        scope.launch {
            give = try {
                val r = OwnStation.give(c)
                Give(Giving.WAITING, r.getString("link"), SystemClock.elapsedRealtime() + r.getLong("ms"))
            } catch (e: Exception) { Log.w("Brocast", "co-host: no code: ${e.message}"); Give(Giving.OFFLINE) }
        }
    }

    /** The page closes, or the giver doesn't know who scanned. */
    fun stopGiving(ctx: Context) {
        val was = give.at
        give = Give(Giving.ASK)
        if (was == Giving.WAITING || was == Giving.DIGITS) say(ctx, "giveStop")
    }

    /** The engine went away meanwhile, and the code with it. */
    fun ranOut() { val g = give; if ((g.at == Giving.WAITING || g.at == Giving.DIGITS) && SystemClock.elapsedRealtime() > g.untilMs + 2000) give = Give(Giving.ENDED, who = g.who, why = "late") }

    // This phone gets.

    /** Whether [raw] is a co-host's code; then its page opens. [asked]: scanned in Brocast, so there's no need to ask whether to go on. */
    fun open(ctx: Context, raw: String?, asked: Boolean): Boolean {
        val code = CoHostCode.parse(raw) ?: return false
        job?.cancel()
        take = Take(Taking.LINK, code)
        if (asked) goOn(ctx)
        return true
    }

    /** [OwnStation.published] is known only once its file has been read, so it's looked at here and not in the page. */
    fun goOn(ctx: Context) {
        val c = ctx.applicationContext
        val code = take?.code ?: return
        take = Take(Taking.REACHING, code)
        job = scope.launch {
            withContext(Dispatchers.IO) { OwnStation.load(c) }
            if (OwnStation.published) { ended(if (OwnStation.key == code.station) "SAME" else "HAVE_ONE"); return@launch }
            // A phone with no station yet listens to this one: the engine needs one, and a co-host needs to be tuned in to publish.
            val by = SystemClock.elapsedRealtime() + 30_000L
            while (true) {
                try { PearsEngine.mine(c, "take", JSONObject().put("link", code.link)); break }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    if ((e as? Rpc.RpcException)?.code == "NOT_STARTED" && SystemClock.elapsedRealtime() < by) { delay(500); continue }
                    Log.w("Brocast", "co-host: not begun: ${e.message}"); ended("away"); return@launch
                }
            }
            // The engine says when it gives up. If it went away meanwhile, nobody does.
            delay(180_000L)
            if (take?.code === code && (take?.at == Taking.REACHING || take?.at == Taking.ASK)) ended("late")
        }
    }

    /** The four digits, typed. False: the other phone can't be reached just now. */
    suspend fun digits(ctx: Context, text: String): Boolean =
        runCatching { PearsEngine.mine(ctx.applicationContext, "digits", JSONObject().put("digits", text)).optBoolean("sent") }.getOrDefault(false)

    fun close(ctx: Context) {
        val was = take?.at
        job?.cancel(); take = null
        if (was == Taking.REACHING || was == Taking.ASK) say(ctx, "takeStop")
    }

    private fun ended(why: String) { take = take?.let { Take(Taking.ENDED, it.code, it.name, it.me, 0, why) } }
    private fun say(ctx: Context, op: String) { val c = ctx.applicationContext; scope.launch { runCatching { PearsEngine.mine(c, op) } } }
    private fun words(nym: String) = nym.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** What the engine says (event 117), on its thread. Never log it: it may hold the station's secret. */
    fun event(ctx: Context, j: JSONObject) {
        fun JSONObject.text(k: String) = if (isNull(k)) null else optString(k).takeIf { it.isNotEmpty() }
        val state = j.optString("state"); val who = j.text("nym")?.let(::words); val left = if (j.has("left")) j.optInt("left") else CoHostPlan.TRIES
        if (j.optString("from") == "give") {
            scope.launch {
                val g = give
                if (g.at != Giving.WAITING && g.at != Giving.DIGITS) return@launch
                give = when (state) {
                    "digits" -> Give(Giving.DIGITS, g.link, if (g.at == Giving.DIGITS) g.untilMs else SystemClock.elapsedRealtime() + 120_000L, j.optString("digits"), who, left)
                    "done" -> { OwnStation.gave(who ?: "A phone"); Give(Giving.DONE, who = who) }
                    else -> Give(Giving.ENDED, who = who ?: g.who, why = j.optString("why"))
                }
            }
            return
        }
        val about = j.optJSONObject("about")
        scope.launch {
            val t = take ?: return@launch
            when (state) {
                "reaching" -> take = Take(Taking.REACHING, t.code, me = j.text("me")?.let(::words))
                "ask" -> take = Take(Taking.ASK, t.code, about?.optString("n").orEmpty(), t.me, left)
                "have" -> {
                    job?.cancel()
                    val name = about?.optString("n").orEmpty()
                    try { OwnStation.takeOver(ctx, j.getString("secret"), about); take = Take(Taking.DONE, t.code, name, t.me) }
                    catch (e: Exception) { Log.w("Brocast", "co-host: not kept: ${(e as? Rpc.RpcException)?.code ?: e.javaClass.simpleName}"); ended((e as? Rpc.RpcException)?.code ?: "SAVE") }
                }
                "ended" -> { job?.cancel(); ended(j.optString("why")) }
            }
        }
    }
}
